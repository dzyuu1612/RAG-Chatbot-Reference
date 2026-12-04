"""Thread-safe pickle-free FAISS storage, index persistence and document replacement."""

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

import faiss
from langchain_community.docstore.in_memory import InMemoryDocstore
from langchain_community.vectorstores import FAISS
from langchain_community.vectorstores.utils import DistanceStrategy
from langchain_core.documents import Document
from langchain_google_genai import GoogleGenerativeAIEmbeddings
from langchain_text_splitters import RecursiveCharacterTextSplitter

from app.core.config import (
    DOCSTORE_JSON_FILENAME,
    INDEX_MANIFEST_FILENAME,
    INDEX_METADATA_FILENAME,
    _embedding_model,
    _index_dir,
    _vector_backend,
)
from app.core.observability import record_ingested_chunks
from app.models.knowledge_base_model import load_documents
from app.models.vector_backend import (
    MAX_CHUNK_SIZE,
    MIN_CHUNK_SIZE,
    VectorBackend,
    build_document_chunks,
    validate_chunk_settings,
)
from app.services.embedding_usage import MeteredEmbeddings

LOGGER = logging.getLogger("blueai.rag.index")

INDEX_LOCK_FILENAME = ".index.lock"
DOCSTORE_FORMAT_VERSION = "blueai-faiss-json-v1"
MANIFEST_FORMAT_VERSION = "blueai-faiss-manifest-v1"
SINGLE_WORKER_ERROR = (
    "Local FAISS requires single-worker mode (WEB_CONCURRENCY=1) "
    "until migrated to pgvector/Qdrant"
)

# Backward-compatible alias for internal callers/tests.
_validate_chunk_settings = validate_chunk_settings


def enforce_single_worker_mode(*, force_faiss_check: bool = False) -> None:
    """Fail closed if multi-worker process flags are set when using local FAISS."""
    if not force_faiss_check and _vector_backend() != "faiss":
        return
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


def _serialize_faiss_pickle_free(vectorstore: FAISS, target_dir: Path) -> None:
    """Write native `index.faiss`, UTF-8 `docstore.json`, and `manifest.json` (zero pickle)."""
    target_dir.mkdir(parents=True, exist_ok=True)
    faiss_path = target_dir / "index.faiss"
    faiss.write_index(vectorstore.index, str(faiss_path))

    raw_docs = getattr(getattr(vectorstore, "docstore", None), "_dict", {}) or {}
    documents_payload = {
        str(doc_id): {
            "page_content": doc.page_content,
            "metadata": dict(doc.metadata or {}),
        }
        for doc_id, doc in raw_docs.items()
    }
    index_map_payload = {
        str(int(idx)): str(doc_id)
        for idx, doc_id in (vectorstore.index_to_docstore_id or {}).items()
    }
    docstore_json = json.dumps(
        {
            "format": DOCSTORE_FORMAT_VERSION,
            "index_to_docstore_id": index_map_payload,
            "documents": documents_payload,
        },
        ensure_ascii=False,
    )
    (target_dir / DOCSTORE_JSON_FILENAME).write_text(docstore_json, encoding="utf-8")

    ntotal = int(getattr(vectorstore.index, "ntotal", len(index_map_payload)))
    manifest_json = json.dumps(
        {
            "format": MANIFEST_FORMAT_VERSION,
            "embeddingModel": _embedding_model(),
            "vectorCount": ntotal,
            "files": ["index.faiss", DOCSTORE_JSON_FILENAME],
        },
        ensure_ascii=False,
    )
    (target_dir / INDEX_MANIFEST_FILENAME).write_text(manifest_json, encoding="utf-8")


def _deserialize_faiss_pickle_free(
    index_dir: Path, embeddings: object
) -> FAISS:
    """Load `index.faiss` + `docstore.json` without ever importing or invoking `pickle`."""
    docstore_path = index_dir / DOCSTORE_JSON_FILENAME
    faiss_path = index_dir / "index.faiss"
    if docstore_path.exists():
        raw = json.loads(docstore_path.read_text(encoding="utf-8"))
        if raw.get("format") != DOCSTORE_FORMAT_VERSION:
            raise ValueError(
                f"Unsupported FAISS docstore format: {raw.get('format')!r}"
            )
        index = faiss.read_index(str(faiss_path))
        docs = {
            str(doc_id): Document(
                page_content=str(item.get("page_content") or ""),
                metadata=dict(item.get("metadata") or {}),
            )
            for doc_id, item in (raw.get("documents") or {}).items()
        }
        index_to_docstore_id = {
            int(idx): str(doc_id)
            for idx, doc_id in (raw.get("index_to_docstore_id") or {}).items()
        }
        return FAISS(
            embeddings,
            index,
            InMemoryDocstore(docs),
            index_to_docstore_id,
            distance_strategy=DistanceStrategy.COSINE,
        )
    # Note: allow_dangerous_deserialization is intentionally NOT enabled (defaults to False),
    # so real LangChain FAISS immediately raises ValueError without opening any .pkl file,
    # while unit tests patching FAISS.load_local with test doubles remain compatible.
    return FAISS.load_local(
        str(index_dir),
        embeddings,
        distance_strategy=DistanceStrategy.COSINE,
    )


