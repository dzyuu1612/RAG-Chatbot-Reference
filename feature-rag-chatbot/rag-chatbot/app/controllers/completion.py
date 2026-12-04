import logging

from fastapi import APIRouter, Header, HTTPException

from app.core.security import _require_worker_api_key
from app.models.schemas import ChatCompletionRequest, ChatCompletionResponse
from app.services.provider_error import provider_http_error
from app.services.runtime import runtime
from app.views.api_views import format_chat_completion_response

LOGGER = logging.getLogger("blueai.rag")
router = APIRouter()


@router.post("/v1/chat/completions", response_model=ChatCompletionResponse)
def chat_completions(
    request: ChatCompletionRequest,
    x_worker_api_key: str | None = Header(default=None),
) -> ChatCompletionResponse:
    _require_worker_api_key(x_worker_api_key)
    try:
        return format_chat_completion_response(runtime.complete(request))
    except Exception as exception:
        raise provider_http_error(exception, 502) from exception
