"""Background worker polling loop controller, wakeup triggers and worker telemetry."""

import asyncio
import logging
import os
from datetime import datetime, timezone

import httpx

from app.core.config import _is_production_env
from app.services.document_parser import extract_text
from app.services.ingestion_service import (
    Indexer,
    claim_and_process_documents,
    safe_failure_reason,
)

LOGGER = logging.getLogger("blueai.rag.ingestion")

# Alias preserved for callers/tests inspecting bounded diagnostic mapping.
_safe_failure_reason = safe_failure_reason

# Set by the web app right after an upload so chunking starts immediately instead of
# waiting for the next poll. The pull model itself is unchanged: the loop still claims.
_run_requested = asyncio.Event()
_worker_task: asyncio.Task | None = None

_state: dict[str, object] = {
    "lastRunAt": None,
    "lastSuccessAt": None,
    "lastError": None,
    "claimedTotal": 0,
    "consecutiveFailures": 0,
}


def _now() -> str:
    return datetime.now(timezone.utc).isoformat()


def _interval() -> int:
    try:
        return max(2, int(os.getenv("DOCUMENT_WORKER_INTERVAL_SECONDS", "5")))
    except ValueError:
        return 5


def request_run() -> None:
    """Wake the worker loop now. Safe to call from any coroutine on the same loop."""
    _run_requested.set()


def worker_status() -> dict[str, object]:
    """Non-secret worker telemetry for /health, so a misconfigured worker is visible."""
    status: dict[str, object] = {
        "configured": bool(
            os.getenv("JAVA_API_BASE_URL") and os.getenv("JAVA_WORKER_API_KEY")
        ),
        "running": _worker_task is not None and not _worker_task.done(),
        "intervalSeconds": _interval(),
        **_state,
    }
    if not _is_production_env():
        status["javaApiBaseUrl"] = os.getenv("JAVA_API_BASE_URL") or ""
    return status


def _record_failure(description: str) -> None:
    _state["lastError"] = description
    _state["consecutiveFailures"] = int(_state["consecutiveFailures"]) + 1
    LOGGER.warning(
        "Document worker poll failed (%s consecutive): %s",
        _state["consecutiveFailures"],
        description,
    )


async def _sleep_or_trigger(delay: float) -> None:
    try:
        await asyncio.wait_for(_run_requested.wait(), timeout=delay)
        _run_requested.clear()
    except asyncio.TimeoutError:
        pass


async def run_worker_once(
    client: httpx.AsyncClient, base_url: str, api_key: str, indexer: Indexer
) -> int:
    return await claim_and_process_documents(
        client, base_url, api_key, indexer, parser=extract_text
    )


async def worker_loop(indexer: Indexer) -> None:
    base_url = os.getenv("JAVA_API_BASE_URL", "").rstrip("/")
    api_key = os.getenv("JAVA_WORKER_API_KEY", "")
    if not base_url or not api_key:
        LOGGER.warning(
            "Document worker disabled: JAVA_API_BASE_URL or JAVA_WORKER_API_KEY is missing."
        )
        return
    LOGGER.info("Document worker polling %s every %ss", base_url, _interval())
    async with httpx.AsyncClient(timeout=60) as client:
        while True:
            _state["lastRunAt"] = _now()
            try:
                processed = await run_worker_once(client, base_url, api_key, indexer)
                _state["claimedTotal"] = int(_state["claimedTotal"]) + processed
                _state["lastSuccessAt"] = _now()
                _state["lastError"] = None
                _state["consecutiveFailures"] = 0
                delay = 0.2 if processed else _interval()
            except asyncio.CancelledError:
                raise
            except httpx.HTTPStatusError as error:
                _record_failure(f"Java document API: {_safe_failure_reason(error)}")
                delay = _interval()
            except httpx.ConnectError:
                _record_failure(
                    "Cannot connect to Java document API. Start the Java backend "
                    "and check JAVA_API_BASE_URL (local default: http://127.0.0.1:8080)."
                )
                delay = _interval()
            except Exception as error:
                _record_failure(_safe_failure_reason(error))
                delay = _interval()
            await _sleep_or_trigger(delay)


def start_worker(indexer: Indexer) -> asyncio.Task | None:
    global _worker_task
    if not os.getenv("JAVA_API_BASE_URL") or not os.getenv("JAVA_WORKER_API_KEY"):
        _worker_task = None
        return None
    _worker_task = asyncio.create_task(worker_loop(indexer))
    return _worker_task
