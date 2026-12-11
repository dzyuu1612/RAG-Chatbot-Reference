"""Thread-safe FAISS storage, index persistence and document replacement."""

from collections.abc import Callable, Sequence
from contextlib import contextmanager
import json
import logging
import os
import shutil
import tempfile
import threading
import time
from pathlib import Path

if os.name == "nt":
    import msvcrt
else:
    import fcntl

from langchain_community.vectorstores import FAISS
from langchain_community.vectorstores.utils import DistanceStrategy
from langchain_core.documents import Document
from langchain_google_genai import GoogleGenerativeAIEmbeddings
from langchain_text_splitters import RecursiveCharacterTextSplitter

from app.core.config import INDEX_METADATA_FILENAME, _embedding_model, _index_dir, _int_env
from app.repositories.knowledge_base import load_documents
from app.services.document_parser import (
    MAX_CHUNKS_PER_DOCUMENT,
    MAX_EXTRACTED_CHARS,
    ParsedSegment,
)
from app.services.embedding_usage import MeteredEmbeddings

LOGGER = logging.getLogger("blueai.rag.index")

MIN_CHUNK_SIZE = 200
MAX_CHUNK_SIZE = 4_000
INDEX_LOCK_FILENAME = ".index.lock"
SINGLE_WORKER_ERROR = (
    "Local FAISS requires single-worker mode (WEB_CONCURRENCY=1) "
    "until migrated to pgvector/Qdrant"
)


def enforce_single_worker_mode() -> None:
    """Fail closed if multi-worker process flags are set for local FAISS."""
    for env_name in ("WEB_CONCURRENCY", "UVICORN_WORKERS"):
        raw = os.getenv(env_name, "").strip()
        if not raw:
            continue
        try:
            workers = int(raw)
        except ValueError as error:
            raise RuntimeError(SINGLE_WORKER_ERROR) from error
        if workers != 1:
            raise RuntimeError(SINGLE_WORKER_ERROR)


class _ReentrantFileLockState:
    def __init__(self) -> None:
        self.rlock = threading.RLock()
        self.depth = 0
        self.handle = None


_FILE_LOCKS_GUARD = threading.Lock()
_FILE_LOCKS: dict[Path, _ReentrantFileLockState] = {}


def _acquire_os_lock(fd: int) -> None:
    if os.name == "nt":
        os.lseek(fd, 0, os.SEEK_SET)
        msvcrt.locking(fd, msvcrt.LK_NBLCK, 1)
    else:
        fcntl.flock(fd, fcntl.LOCK_EX | fcntl.LOCK_NB)


def _release_os_lock(fd: int) -> None:
    if os.name == "nt":
        os.lseek(fd, 0, os.SEEK_SET)
        msvcrt.locking(fd, msvcrt.LK_UNLCK, 1)
    else:
        fcntl.flock(fd, fcntl.LOCK_UN)


@contextmanager
def acquire_index_file_lock(index_dir: Path, timeout_seconds: float = 30.0):
    """Acquire a re-entrant in-process + cross-process OS lock on `.index.lock`."""
    index_dir.mkdir(parents=True, exist_ok=True)
    lock_path = (index_dir / INDEX_LOCK_FILENAME).resolve()
    with _FILE_LOCKS_GUARD:
        state = _FILE_LOCKS.get(lock_path)
        if state is None:
            state = _ReentrantFileLockState()
            _FILE_LOCKS[lock_path] = state

    deadline = time.monotonic() + max(0.05, timeout_seconds)
    if not state.rlock.acquire(timeout=max(0.05, timeout_seconds)):
        raise TimeoutError(f"Timed out waiting for FAISS index lock {lock_path}")
    try:
        if state.depth == 0:
            handle = lock_path.open("a+b")
            fd = handle.fileno()
            try:
                while True:
                    try:
                        _acquire_os_lock(fd)
                        break
                    except OSError as error:
                        if time.monotonic() >= deadline:
                            raise TimeoutError(
                                f"Timed out waiting for FAISS file lock {lock_path}"
                            ) from error
                        time.sleep(0.02)
            except BaseException:
                handle.close()
                raise
            state.handle = handle
        state.depth += 1
        try:
            yield lock_path
        finally:
            state.depth -= 1
            if state.depth == 0 and state.handle is not None:
                handle = state.handle
                state.handle = None
                try:
                    _release_os_lock(handle.fileno())
                finally:
                    handle.close()
    finally:
        state.rlock.release()


