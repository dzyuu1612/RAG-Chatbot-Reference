"""Pluggable MVC vector backend abstractions and stateless HTTP Qdrant repository."""

from abc import ABC, abstractmethod
from collections.abc import Sequence
import re
import threading
from urllib.parse import quote
import uuid

import httpx
from langchain_core.documents import Document
from langchain_google_genai import GoogleGenerativeAIEmbeddings
from langchain_text_splitters import RecursiveCharacterTextSplitter

from app.core.config import (
    _embedding_model,
    _qdrant_api_key,
    _qdrant_collection,
    _qdrant_timeout_seconds,
    _qdrant_url,
)
from app.core.observability import outbound_correlation_headers, record_ingested_chunks
from app.services.document_parser import MAX_CHUNKS_PER_DOCUMENT, MAX_EXTRACTED_CHARS
from app.services.embedding_usage import MeteredEmbeddings

MIN_CHUNK_SIZE = 200
MAX_CHUNK_SIZE = 4_000
QDRANT_POINT_NAMESPACE = uuid.UUID("6ba7b810-9dad-11d1-80b4-00c04fd430c8")
_CSV_ROW_SPLIT = re.compile(r"(?m)^(?=CSV row \d+\n)")

_CSV_METADATA_FIELD_MAP = {
    "access_scope": "access_scope",
    "accessscope": "access_scope",
    "expires_at": "expires_at",
    "expiresat": "expires_at",
    "record_id": "record_id",
    "recordid": "record_id",
    "citation_label": "citation_label",
    "citationlabel": "citation_label",
    "approval_status": "approval_status",
    "approvalstatus": "approval_status",
    "source_type": "source_type",
    "sourcetype": "source_type",
}


def validate_chunk_settings(chunk_size: int, chunk_overlap: int) -> None:
    if chunk_size < MIN_CHUNK_SIZE or chunk_size > MAX_CHUNK_SIZE:
        raise ValueError(
            f"chunk_size must be between {MIN_CHUNK_SIZE} and {MAX_CHUNK_SIZE}."
        )
    max_overlap = chunk_size // 4
    if chunk_overlap < 0 or chunk_overlap > max_overlap:
        raise ValueError(
            f"chunk_overlap must be between 0 and chunk_size // 4 ({max_overlap})."
        )


def deterministic_point_id(document_id: str, chunk_index: int) -> str:
    """Derive a deterministic RFC-4122 UUIDv5 point ID from (document_id, chunk_index)."""
    return str(
        uuid.uuid5(
            QDRANT_POINT_NAMESPACE, f"blueai-rag:{document_id}:{int(chunk_index)}"
        )
    )


def _extract_csv_row_documents(
    text: str, base_metadata: dict[str, object]
) -> list[Document] | None:
    """Preserve per-row access_scope/expires_at when extracted CSV rows carry ACL/TTL columns."""
    if not text.startswith("CSV row "):
        return None
    raw_blocks = [block.strip() for block in _CSV_ROW_SPLIT.split(text) if block.strip()]
    if not raw_blocks:
        return None

    row_docs: list[Document] = []
    found_governance_field = False
    for block in raw_blocks:
        row_meta: dict[str, object] = dict(base_metadata)
        for line in block.splitlines()[1:]:
            key, sep, raw_val = line.partition(":")
            if not sep:
                continue
            normalized_key = _CSV_METADATA_FIELD_MAP.get(
                key.strip().lower().replace(" ", "_")
            )
            val = raw_val.strip()
            if normalized_key and val:
                row_meta[normalized_key] = val
                if normalized_key in ("access_scope", "expires_at", "record_id"):
                    found_governance_field = True
        row_docs.append(Document(page_content=block, metadata=row_meta))

    return row_docs if found_governance_field else None


