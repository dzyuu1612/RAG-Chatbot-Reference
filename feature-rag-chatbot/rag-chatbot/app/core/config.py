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