def _validate_chunk_settings(chunk_size: int, chunk_overlap: int) -> None:
    if chunk_size < MIN_CHUNK_SIZE or chunk_size > MAX_CHUNK_SIZE:
        raise ValueError(
            f"chunk_size must be between {MIN_CHUNK_SIZE} and {MAX_CHUNK_SIZE}."
        )
    max_overlap = chunk_size // 4
    if chunk_overlap < 0 or chunk_overlap > max_overlap:
        raise ValueError(
            f"chunk_overlap must be between 0 and chunk_size // 4 ({max_overlap})."
        )


def _append_split_segment(
    chunks: list[Document],
    splitter: RecursiveCharacterTextSplitter,
    segment_text: str,
    metadata: dict[str, object],
    context_prefix: str,
) -> None:
    sub_chunks = splitter.split_documents(
        [Document(page_content=segment_text, metadata=dict(metadata))]
    )
    prefix_tag = f"[{context_prefix}]" if context_prefix else ""
    for index, sub_chunk in enumerate(sub_chunks):
        if (
            index > 0
            and prefix_tag
            and not sub_chunk.page_content.startswith(prefix_tag)
        ):
            sub_chunk.page_content = f"{prefix_tag}\n{sub_chunk.page_content}"
        chunks.append(sub_chunk)


def _build_user_chunks(
    document_id: str,
    owner_id: str,
    source_type: str,
    filename: str,
    text: str,
    chunk_size: int,
    chunk_overlap: int,
    segments: Sequence[ParsedSegment] | None = None,
) -> list[Document]:
    """Split a user document into vectorstore chunks, preserving structured rows."""
    base_metadata: dict[str, object] = {
        "document_id": document_id,
        "owner_id": owner_id,
        "filename": filename,
        "source_type": source_type,
        "approval_status": "READY",
    }
    splitter = RecursiveCharacterTextSplitter(
        chunk_size=chunk_size,
        chunk_overlap=chunk_overlap,
        add_start_index=True,
        strip_whitespace=True,
    )
    if segments is None:
        return splitter.split_documents(
            [Document(page_content=text, metadata=dict(base_metadata))]
        )

    structured_row_max_chars = _int_env(
        "RAG_STRUCTURED_ROW_MAX_CHARS", 2400, 500, 3500
    )
    chunks: list[Document] = []
    for segment in segments:
        if not segment.text.strip():
            continue
        segment_metadata = {**(segment.metadata or {}), **base_metadata}
        if segment.preserve_whole:
            row_limit = max(chunk_size, structured_row_max_chars)
            if len(segment.text) <= row_limit:
                chunks.append(
                    Document(
                        page_content=segment.text,
                        metadata=dict(segment_metadata),
                    )
                )
            else:
                _append_split_segment(
                    chunks,
                    splitter,
                    segment.text,
                    segment_metadata,
                    segment.context_prefix,
                )
        else:
            _append_split_segment(
                chunks,
                splitter,
                segment.text,
                segment_metadata,
                segment.context_prefix,
            )
    return chunks