def build_document_chunks(
    *,
    document_id: str,
    owner_id: str,
    source_type: str,
    filename: str,
    text: str,
    chunk_size: int,
    chunk_overlap: int,
    access_scope: str | None = None,
    expires_at: str | None = None,
    extra_metadata: dict[str, object] | None = None,
) -> list[Document]:
    """Validate bounds and split an uploaded document while preserving ACL/TTL metadata."""
    validate_chunk_settings(chunk_size, chunk_overlap)
    if len(text) > MAX_EXTRACTED_CHARS:
        raise ValueError(
            f"Document text exceeds the {MAX_EXTRACTED_CHARS}-character limit."
        )

    base_metadata: dict[str, object] = {
        "document_id": document_id,
        "owner_id": owner_id,
        "filename": filename,
        "source": filename,
        "source_type": source_type or "USER_DOCUMENT",
        "approval_status": "READY",
    }
    if access_scope is not None and str(access_scope).strip():
        base_metadata["access_scope"] = str(access_scope).strip()
    if expires_at is not None and str(expires_at).strip():
        base_metadata["expires_at"] = str(expires_at).strip()
    if extra_metadata:
        for key, value in extra_metadata.items():
            if value is not None:
                base_metadata[key] = value

    source_documents: list[Document] | None = None
    if filename.lower().endswith(".csv") or text.startswith("CSV row "):
        source_documents = _extract_csv_row_documents(text, base_metadata)
    if source_documents is None:
        source_documents = [Document(page_content=text, metadata=base_metadata)]

    chunks = RecursiveCharacterTextSplitter(
        chunk_size=chunk_size,
        chunk_overlap=chunk_overlap,
        add_start_index=True,
        strip_whitespace=True,
    ).split_documents(source_documents)
    if not chunks:
        raise RuntimeError("Document produced no text chunks.")
    if len(chunks) > MAX_CHUNKS_PER_DOCUMENT:
        raise ValueError(
            f"Document exceeds the {MAX_CHUNKS_PER_DOCUMENT}-chunk limit."
        )
    for index, chunk in enumerate(chunks):
        chunk.metadata["chunk_index"] = index
    return chunks


class VectorBackend(ABC):
    """Abstract MVC persistence interface for vector indexing and similarity search."""

    backend_name: str = "faiss"
    scores_are_similarity: bool = False

    @abstractmethod
    def add_user_document(
        self,
        document_id: str,
        owner_id: str,
        source_type: str,
        filename: str,
        text: str,
        chunk_size: int,
        chunk_overlap: int,
        *,
        access_scope: str | None = None,
        expires_at: str | None = None,
        extra_metadata: dict[str, object] | None = None,
    ) -> int:
        """Split, embed and persist a document's chunks, returning chunk count."""

    @abstractmethod
    def purge_document(self, document_id: str) -> int:
        """Delete all vector chunks belonging to document_id."""

    @abstractmethod
    def is_index_present(self) -> bool:
        """Report whether the backend index/endpoint is configured and available."""


