import logging
import os
from datetime import datetime, timezone

from fastapi import APIRouter, HTTPException
from fastapi.responses import Response

from app.controllers.ingestion_controller import worker_status
from app.core.config import (
    DEFAULT_CHAT_MODEL,
    _embedding_model,
    _float_env,
    _index_dir,
    _int_env,
    _is_production_env,
)
from app.core.observability import render_prometheus_metrics
from app.services.runtime import RagRuntime, runtime
from app.views.api_views import (
    format_health_response,
    format_http_error,
    format_metrics_response,
    format_operational_readiness_response,
    format_startup_readiness_response,
)

LOGGER = logging.getLogger("blueai.rag")
router = APIRouter()


@router.get("/health")
def health() -> dict[str, object]:
    index_dir = _index_dir()
    return format_health_response(
        gemini_configured=runtime.is_gemini_configured(),
        chat_model=os.getenv("GEMINI_CHAT_MODEL", DEFAULT_CHAT_MODEL),
        embedding_model=_embedding_model(),
        index_present=runtime.is_index_present(),
        index_embedding_model=RagRuntime._read_index_model(index_dir),
        document_worker_configured=bool(
            os.getenv("JAVA_API_BASE_URL") and os.getenv("JAVA_WORKER_API_KEY")
        ),
        document_worker=worker_status(),
        min_relevance=_float_env("RAG_MIN_RELEVANCE", 0.0, 0.0, 1.0),
        max_chunks_per_document=_int_env("RAG_MAX_CHUNKS_PER_DOCUMENT", 3, 1, 20),
        candidate_multiplier=_int_env("RAG_CANDIDATE_MULTIPLIER", 8, 1, 40),
        production=_is_production_env(),
    )


@router.get("/ready")
def readiness() -> dict[str, str]:
    # Startup gate only: auth-api depends on this before it can start, so do not
    # require a successful Java worker poll here (that would be a dependency cycle).
    if not runtime.is_gemini_configured():
        raise format_http_error(
            status_code=503,
            detail="Gemini is not configured. Set GEMINI_API_KEY or GOOGLE_API_KEY.",
        )
    return format_startup_readiness_response()


@router.get("/readiness")
def operational_readiness() -> dict[str, str]:
    """Post-start deployment gate, with no billable provider request."""
    readiness()
    worker = worker_status()
    if not worker.get("configured") or not worker.get("running"):
        raise format_http_error(
            status_code=503, detail="Document worker is not running or configured."
        )
    if int(worker.get("consecutiveFailures", 0)) >= 3:
        raise format_http_error(
            status_code=503, detail="Document worker has sustained polling failures."
        )
    try:
        last_success = datetime.fromisoformat(str(worker.get("lastSuccessAt")))
        if last_success.tzinfo is None:
            raise ValueError("Worker timestamp must include a timezone.")
        age = (datetime.now(timezone.utc) - last_success).total_seconds()
    except (TypeError, ValueError):
        raise format_http_error(
            status_code=503,
            detail="Document worker has not completed a successful poll.",
        ) from None
    max_age = max(180, int(worker.get("intervalSeconds", 5)) * 3)
    if age < -5 or age > max_age:
        raise format_http_error(
            status_code=503, detail="Document worker has no recent successful poll."
        )
    return format_operational_readiness_response()


@router.get("/metrics", include_in_schema=False)
def metrics() -> Response:
    """Prometheus 0.0.4 exposition endpoint scraped on the private backend network."""
    return format_metrics_response(render_prometheus_metrics())
