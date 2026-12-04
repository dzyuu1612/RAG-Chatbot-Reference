"""HTTP request/response contracts; field names match the Java clients."""

from typing import Literal

from pydantic import BaseModel, Field


class RetrievalRequest(BaseModel):
    userId: str = Field(min_length=1, max_length=256)
    query: str = Field(min_length=1, max_length=8_000)
    limit: int = Field(default=6, ge=1, le=20)
    # Optional allowlist used by machine integrations. Legacy callers retain
    # their owner-scoped behavior when this is omitted.
    allowedDocumentIds: list[str] | None = Field(default=None, max_length=100)


class RetrievalMatch(BaseModel):
    documentId: str
    chunkId: str
    content: str
    score: float
    filename: str
    sourceType: str
    approvalStatus: str


class RetrievalResponse(BaseModel):
    matches: list[RetrievalMatch]
    embeddingTokens: int | None = Field(default=None, ge=0)
    embeddingCountMethod: Literal["COUNT_TOKENS", "USAGE_METADATA"] | None = None


class ChatMessage(BaseModel):
    role: Literal["system", "user", "assistant"]
    content: str = Field(min_length=1, max_length=32_000)


class ResponseFormat(BaseModel):
    type: Literal["text", "json_object"] = "text"


class ChatCompletionRequest(BaseModel):
    model: str | None = None
    messages: list[ChatMessage] = Field(min_length=1, max_length=50)
    temperature: float = Field(default=0.2, ge=0, le=2)
    max_tokens: int | None = Field(default=None, ge=1, le=8192)
    operation_id: str | None = Field(default=None, max_length=36)
    response_format: ResponseFormat | None = None


class CompletionChoice(BaseModel):
    message: ChatMessage


class CompletionUsage(BaseModel):
    prompt_tokens: int = Field(ge=0)
    completion_tokens: int = Field(ge=0)
    total_tokens: int = Field(ge=0)


class ChatCompletionResponse(BaseModel):
    id: str
    model: str
    choices: list[CompletionChoice]
    usage: CompletionUsage | None = None