class QdrantVectorRepository(VectorBackend):
    """Pickle-free stateless Qdrant vector store speaking pure HTTP REST via httpx."""

    backend_name = "qdrant"
    scores_are_similarity = True

    def __init__(
        self,
        *,
        url: str | None = None,
        api_key: str | None = None,
        collection_name: str | None = None,
        timeout_seconds: float | None = None,
        client: httpx.Client | None = None,
        transport: httpx.BaseTransport | None = None,
        embeddings: object | None = None,
        embeddings_factory: object | None = None,
    ) -> None:
        self._explicit_url = url.strip().rstrip("/") if url is not None else None
        self._explicit_api_key = api_key.strip() if api_key is not None else None
        self._explicit_collection = (
            collection_name.strip() if collection_name is not None else None
        )
        self._explicit_timeout = timeout_seconds
        self._external_client = client
        self._transport = transport
        self._managed_client: httpx.Client | None = None
        self._managed_client_key: tuple[str, float] | None = None
        self._explicit_embeddings = embeddings
        self._embeddings_factory = embeddings_factory
        self._lock = threading.RLock()
        self._collection_ready = False
        self._vector_size: int | None = None

    @property
    def url(self) -> str:
        return (
            self._explicit_url if self._explicit_url is not None else _qdrant_url()
        )

    @property
    def api_key(self) -> str:
        return (
            self._explicit_api_key
            if self._explicit_api_key is not None
            else _qdrant_api_key()
        )

    @property
    def collection_name(self) -> str:
        return (
            self._explicit_collection
            if self._explicit_collection
            else _qdrant_collection()
        )

    @property
    def timeout_seconds(self) -> float:
        return (
            float(self._explicit_timeout)
            if self._explicit_timeout is not None
            else _qdrant_timeout_seconds()
        )

    def _embeddings(self) -> GoogleGenerativeAIEmbeddings:
        if self._explicit_embeddings is not None:
            return self._explicit_embeddings
        if callable(self._embeddings_factory):
            return self._embeddings_factory()
        return MeteredEmbeddings(model=_embedding_model())

    def _get_vectorstore(self) -> "QdrantVectorRepository":
        return self

    def is_index_present(self) -> bool:
        return bool(self.url)

    def close(self) -> None:
        with self._lock:
            if self._managed_client is not None:
                self._managed_client.close()
                self._managed_client = None
                self._managed_client_key = None

    def _client_and_url(self, path: str) -> tuple[httpx.Client, str]:
        base_url = self.url
        if not base_url:
            raise RuntimeError(
                "QDRANT_URL must be configured when VECTOR_BACKEND=qdrant."
            )
        full_url = f"{base_url}{path}"
        if self._external_client is not None:
            return self._external_client, full_url

        timeout = self.timeout_seconds
        key = (base_url, timeout)
        with self._lock:
            if self._managed_client is None or self._managed_client_key != key:
                if self._managed_client is not None:
                    self._managed_client.close()
                self._managed_client = httpx.Client(
                    timeout=timeout,
                    transport=self._transport,
                )
                self._managed_client_key = key
            return self._managed_client, full_url

    def _headers(self) -> dict[str, str]:
        headers = {"Content-Type": "application/json", **outbound_correlation_headers()}
        key = self.api_key
        if key:
            headers["api-key"] = key
        return headers

    def _request(
        self,
        method: str,
        path: str,
        *,
        json_body: dict[str, object] | None = None,
        params: dict[str, str] | None = None,
    ) -> httpx.Response:
        client, full_url = self._client_and_url(path)
        return client.request(
            method,
            full_url,
            headers=self._headers(),
            json=json_body,
            params=params,
        )

    def _collection_path(self, suffix: str = "") -> str:
        encoded = quote(self.collection_name, safe="")
        return f"/collections/{encoded}{suffix}"

    def ensure_collection(self, vector_size: int) -> None:
        """Auto-ensure the Qdrant collection exists with Cosine distance."""
        if vector_size <= 0:
            raise ValueError("vector_size must be a positive integer.")
        with self._lock:
            if self._collection_ready and self._vector_size in (None, vector_size):
                return
            check_resp = self._request("GET", self._collection_path())
            if check_resp.status_code == 200:
                self._collection_ready = True
                self._vector_size = vector_size
                return
            if check_resp.status_code != 404:
                check_resp.raise_for_status()

            create_resp = self._request(
                "PUT",
                self._collection_path(),
                json_body={
                    "vectors": {
                        "size": int(vector_size),
                        "distance": "Cosine",
                    }
                },
            )
            # Multi-replica race: another worker may create the collection simultaneously.
            if create_resp.status_code not in (200, 201, 409):
                create_resp.raise_for_status()
            self._collection_ready = True
            self._vector_size = vector_size

    def upsert_chunks(
        self,
        chunks: Sequence[Document],
        vectors: Sequence[Sequence[float]],
    ) -> list[str]:
        """Upsert embedded Document chunks into Qdrant with deterministic UUIDv5 IDs."""
        if len(chunks) != len(vectors):
            raise ValueError("chunks and vectors must have the same length.")
        if not chunks:
            return []

        vector_dim = len(vectors[0])
        self.ensure_collection(vector_dim)

        points: list[dict[str, object]] = []
        point_ids: list[str] = []
        for idx, (chunk, vector) in enumerate(zip(chunks, vectors)):
            if len(vector) != vector_dim:
                raise ValueError("All vectors in an upsert batch must share dimension.")
            metadata = dict(chunk.metadata or {})
            document_id = str(
                metadata.get("document_id") or metadata.get("source") or "unknown"
            )
            chunk_index = int(metadata.get("chunk_index", idx))
            point_id = deterministic_point_id(document_id, chunk_index)
            point_ids.append(point_id)

            payload: dict[str, object] = {
                **metadata,
                "text": chunk.page_content,
                "document_id": document_id,
                "owner_id": str(metadata.get("owner_id") or ""),
                "source": str(
                    metadata.get("source")
                    or metadata.get("filename")
                    or document_id
                ),
                "filename": str(
                    metadata.get("filename")
                    or metadata.get("citation_label")
                    or document_id
                ),
                "source_type": str(metadata.get("source_type") or "USER_DOCUMENT"),
                "chunk_index": chunk_index,
                "access_scope": str(metadata.get("access_scope") or ""),
                "expires_at": str(metadata.get("expires_at") or ""),
                "approval_status": str(metadata.get("approval_status") or "READY"),
            }
            points.append(
                {
                    "id": point_id,
                    "vector": [float(v) for v in vector],
                    "payload": payload,
                }
            )

        resp = self._request(
            "PUT",
            self._collection_path("/points"),
            params={"wait": "true"},
            json_body={"points": points},
        )
        resp.raise_for_status()
        return point_ids

    def add_user_document(
        self,
        document_id: str,
        owner_id: str,
        source_type: str,
        filename: str,
        text: str,
        chunk_size: int,
        chunk_overlap: int,
        *,
        access_scope: str | None = None,
        expires_at: str | None = None,
        extra_metadata: dict[str, object] | None = None,
    ) -> int:
        chunks = build_document_chunks(
            document_id=document_id,
            owner_id=owner_id,
            source_type=source_type,
            filename=filename,
            text=text,
            chunk_size=chunk_size,
            chunk_overlap=chunk_overlap,
            access_scope=access_scope,
            expires_at=expires_at,
            extra_metadata=extra_metadata,
        )
        texts = [chunk.page_content for chunk in chunks]
        vectors = self._embeddings().embed_documents(texts)
        self.ensure_collection(len(vectors[0]))
        self.delete_document(document_id)
        self.upsert_chunks(chunks, vectors)
        record_ingested_chunks(len(chunks))
        return len(chunks)

    @staticmethod
    def _build_search_filter(
        *,
        owner_id: str | None = None,
        document_id: str | None = None,
        document_ids: Sequence[str] | None = None,
    ) -> dict[str, object] | None:
        must: list[dict[str, object]] = []
        if owner_id is not None and str(owner_id).strip():
            must.append({"key": "owner_id", "match": {"value": str(owner_id)}})
        if document_id is not None and str(document_id).strip():
            must.append({"key": "document_id", "match": {"value": str(document_id)}})
        if document_ids is not None:
            cleaned = [str(item) for item in document_ids if str(item).strip()]
            if len(cleaned) == 1:
                must.append({"key": "document_id", "match": {"value": cleaned[0]}})
            elif cleaned:
                must.append({"key": "document_id", "match": {"any": cleaned}})
        return {"must": must} if must else None

    def similarity_search_with_score_by_vector(
        self,
        embedding: Sequence[float],
        k: int = 6,
        *,
        owner_id: str | None = None,
        document_id: str | None = None,
        document_ids: Sequence[str] | None = None,
    ) -> list[tuple[Document, float]]:
        """Query Qdrant `/points/search` and return `(Document, score)` tuples."""
        vector = [float(v) for v in embedding]
        if not vector or k <= 0:
            return []
        if document_ids is not None and len(document_ids) == 0:
            return []

        self.ensure_collection(len(vector))

        body: dict[str, object] = {
            "vector": vector,
            "limit": int(k),
            "with_payload": True,
        }
        qdrant_filter = self._build_search_filter(
            owner_id=owner_id,
            document_id=document_id,
            document_ids=document_ids,
        )
        if qdrant_filter is not None:
            body["filter"] = qdrant_filter

        resp = self._request(
            "POST",
            self._collection_path("/points/search"),
            json_body=body,
        )
        if resp.status_code == 404:
            self._collection_ready = False
            return []
        resp.raise_for_status()

        payload_json = resp.json() if resp.content else {}
        hits = payload_json.get("result") or []
        results: list[tuple[Document, float]] = []
        for hit in hits:
            raw_payload = dict(hit.get("payload") or {})
            text = str(
                raw_payload.pop("text", None)
                or raw_payload.pop("page_content", None)
                or ""
            )
            doc_id = str(
                raw_payload.get("document_id")
                or raw_payload.get("source")
                or "unknown"
            )
            if "record_id" not in raw_payload and "chunk_index" in raw_payload:
                raw_payload["record_id"] = f"{doc_id}:{raw_payload['chunk_index']}"
            score = float(hit.get("score", 0.0))
            results.append((Document(page_content=text, metadata=raw_payload), score))
        return results

    def similarity_search_with_score(
        self,
        query: str,
        k: int = 6,
        *,
        owner_id: str | None = None,
        document_id: str | None = None,
        document_ids: Sequence[str] | None = None,
    ) -> list[tuple[Document, float]]:
        query_vector = self._embeddings().embed_query(query)
        return self.similarity_search_with_score_by_vector(
            query_vector,
            k=k,
            owner_id=owner_id,
            document_id=document_id,
            document_ids=document_ids,
        )

    def delete_document(self, document_id: str) -> int:
        """Delete all points in Qdrant matching `document_id`."""
        if not document_id:
            return 0
        resp = self._request(
            "POST",
            self._collection_path("/points/delete"),
            params={"wait": "true"},
            json_body={
                "filter": {
                    "must": [
                        {
                            "key": "document_id",
                            "match": {"value": document_id},
                        }
                    ]
                }
            },
        )
        if resp.status_code == 404:
            self._collection_ready = False
            return 0
        resp.raise_for_status()
        body = resp.json() if resp.content else {}
        result = body.get("result")
        if isinstance(result, dict):
            for count_key in ("deleted", "count"):
                if isinstance(result.get(count_key), int):
                    return int(result[count_key])
        return 1

    def purge_document(self, document_id: str) -> int:
        return self.delete_document(document_id)

    def reset_collection(self) -> None:
        """Drop the entire Qdrant collection so subsequent writes recreate it cleanly."""
        with self._lock:
            resp = self._request("DELETE", self._collection_path())
            if resp.status_code not in (200, 404):
                resp.raise_for_status()
            self._collection_ready = False
            self._vector_size = None
