"""Normalize, rank and filter retrieval matches before returning evidence."""

from datetime import date, datetime, timezone
import hashlib
import inspect
import re

from app.core.config import _float_env, _int_env
from app.models.schemas import RetrievalMatch

WHITESPACE = re.compile(r"\s+")
ALLOWED_SHARED_SOURCE_TYPES = frozenset(
    {"ENTERPRISE_DOCUMENT", "SYNTHETIC_DEMO", "APPROVED_KB"}
)
NON_RESTRICTED_ACCESS_SCOPES = frozenset(
    {"", "PUBLIC", "PUBLIC_SAFE", "INTERNAL", "PARTNER"}
)


def _normalize_query(query: str) -> str:
    return WHITESPACE.sub(" ", query).strip()


def _relevance_from_distance(distance: float) -> float:
    """Map a FAISS squared-L2 distance to an approximate cosine similarity in [0, 1]."""
    return max(0.0, min(1.0, 1.0 - float(distance) / 2.0))


def _relevance_from_score(raw_score: float, *, scores_are_similarity: bool) -> float:
    if scores_are_similarity:
        return max(0.0, min(1.0, float(raw_score)))
    return _relevance_from_distance(raw_score)


def _content_fingerprint(content: str) -> str:
    return hashlib.sha256(_normalize_query(content).encode("utf-8")).hexdigest()


def _is_not_expired(metadata: dict, now_utc: datetime) -> bool:
    raw_value = metadata.get("expires_at")
    if raw_value is None:
        return True
    if isinstance(raw_value, datetime):
        expiry_dt = (
            raw_value.replace(tzinfo=timezone.utc)
            if raw_value.tzinfo is None
            else raw_value.astimezone(timezone.utc)
        )
        return not (expiry_dt < now_utc)
    raw = str(raw_value).strip()
    if not raw:
        return True
    try:
        if len(raw) == 10 and "T" not in raw and " " not in raw:
            expiry_date = date.fromisoformat(raw)
            return now_utc.date() <= expiry_date
        normalized = raw[:-1] + "+00:00" if raw.endswith("Z") else raw
        expiry_dt = datetime.fromisoformat(normalized)
        if expiry_dt.tzinfo is None:
            expiry_dt = expiry_dt.replace(tzinfo=timezone.utc)
        return not (expiry_dt.astimezone(timezone.utc) < now_utc)
    except ValueError:
        return False


def _is_scope_authorized(metadata: dict, allow_restricted: bool) -> bool:
    if allow_restricted:
        return True
    raw_scope = str(metadata.get("access_scope") or "").strip().upper()
    return raw_scope in NON_RESTRICTED_ACCESS_SCOPES


def _is_chunk_visible(
    metadata: dict, user_id: str, now_utc: datetime, allow_restricted: bool
) -> bool:
    source_type = str(metadata.get("source_type") or "").strip()
    if source_type == "USER_DOCUMENT":
        owner_id = str(metadata.get("owner_id") or "")
        return (
            bool(user_id)
            and owner_id == user_id
            and _is_not_expired(metadata, now_utc)
        )
    if source_type in ALLOWED_SHARED_SOURCE_TYPES:
        return _is_not_expired(metadata, now_utc) and _is_scope_authorized(
            metadata, allow_restricted
        )
    # Deny-by-default for any unknown or missing source_type.
    return False


def _select_diverse(
    matches: list[RetrievalMatch], limit: int, per_document_limit: int
) -> list[RetrievalMatch]:
    """Keep the best matches while stopping one document from filling every slot."""
    selected: list[RetrievalMatch] = []
    deferred: list[RetrievalMatch] = []
    used_per_document: dict[str, int] = {}
    for match in matches:
        if len(selected) >= limit:
            break
        used = used_per_document.get(match.documentId, 0)
        if used >= per_document_limit:
            deferred.append(match)
            continue
        used_per_document[match.documentId] = used + 1
        selected.append(match)
    for match in deferred:
        if len(selected) >= limit:
            break
        selected.append(match)
    selected.sort(key=lambda match: match.score, reverse=True)
    return selected


def _collect_visible_matches(
    results: list[tuple[object, float]],
    user_id: str,
    allowed_document_ids: list[str] | None,
    minimum_relevance: float,
    *,
    allow_restricted: bool = False,
    now_utc: datetime | None = None,
    scores_are_similarity: bool = False,
) -> list[RetrievalMatch]:
    current_time = now_utc if now_utc is not None else datetime.now(timezone.utc)
    visible: list[RetrievalMatch] = []
    seen_chunks: set[str] = set()
    for index, (document, raw_score) in enumerate(results):
        metadata = document.metadata
        if not _is_chunk_visible(metadata, user_id, current_time, allow_restricted):
            continue
        source_type = str(metadata.get("source_type") or "")
        document_id = str(
            metadata.get("document_id") or metadata.get("source") or "unknown"
        )
        if (
            allowed_document_ids is not None
            and document_id not in allowed_document_ids
        ):
            continue
        relevance = _relevance_from_score(
            raw_score, scores_are_similarity=scores_are_similarity
        )
        if relevance < minimum_relevance:
            continue
        fingerprint = _content_fingerprint(document.page_content)
        if fingerprint in seen_chunks:
            continue
        seen_chunks.add(fingerprint)
        chunk_id = str(metadata.get("record_id") or f"{document_id}:{index}")
        visible.append(
            RetrievalMatch(
                documentId=document_id,
                chunkId=chunk_id,
                content=document.page_content,
                score=relevance,
                filename=str(
                    metadata.get("filename")
                    or metadata.get("citation_label")
                    or document_id
                ),
                sourceType=source_type,
                approvalStatus=str(metadata.get("approval_status") or "UNKNOWN"),
            )
        )
    return visible


