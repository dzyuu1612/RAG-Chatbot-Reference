"""API presentation helpers formatting HTTP responses and error payloads."""

from collections.abc import Sequence

from fastapi import HTTPException
from fastapi.responses import Response

PROMETHEUS_CONTENT_TYPE = "text/plain; version=0.0.4; charset=utf-8"

from app.models.schemas import (
    ChatCompletionResponse,
    ChatMessage,
    CompletionChoice,
    CompletionUsage,
    RetrievalMatch,
    RetrievalResponse,
)
from app.services.embedding_usage import Measurement


def format_health_response(
    *,
    gemini_configured: bool,
    chat_model: str,
    embedding_model: str,
    index_present: bool,
    index_embedding_model: str | None,
    document_worker_configured: bool,
    document_worker: dict[str, object],
    min_relevance: float,
    max_chunks_per_document: int,
    candidate_multiplier: int,
    production: bool = False,
) -> dict[str, object]:
    if production:
        return {
            "status": "ok",
            "indexPresent": index_present,
            "documentWorkerConfigured": document_worker_configured,
            "documentWorker": {
                "configured": bool(document_worker.get("configured")),
                "running": bool(document_worker.get("running")),
            },
        }
    return {
        "status": "ok",
        "provider": "gemini",
        "geminiConfigured": gemini_configured,
        "chatModel": chat_model,
        "embeddingModel": embedding_model,
        "indexPresent": index_present,
        "indexEmbeddingModel": index_embedding_model or "unknown",
        "documentWorkerConfigured": document_worker_configured,
        "documentWorker": document_worker,
        "retrievalTuning": {
            "minRelevance": min_relevance,
            "maxChunksPerDocument": max_chunks_per_document,
            "candidateMultiplier": candidate_multiplier,
        },
    }


def format_startup_readiness_response() -> dict[str, str]:
    return {"status": "ready", "provider": "gemini"}


def format_operational_readiness_response() -> dict[str, str]:
    return {"status": "ready", "provider": "gemini", "documentWorker": "ready"}


def format_retrieval_response(
    matches: list[RetrievalMatch], usage: Sequence[Measurement]
) -> RetrievalResponse:
    tokens = (
        sum(value.tokens for value in usage if value.tokens is not None)
        if all(value.tokens is not None for value in usage)
        else None
    )
    method = (
        "COUNT_TOKENS"
        if any(value.source == "COUNT_TOKENS" for value in usage)
        else "USAGE_METADATA"
    )
    return RetrievalResponse(
        matches=matches, embeddingTokens=tokens, embeddingCountMethod=method
    )


def build_chat_completion_response(
    *,
    completion_id: str,
    model: str,
    content: str,
    usage: CompletionUsage | None,
) -> ChatCompletionResponse:
    return ChatCompletionResponse(
        id=completion_id,
        model=model,
        choices=[
            CompletionChoice(
                message=ChatMessage(role="assistant", content=content)
            )
        ],
        usage=usage,
    )


def format_chat_completion_response(
    response: ChatCompletionResponse,
) -> ChatCompletionResponse:
    return response


def format_ingest_queued_response() -> dict[str, str]:
    return {"status": "queued"}


def format_document_purged_response(
    document_id: str, removed_chunks: int
) -> dict[str, object]:
    return {
        "status": "purged",
        "documentId": document_id,
        "removedChunks": removed_chunks,
    }


def format_http_error(
    status_code: int, detail: str, headers: dict[str, str] | None = None
) -> HTTPException:
    return HTTPException(status_code=status_code, detail=detail, headers=headers)


def format_metrics_response(metrics_payload: str) -> Response:
    return Response(content=metrics_payload, media_type=PROMETHEUS_CONTENT_TYPE)
