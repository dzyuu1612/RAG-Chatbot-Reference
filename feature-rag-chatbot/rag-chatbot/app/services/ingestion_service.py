"""Business logic for claiming, parsing, indexing and reporting uploaded documents."""

import asyncio
from collections.abc import Callable
import inspect
import logging

import httpx

from app.core.observability import outbound_correlation_headers
from app.services.document_parser import extract_text

LOGGER = logging.getLogger("blueai.rag.ingestion")

Indexer = Callable[..., int]
ParserFn = Callable[[bytes, str, str], str]


def _indexer_supports_governance_kwargs(indexer: Indexer) -> bool:
    try:
        params = inspect.signature(indexer).parameters.values()
    except (TypeError, ValueError):
        return False
    names = {param.name for param in params}
    has_var_kw = any(param.kind == inspect.Parameter.VAR_KEYWORD for param in params)
    return has_var_kw or ("access_scope" in names and "expires_at" in names)


def safe_failure_reason(error: Exception) -> str:
    """Return bounded public diagnostics, never provider bodies, URLs or credentials."""
    if isinstance(error, httpx.TimeoutException):
        return "Document service timed out."
    if isinstance(error, httpx.ConnectError):
        return "Document service connection failed."
    if isinstance(error, httpx.RequestError):
        return "Document service network request failed."
    if isinstance(error, httpx.HTTPStatusError):
        return f"Document service returned HTTP {error.response.status_code}."
    if isinstance(error, (ValueError, UnicodeError)):
        return "Document format or content is invalid."
    return "Document processing failed."


async def claim_and_process_documents(
    client: httpx.AsyncClient,
    base_url: str,
    api_key: str,
    indexer: Indexer,
    *,
    parser: ParserFn = extract_text,
) -> int:
    headers = {"X-Worker-Api-Key": api_key, **outbound_correlation_headers()}
    purge_response = await client.post(
        f"{base_url}/api/v1/internal/documents/purge",
        params={"limit": 100},
        headers=headers,
    )
    # A rolling deployment may briefly run an older Java API without the purge
    # endpoint. Keep ingestion compatible during that window, but surface any
    # other failure so the loop's bounded telemetry records it.
    if getattr(purge_response, "status_code", 200) not in (200, 404):
        purge_response.raise_for_status()
    response = await client.post(
        f"{base_url}/api/v1/internal/documents/claim",
        params={"limit": 5},
        headers=headers,
    )
    response.raise_for_status()
    documents = response.json()
    supports_governance_kwargs = _indexer_supports_governance_kwargs(indexer)
    for document in documents:
        document_id = document["id"]
        attempt_id = document["attemptId"]
        attempt_headers = {**headers, "X-Worker-Attempt-Id": attempt_id}
        try:
            content_response = await client.get(
                f"{base_url}/api/v1/internal/documents/{document_id}/content",
                headers=attempt_headers,
            )
            content_response.raise_for_status()
            # Parsers are blocking and must not stall health checks or other requests.
            text = await asyncio.to_thread(
                parser,
                content_response.content,
                document["contentType"],
                document["originalFilename"],
            )
            if not text.strip():
                raise ValueError("Document contains no extractable text.")

            access_scope = document.get("accessScope") or document.get("access_scope")
            expires_at = document.get("expiresAt") or document.get("expires_at")
            indexer_kwargs: dict[str, object] = {}
            if supports_governance_kwargs:
                if access_scope is not None:
                    indexer_kwargs["access_scope"] = access_scope
                if expires_at is not None:
                    indexer_kwargs["expires_at"] = expires_at

            chunk_count = await asyncio.to_thread(
                indexer,
                document_id,
                document["ownerId"],
                document.get("sourceType", "USER_DOCUMENT"),
                document["originalFilename"],
                text,
                document["requestedChunkSize"],
                document["requestedChunkOverlap"],
                **indexer_kwargs,
            )
            result = {
                "attemptId": attempt_id,
                "status": "READY",
                "producedChunkCount": chunk_count,
            }
            LOGGER.info("Indexed document %s into %s chunks", document_id, chunk_count)
        except Exception as exception:
            if (
                isinstance(exception, httpx.HTTPStatusError)
                and exception.response.status_code == 409
            ):
                LOGGER.info("Skipping stale document claim %s", document_id)
                continue
            reason = safe_failure_reason(exception)
            result = {
                "attemptId": attempt_id,
                "status": "FAILED",
                "failureReason": reason,
            }
            LOGGER.warning("Document %s failed: %s", document_id, reason)
        result_response = await client.patch(
            f"{base_url}/api/v1/internal/documents/{document_id}/result",
            headers=attempt_headers,
            json=result,
        )
        if getattr(result_response, "status_code", 200) == 409:
            LOGGER.info(
                "Document claim %s expired before its result was accepted", document_id
            )
            continue
        result_response.raise_for_status()
    return len(documents)