class FaissRepository:
    def __init__(self) -> None:
        enforce_single_worker_mode()
        self._lock = threading.RLock()
        self._vectorstore: FAISS | None = None

    def _embeddings(self) -> GoogleGenerativeAIEmbeddings:
        # task_type is left unset on purpose: langchain-google-genai then applies
        # RETRIEVAL_DOCUMENT when indexing and RETRIEVAL_QUERY when searching,
        # which is what Gemini recommends for RAG.
        return MeteredEmbeddings(model=_embedding_model())

    @staticmethod
    def is_gemini_configured() -> bool:
        return bool(os.getenv("GOOGLE_API_KEY") or os.getenv("GEMINI_API_KEY"))

    @staticmethod
    def _index_file_lock(index_dir: Path, timeout_seconds: float = 30.0):
        return acquire_index_file_lock(index_dir, timeout_seconds=timeout_seconds)

    @staticmethod
    def _read_index_model(index_dir: Path) -> str | None:
        metadata_path = index_dir / INDEX_METADATA_FILENAME
        if not metadata_path.exists():
            return None
        try:
            return json.loads(metadata_path.read_text(encoding="utf-8")).get(
                "embeddingModel"
            )
        except (OSError, ValueError) as error:
            LOGGER.warning(
                "Unreadable index metadata, treating the index as current: %s", error
            )
            return None

    @staticmethod
    def _write_index_model(index_dir: Path) -> None:
        temp_path: Path | None = None
        try:
            index_dir.mkdir(parents=True, exist_ok=True)
            fd, raw_temp = tempfile.mkstemp(
                prefix=".index_meta-", suffix=".tmp", dir=index_dir
            )
            temp_path = Path(raw_temp)
            payload = json.dumps({"embeddingModel": _embedding_model()}).encode("utf-8")
            try:
                os.write(fd, payload)
                os.fsync(fd)
            finally:
                os.close(fd)
            os.replace(temp_path, index_dir / INDEX_METADATA_FILENAME)
        except OSError as error:
            if temp_path is not None:
                temp_path.unlink(missing_ok=True)
            LOGGER.warning("Could not record index metadata: %s", error)

    def _get_vectorstore(self) -> FAISS:
        enforce_single_worker_mode()
        with self._lock:
            if self._vectorstore is not None:
                return self._vectorstore
            index_dir = _index_dir()
            with self._index_file_lock(index_dir):
                embeddings = self._embeddings()
                indexed_model = self._read_index_model(index_dir)
                reusable = index_dir.joinpath(
                    "index.faiss"
                ).exists() and indexed_model in (None, _embedding_model())
                if reusable:
                    # DistanceStrategy.COSINE does not change the FAISS metric here:
                    # langchain builds IndexFlatL2 for anything but MAX_INNER_PRODUCT,
                    # so raw scores are squared L2 distances (see _relevance_from_distance).
                    self._vectorstore = FAISS.load_local(
                        str(index_dir),
                        embeddings,
                        allow_dangerous_deserialization=True,
                        distance_strategy=DistanceStrategy.COSINE,
                    )
                    self._write_index_model(index_dir)
                else:
                    if indexed_model is not None:
                        LOGGER.warning(
                            "Embedding model changed from %s to %s: rebuilding the index. "
                            "Documents ingested earlier must be re-uploaded to reappear in search.",
                            indexed_model,
                            _embedding_model(),
                        )
                    documents = load_documents()
                    if not documents:
                        raise RuntimeError("Knowledge base has no documents.")
                    splits = RecursiveCharacterTextSplitter(
                        chunk_size=1200,
                        chunk_overlap=200,
                        add_start_index=True,
                        strip_whitespace=True,
                    ).split_documents(documents)
                    self._vectorstore = FAISS.from_documents(
                        documents=splits,
                        embedding=embeddings,
                        distance_strategy=DistanceStrategy.COSINE,
                    )
                    self._save_vectorstore_atomically(self._vectorstore, index_dir)
                    self._write_index_model(index_dir)
            return self._vectorstore

    def add_user_document(
        self,
        document_id: str,
        owner_id: str,
        source_type: str,
        filename: str,
        text: str,
        chunk_size: int,
        chunk_overlap: int,
        heartbeat: Callable[[], None] | None = None,
        segments: Sequence[ParsedSegment] | None = None,
    ) -> int:
        _validate_chunk_settings(chunk_size, chunk_overlap)
        if len(text) > MAX_EXTRACTED_CHARS:
            raise ValueError(
                f"Document text exceeds the {MAX_EXTRACTED_CHARS}-character limit."
            )
        chunks = _build_user_chunks(
            document_id=document_id,
            owner_id=owner_id,
            source_type=source_type,
            filename=filename,
            text=text,
            chunk_size=chunk_size,
            chunk_overlap=chunk_overlap,
            segments=segments,
        )
        if not chunks:
            raise RuntimeError("Document produced no text chunks.")
        if len(chunks) > MAX_CHUNKS_PER_DOCUMENT:
            raise ValueError(
                f"Document exceeds the {MAX_CHUNKS_PER_DOCUMENT}-chunk limit."
            )
        texts = [chunk.page_content for chunk in chunks]
        metadatas = [chunk.metadata for chunk in chunks]
        # Embedding is a network call, so it stays outside the lock: ingesting a
        # large document must not block every concurrent search for its duration.
        embeddings = self._embeddings()
        if heartbeat is not None:
            vectors = embeddings.embed_documents(texts, on_batch_progress=heartbeat)
        else:
            vectors = embeddings.embed_documents(texts)
        with self._lock:
            vectorstore = self._get_vectorstore()
            # Java may retry the same claim after the durable index was saved but
            # before its result PATCH completed. Replace this document's chunks
            # while holding the same lock used by search/purge so a retry cannot
            # accumulate duplicate vectors. Embedding remains outside the lock.
            index_dir = _index_dir()
            with self._index_file_lock(index_dir):
                try:
                    self._delete_document_vectors(vectorstore, document_id)
                    vectorstore.add_embeddings(
                        list(zip(texts, vectors)), metadatas=metadatas
                    )
                    self._save_vectorstore_atomically(vectorstore, index_dir)
                except Exception:
                    # Never expose unsaved chunks after a failed durable replacement.
                    self._reload_durable_index_after_failure(index_dir)
                    raise
                self._write_index_model(index_dir)
        return len(chunks)

    @staticmethod
    def _delete_document_vectors(vectorstore: FAISS, document_id: str) -> list[str]:
        docstore = getattr(vectorstore, "docstore", None)
        documents = getattr(docstore, "_dict", {})
        ids = [
            vector_id
            for vector_id, document in documents.items()
            if str(document.metadata.get("document_id") or "") == document_id
        ]
        if ids:
            delete = getattr(vectorstore, "delete", None)
            if not callable(delete):
                raise RuntimeError(
                    "The FAISS backend does not support safe document replacement."
                )
            delete(ids)
        return ids

    @staticmethod
    def _save_vectorstore_atomically(vectorstore: FAISS, index_dir: Path) -> None:
        """Stage in the writable index volume and swap each file with rollback.

        FAISS.save_local writes more than one file. Staging prevents a failed save
        from mutating the durable directory; the short file swap is serialized by
        RagRuntime's lock and rolls back if any replacement fails.
        """
        # Only the index volume is writable for the non-root runtime, not /app.
        # Staging inside it also keeps file renames on the same filesystem.
        # Never rename the mounted directory itself.
        index_dir.mkdir(parents=True, exist_ok=True)
        temp_dir = Path(tempfile.mkdtemp(prefix=".staging-", dir=index_dir))
        backup_dir = temp_dir / ".backup"
        try:
            vectorstore.save_local(str(temp_dir))
            staged_files = [path for path in temp_dir.iterdir() if path.is_file()]
            if not staged_files:
                raise RuntimeError("FAISS save produced no durable index files.")
            index_dir.mkdir(parents=True, exist_ok=True)
            backup_dir.mkdir()
            backups: list[tuple[Path, Path]] = []
            installed: list[Path] = []
            try:
                for staged in staged_files:
                    target = index_dir / staged.name
                    if target.exists():
                        backup = backup_dir / staged.name
                        os.replace(target, backup)
                        backups.append((target, backup))
                for staged in staged_files:
                    target = index_dir / staged.name
                    os.replace(staged, target)
                    installed.append(target)
            except Exception:
                for target in installed:
                    target.unlink(missing_ok=True)
                for target, backup in reversed(backups):
                    os.replace(backup, target)
                raise
        finally:
            shutil.rmtree(temp_dir, ignore_errors=True)

    def _reload_durable_index_after_failure(self, index_dir: Path) -> None:
        """Discard a mutated FAISS object and reload only from durable files."""
        self._vectorstore = None
        if not index_dir.joinpath("index.faiss").exists():
            return
        try:
            with self._index_file_lock(index_dir):
                self._vectorstore = FAISS.load_local(
                    str(index_dir),
                    self._embeddings(),
                    allow_dangerous_deserialization=True,
                    distance_strategy=DistanceStrategy.COSINE,
                )
        except Exception:
            self._vectorstore = None
            LOGGER.exception(
                "Could not reload the durable FAISS index after a failed mutation."
            )

    def purge_document(self, document_id: str) -> int:
        """Remove every FAISS/docstore entry for a Java document tombstone.

        The operation is serialized with search and ingestion, saves the compacted
        index only after FAISS accepts the deletion, and is idempotent when the
        document is already absent. A failure leaves the in-memory and on-disk
        index untouched so the Java retention loop can retry it.
        """
        with self._lock:
            index_dir = _index_dir()
            if self._vectorstore is None:
                if not index_dir.joinpath("index.faiss").exists():
                    return 0
                self._vectorstore = self._get_vectorstore()
            vectorstore = self._vectorstore
            docstore = getattr(vectorstore, "docstore", None)
            documents = getattr(docstore, "_dict", {})
            ids = [
                vector_id
                for vector_id, document in documents.items()
                if str(document.metadata.get("document_id") or "") == document_id
            ]
            if not ids:
                return 0
            delete = getattr(vectorstore, "delete", None)
            if not callable(delete):
                raise RuntimeError(
                    "The FAISS backend does not support safe document deletion."
                )
            with self._index_file_lock(index_dir):
                delete(ids)
                try:
                    self._save_vectorstore_atomically(vectorstore, index_dir)
                    self._write_index_model(index_dir)
                except Exception:
                    # delete() mutates the in-memory FAISS object before persistence.
                    # Never report success from that object after save failure: restore
                    # the durable view or force the next retry to reload/fail closed.
                    self._reload_durable_index_after_failure(index_dir)
                    raise
            return len(ids)
