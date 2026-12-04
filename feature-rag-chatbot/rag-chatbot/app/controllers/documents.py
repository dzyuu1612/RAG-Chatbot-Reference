import logging
import os

from fastapi import APIRouter, Header, HTTPException

from app.controllers.ingestion_controller import request_run
from app.core.security import _require_worker_api_key
from app.services.runtime import runtime
from app.views.api_views import (
    format_document_purged_response,
    format_http_error,
    format_ingest_queued_response,
)

LOGGER = logging.getLogger("blueai.rag")
router = APIRouter()


@router.post("/v1/internal/ingest/run", status_code=202)
async def trigger_ingest(
    x_worker_api_key: str | None = Header(default=None),
) -> dict[str, str]:
    """Woken by the web app right after an upload. Authenticated with the shared worker
    key, exactly like the Java side authenticates the worker's own calls."""
    expected_key = os.getenv("JAVA_WORKER_API_KEY", "")
    if not expected_key or not os.getenv("JAVA_API_BASE_URL"):
        raise format_http_error(
            status_code=503, detail="Document worker is not configured."
        )
    _require_worker_api_key(x_worker_api_key)
    request_run()
    return format_ingest_queued_response()


@router.post("/v1/internal/documents/{document_id}/purge")
def purge_document(
    document_id: str, x_worker_api_key: str | None = Header(default=None)
) -> dict[str, object]:
    """Idempotently compact one deleted document out of FAISS and its docstore."""
    expected_key = os.getenv("JAVA_WORKER_API_KEY", "")
    if not expected_key:
        raise format_http_error(
            status_code=503, detail="Document worker is not configured."
        )
    _require_worker_api_key(x_worker_api_key)
    try:
        removed_chunks = runtime.purge_document(document_id)
    except Exception as exception:
        LOGGER.warning(
            "Could not purge document %s from the vector store: %s",
            document_id,
            exception,
        )
        raise format_http_error(
            status_code=503, detail="Document vector purge unavailable."
        ) from exception
    return format_document_purged_response(document_id, removed_chunks)