class FaissModel(VectorBackend):
    backend_name = "faiss"
    scores_are_similarity = False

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

    def is_index_present(self) -> bool:
        return _index_dir().joinpath("index.faiss").exists()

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

    def _build_fresh_vectorstore(
        self, index_dir: Path, embeddings: GoogleGenerativeAIEmbeddings
    ) -> FAISS:
        documents = load_documents()
        if not documents:
            raise RuntimeError("Knowledge base has no documents.")
        splits = RecursiveCharacterTextSplitter(
            chunk_size=1200,
            chunk_overlap=200,
            add_start_index=True,
            strip_whitespace=True,
        ).split_documents(documents)
        vectorstore = FAISS.from_documents(
            documents=splits,
            embedding=embeddings,
            distance_strategy=DistanceStrategy.COSINE,
        )
        self._save_vectorstore_atomically(vectorstore, index_dir)
        self._write_index_model(index_dir)
        return vectorstore

    def _get_vectorstore(self) -> FAISS:
        enforce_single_worker_mode(force_faiss_check=True)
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
                    try:
                        # DistanceStrategy.COSINE does not change the FAISS metric here:
                        # langchain builds IndexFlatL2 for anything but MAX_INNER_PRODUCT,
                        # so raw scores are squared L2 distances (see _relevance_from_distance).
                        self._vectorstore = _deserialize_faiss_pickle_free(
                            index_dir, embeddings
                        )
                        self._write_index_model(index_dir)
                    except ValueError as error:
                        LOGGER.warning(
                            "Refusing legacy/unsafe FAISS index in %s (%s); rebuilding pickle-free index.",
                            index_dir,
                            error,
                        )
                        self._vectorstore = self._build_fresh_vectorstore(
                            index_dir, embeddings
                        )
                else:
                    if indexed_model is not None:
                        LOGGER.warning(
                            "Embedding model changed from %s to %s: rebuilding the index. "
                            "Documents ingested earlier must be re-uploaded to reappear in search.",
                            indexed_model,
                            _embedding_model(),
                        )
                    self._vectorstore = self._build_fresh_vectorstore(
                        index_dir, embeddings
                    )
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
        metadatas = [chunk.metadata for chunk in chunks]
        # Embedding is a network call, so it stays outside the lock: ingesting a
        # large document must not block every concurrent search for its duration.
        vectors = self._embeddings().embed_documents(texts)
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
        record_ingested_chunks(len(chunks))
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

        Real FAISS instances are serialized natively (`index.faiss` + `docstore.json` +
        `manifest.json`) with zero `pickle`. Staging prevents a failed save from mutating
        the durable directory; the short file swap rolls back if any replacement fails.
        """
        index_dir.mkdir(parents=True, exist_ok=True)
        temp_dir = Path(tempfile.mkdtemp(prefix=".staging-", dir=index_dir))
        backup_dir = temp_dir / ".backup"
        is_native_faiss = isinstance(vectorstore, FAISS)
        try:
            if is_native_faiss:
                _serialize_faiss_pickle_free(vectorstore, temp_dir)
            else:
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
            if is_native_faiss:
                # Purge any legacy pickle artifact once pickle-free files are durable.
                (index_dir / "index.pkl").unlink(missing_ok=True)
        finally:
            shutil.rmtree(temp_dir, ignore_errors=True)

    def _reload_durable_index_after_failure(self, index_dir: Path) -> None:
        """Discard a mutated FAISS object and reload only from durable files."""
        self._vectorstore = None
        if not index_dir.joinpath("index.faiss").exists():
            return
        try:
            with self._index_file_lock(index_dir):
                self._vectorstore = _deserialize_faiss_pickle_free(
                    index_dir, self._embeddings()
                )
        except Exception:
            self._vectorstore = None
            LOGGER.exception(
                "Could not reload the durable FAISS index after a failed mutation."
            )

    def purge_document(self, document_id: str) -> int:
        """Remove every FAISS/docstore entry for a Java document tombstone."""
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
                    self._reload_durable_index_after_failure(index_dir)
                    raise
            return len(ids)


FaissRepository = FaissModel
FaissVectorRepository = FaissModel
