from contextlib import contextmanager
import logging
import os
import threading

from fastapi import APIRouter, Header, HTTPException

from app.core.security import _require_worker_api_key
from app.models.schemas import ChatCompletionRequest, ChatCompletionResponse
from app.services.runtime import runtime
from app.services.provider_error import provider_http_error

LOGGER = logging.getLogger("blueai.rag")
router = APIRouter()

_DEFAULT_MAX_CONCURRENT_REQUESTS = 16
_SEMAPHORE_LOCK = threading.Lock()
_SEMAPHORE_LIMIT = _DEFAULT_MAX_CONCURRENT_REQUESTS
_CONCURRENCY_SEMAPHORE = threading.Semaphore(_DEFAULT_MAX_CONCURRENT_REQUESTS)


def read_max_concurrent_requests() -> int:
    raw = os.getenv("RAG_MAX_CONCURRENT_REQUESTS", str(_DEFAULT_MAX_CONCURRENT_REQUESTS))
    try:
        parsed = int(raw)
    except (TypeError, ValueError):
        return _DEFAULT_MAX_CONCURRENT_REQUESTS
    return max(1, parsed)


def get_concurrency_semaphore() -> threading.Semaphore:
    global _SEMAPHORE_LIMIT, _CONCURRENCY_SEMAPHORE
    target_limit = read_max_concurrent_requests()
    with _SEMAPHORE_LOCK:
        if target_limit != _SEMAPHORE_LIMIT:
            _SEMAPHORE_LIMIT = target_limit
            _CONCURRENCY_SEMAPHORE = threading.Semaphore(target_limit)
        return _CONCURRENCY_SEMAPHORE


@contextmanager
def inference_concurrency_slot():
    semaphore = get_concurrency_semaphore()
    if not semaphore.acquire(blocking=False):
        raise HTTPException(
            status_code=503,
            detail="RAG service is at capacity. Please retry shortly.",
            headers={"Retry-After": "1"},
        )
    try:
        yield
    finally:
        semaphore.release()


@router.post("/v1/chat/completions", response_model=ChatCompletionResponse)
def chat_completions(
    request: ChatCompletionRequest,
    x_worker_api_key: str | None = Header(default=None),
) -> ChatCompletionResponse:
    _require_worker_api_key(x_worker_api_key)
    with inference_concurrency_slot():
        try:
            return runtime.complete(request)
        except Exception as exception:
            raise provider_http_error(exception, 502) from exception
