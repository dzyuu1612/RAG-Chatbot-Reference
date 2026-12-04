"""Compatibility exports; worker controller lives in app.controllers.ingestion_controller."""

from app.controllers.ingestion_controller import (
    request_run,
    run_worker_once,
    start_worker,
    worker_loop,
    worker_status,
)
from app.services.document_parser import MAX_DOCUMENT_BYTES, extract_text

__all__ = [
    "MAX_DOCUMENT_BYTES",
    "extract_text",
    "request_run",
    "run_worker_once",
    "start_worker",
    "worker_loop",
    "worker_status",
]