def _supports_document_ids_kwarg(fn: object) -> bool:
    if not callable(fn):
        return False
    try:
        params = inspect.signature(fn).parameters.values()
    except (TypeError, ValueError):
        return False
    return any(
        param.name == "document_ids"
        or param.kind == inspect.Parameter.VAR_KEYWORD
        for param in params
    )


class RetrievalService:
    def __init__(self, repository: object) -> None:
        self.repository = repository

    @staticmethod
    def _vector_search(
        store: object,
        normalized_query: str,
        query_vector: list[float] | None,
        k: int,
        *,
        allowed_document_ids: list[str] | None = None,
    ) -> list[tuple[object, float]]:
        by_vector = getattr(store, "similarity_search_with_score_by_vector", None)
        if query_vector is not None and callable(by_vector):
            if allowed_document_ids is not None and _supports_document_ids_kwarg(
                by_vector
            ):
                return by_vector(
                    query_vector, k=k, document_ids=allowed_document_ids
                )
            return by_vector(query_vector, k=k)
        by_query = getattr(store, "similarity_search_with_score")
        if allowed_document_ids is not None and _supports_document_ids_kwarg(
            by_query
        ):
            return by_query(
                normalized_query, k=k, document_ids=allowed_document_ids
            )
        return by_query(normalized_query, k=k)

    def search(
        self,
        user_id: str,
        query: str,
        limit: int,
        allowed_document_ids: list[str] | None = None,
    ) -> list[RetrievalMatch]:
        normalized_query = _normalize_query(query)
        if not normalized_query:
            return []
        if allowed_document_ids is not None and not allowed_document_ids:
            return []

        candidates = min(
            max(limit * _int_env("RAG_CANDIDATE_MULTIPLIER", 8, 1, 40), 40),
            _int_env("RAG_MAX_CANDIDATES", 200, limit, 1_000),
        )
        minimum_relevance = _float_env("RAG_MIN_RELEVANCE", 0.0, 0.0, 1.0)
        per_document_limit = _int_env("RAG_MAX_CHUNKS_PER_DOCUMENT", 3, 1, 20)

        with self.repository._lock:
            initial_store = self.repository._get_vectorstore()
            initial_index = getattr(initial_store, "index", None)
            initial_ntotal = getattr(initial_index, "ntotal", None)
            if initial_ntotal == 0:
                return []
            if (
                allowed_document_ids is not None
                and initial_ntotal is not None
                and initial_ntotal > 100_000
            ):
                raise RuntimeError(
                    "Integration retrieval index exceeds the 100,000-vector allowlist scan limit."
                )
            supports_vector_search = callable(
                getattr(
                    initial_store, "similarity_search_with_score_by_vector", None
                )
            )

        # Compute query embedding ONCE outside _lock so Gemini network I/O never
        # blocks concurrent search/ingest/purge and progressive k-expansion never
        # re-embeds the same query.
        query_vector = (
            self.repository._embeddings().embed_query(normalized_query)
            if supports_vector_search
            else None
        )

        with self.repository._lock:
            store = self.repository._get_vectorstore()
            scores_are_similarity = bool(
                getattr(store, "scores_are_similarity", False)
            )
            index = getattr(store, "index", None)
            ntotal = getattr(index, "ntotal", None)
            if ntotal == 0:
                return []

            if allowed_document_ids is not None:
                if ntotal is not None and ntotal > 100_000:
                    raise RuntimeError(
                        "Integration retrieval index exceeds the 100,000-vector allowlist scan limit."
                    )
                search_k = ntotal if ntotal is not None else candidates
                results = self._vector_search(
                    store,
                    normalized_query,
                    query_vector,
                    search_k,
                    allowed_document_ids=allowed_document_ids,
                )
                visible = _collect_visible_matches(
                    results,
                    user_id,
                    allowed_document_ids,
                    minimum_relevance,
                    scores_are_similarity=scores_are_similarity,
                )
                return _select_diverse(visible, limit, per_document_limit)

            search_k = min(candidates, ntotal) if ntotal is not None else candidates
            max_scan = min(ntotal, 100_000) if ntotal is not None else None
            while True:
                results = self._vector_search(
                    store, normalized_query, query_vector, search_k
                )
                visible = _collect_visible_matches(
                    results,
                    user_id,
                    None,
                    minimum_relevance,
                    scores_are_similarity=scores_are_similarity,
                )
                if (
                    len(visible) >= limit
                    or max_scan is None
                    or search_k >= max_scan
                    or len(results) < search_k
                ):
                    break
                search_k = min(max_scan, search_k * 4)

        return _select_diverse(visible, limit, per_document_limit)
