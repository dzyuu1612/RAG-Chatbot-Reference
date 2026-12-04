"""Environment configuration shared by the HTTP service and CLI."""

import os
from pathlib import Path

from dotenv import load_dotenv

PROJECT_DIR = Path(__file__).resolve().parents[2]


def _is_production_env() -> bool:
    return os.getenv("APP_ENV", "").strip().lower() in ("prod", "production")


def _load_dotenv_if_allowed(dotenv_path: Path | None = None) -> bool:
    if _is_production_env():
        return False
    target = dotenv_path if dotenv_path is not None else PROJECT_DIR / ".env"
    return load_dotenv(target, override=False)


_load_dotenv_if_allowed()

DEFAULT_CHAT_MODEL = "gemini-3-flash-preview"
DEFAULT_EMBEDDING_MODEL = "gemini-embedding-001"
DEFAULT_COMPLETION_TIMEOUT_SECONDS = 30
INDEX_METADATA_FILENAME = "index_meta.json"
DOCSTORE_JSON_FILENAME = "docstore.json"
INDEX_MANIFEST_FILENAME = "manifest.json"

DEFAULT_VECTOR_BACKEND = "faiss"
SUPPORTED_VECTOR_BACKENDS = frozenset({"faiss", "qdrant"})
DEFAULT_QDRANT_COLLECTION = "blueai_rag_chunks"
DEFAULT_QDRANT_TIMEOUT_SECONDS = 10.0


def _int_env(name: str, default: int, minimum: int, maximum: int) -> int:
    try:
        value = int(os.getenv(name, str(default)))
    except ValueError:
        return default
    return max(minimum, min(maximum, value))


def _float_env(name: str, default: float, minimum: float, maximum: float) -> float:
    try:
        value = float(os.getenv(name, str(default)))
    except ValueError:
        return default
    return max(minimum, min(maximum, value))


def _embedding_model() -> str:
    return os.getenv("GEMINI_EMBEDDING_MODEL", DEFAULT_EMBEDDING_MODEL)


def _completion_timeout_seconds() -> int:
    return _int_env(
        "GEMINI_COMPLETION_TIMEOUT_SECONDS",
        DEFAULT_COMPLETION_TIMEOUT_SECONDS,
        5,
        120,
    )


def _chat_models() -> list[str]:
    primary = os.getenv("GEMINI_CHAT_MODEL", DEFAULT_CHAT_MODEL).strip()
    fallbacks = os.getenv("GEMINI_CHAT_FALLBACK_MODELS", "gemini-3.5-flash-lite")
    configured = [primary, *(item.strip() for item in fallbacks.split(","))]
    # 30s default provider timeout fits within Java's 45s read timeout.
    # Java owns request retries; nesting SDK retries would multiply cost.
    return list(dict.fromkeys(model for model in configured if model))[:2]


def _index_dir() -> Path:
    return Path(os.getenv("RAG_INDEX_DIR", ".rag-index"))


def _vector_backend() -> str:
    raw = (
        os.getenv("VECTOR_BACKEND")
        or os.getenv("RAG_VECTOR_BACKEND")
        or DEFAULT_VECTOR_BACKEND
    )
    backend = raw.strip().lower()
    if backend not in SUPPORTED_VECTOR_BACKENDS:
        raise ValueError(
            f"Unsupported VECTOR_BACKEND '{backend}'. Expected one of: "
            f"{', '.join(sorted(SUPPORTED_VECTOR_BACKENDS))}."
        )
    return backend


def _qdrant_url() -> str:
    return os.getenv("QDRANT_URL", "").strip().rstrip("/")


def _qdrant_api_key() -> str:
    return os.getenv("QDRANT_API_KEY", "").strip()


def _qdrant_collection() -> str:
    value = os.getenv("QDRANT_COLLECTION", DEFAULT_QDRANT_COLLECTION).strip()
    return value or DEFAULT_QDRANT_COLLECTION


def _qdrant_timeout_seconds() -> float:
    return _float_env(
        "QDRANT_TIMEOUT_SECONDS", DEFAULT_QDRANT_TIMEOUT_SECONDS, 0.5, 120.0
    )


VECTOR_BACKEND = os.getenv("VECTOR_BACKEND", DEFAULT_VECTOR_BACKEND).strip().lower() or DEFAULT_VECTOR_BACKEND
QDRANT_URL = _qdrant_url()
QDRANT_API_KEY = _qdrant_api_key()
QDRANT_COLLECTION = _qdrant_collection()
QDRANT_TIMEOUT_SECONDS = _qdrant_timeout_seconds()
