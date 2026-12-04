"""Gemini completion, bounded failover and token usage mapping."""

import logging
import time
import uuid

from langchain_core.messages import AIMessage, HumanMessage, SystemMessage
from langchain_google_genai import ChatGoogleGenerativeAI

from app.core.config import _chat_models, _completion_timeout_seconds
from app.models.schemas import (
    ChatCompletionRequest,
    ChatCompletionResponse,
    ChatMessage,
    CompletionChoice,
    CompletionUsage,
)

LOGGER = logging.getLogger("blueai.rag.completion")
_OVERLOAD_RETRY_DELAYS_SECONDS: tuple[float, ...] = (0.5, 1.5)


def _is_ambiguous_timeout(error: Exception) -> bool:
    if isinstance(error, TimeoutError):
        return True
    message = str(error).upper()
    return "TIMEOUT" in message or "TIMED OUT" in message


def _is_explicit_overload_error(error: Exception) -> bool:
    if _is_ambiguous_timeout(error):
        return False
    message = str(error).upper()
    return any(marker in message for marker in ("503", "UNAVAILABLE", "HIGH DEMAND"))


def _is_transient_completion_error(error: Exception) -> bool:
    message = str(error).upper()
    return any(
        marker in message
        for marker in (
            "429",
            "RESOURCE_EXHAUSTED",
            "500",
            "502",
            "503",
            "504",
            "UNAVAILABLE",
            "HIGH DEMAND",
            "TIMEOUT",
            "TIMED OUT",
            "CONNECTION RESET",
            "EMPTY RESPONSE",
        )
    )


def _extract_text(content: object) -> str:
    """Flatten a chat message body into plain text.

    Gemini 3 models answer with a list of content blocks, for example
    `[{"type": "text", "text": "...", "extras": {"signature": "..."}}]`, and may add
    reasoning blocks. Only text blocks belong in the answer; stringifying the list
    would leak its Python repr into the chat UI.
    """
    if isinstance(content, str):
        return content
    if isinstance(content, list):
        parts: list[str] = []
        for block in content:
            if isinstance(block, str):
                parts.append(block)
            elif isinstance(block, dict) and block.get("type", "text") == "text":
                text = block.get("text")
                if isinstance(text, str):
                    parts.append(text)
        return "".join(parts)
    return ""


class CompletionService:
    def complete(self, request: ChatCompletionRequest) -> ChatCompletionResponse:
        message_types = {
            "system": SystemMessage,
            "user": HumanMessage,
            "assistant": AIMessage,
        }
        messages = [
            message_types[message.role](content=message.content)
            for message in request.messages
        ]
        models = _chat_models()
        for index, model_name in enumerate(models):
            # The Java client sends an OpenAI-compatible model name, which
            # may not be a valid Gemini model. This service owns the model
            # choices and only fails over on temporary provider errors.
            llm_kwargs: dict[str, object] = {
                "model": model_name,
                "temperature": request.temperature,
                "max_tokens": request.max_tokens or 2048,
                "max_retries": 0 if request.operation_id else 1,
                "timeout": _completion_timeout_seconds(),
            }
            if (
                request.response_format is not None
                and request.response_format.type == "json_object"
            ):
                llm_kwargs["response_mime_type"] = "application/json"
            llm = ChatGoogleGenerativeAI(**llm_kwargs)
            has_fallback = index + 1 < len(models)
            retry_delays = () if has_fallback else _OVERLOAD_RETRY_DELAYS_SECONDS
            for attempt in range(len(retry_delays) + 1):
                try:
                    response = llm.invoke(messages)
                    content = _extract_text(response.content)
                    if not content.strip():
                        raise RuntimeError("Gemini returned an empty response.")
                    metadata = response.usage_metadata or {}
                    usage = None
                    if all(
                        key in metadata and metadata[key] is not None
                        for key in ("input_tokens", "output_tokens", "total_tokens")
                    ):
                        usage = CompletionUsage(
                            prompt_tokens=metadata["input_tokens"],
                            completion_tokens=metadata["output_tokens"],
                            total_tokens=metadata["total_tokens"],
                        )
                    return ChatCompletionResponse(
                        id=f"chatcmpl-{uuid.uuid4()}",
                        model=model_name,
                        choices=[
                            CompletionChoice(
                                message=ChatMessage(
                                    role="assistant", content=content.strip()
                                )
                            )
                        ],
                        usage=usage,
                    )
                except Exception as error:
                    if (
                        not has_fallback
                        and attempt < len(retry_delays)
                        and _is_explicit_overload_error(error)
                    ):
                        delay = retry_delays[attempt]
                        LOGGER.warning(
                            "Gemini chat model %s reported explicit overload (operation_id=%s); retrying in %.1fs (%s/%s).",
                            model_name,
                            request.operation_id,
                            delay,
                            attempt + 1,
                            len(retry_delays),
                        )
                        time.sleep(delay)
                        continue
                    can_failover = _is_transient_completion_error(error) and not (
                        request.operation_id and _is_ambiguous_timeout(error)
                    )
                    if not has_fallback or not can_failover:
                        LOGGER.exception(
                            "Gemini chat completion failed on model %s (operation_id=%s).",
                            model_name,
                            request.operation_id,
                        )
                        raise
                    LOGGER.warning(
                        "Gemini chat model %s is temporarily unavailable; trying configured fallback %s.",
                        model_name,
                        models[index + 1],
                    )
                    break
        raise RuntimeError("No Gemini chat model is configured.")
