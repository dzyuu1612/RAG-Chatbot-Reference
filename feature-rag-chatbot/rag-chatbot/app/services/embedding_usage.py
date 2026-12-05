"""Capture official embedding usage without leaking it between worker requests."""

from collections import deque
from collections.abc import Callable
from contextlib import contextmanager
from contextvars import ContextVar
from dataclasses import dataclass
import os
import time

import httpx
from google.genai.types import CountTokensConfig, HttpOptions, HttpRetryOptions
from langchain_google_genai import GoogleGenerativeAIEmbeddings

_NON_RETRYABLE_STATUS_CODES = {400, 401, 403, 404}
_RATE_LIMIT_BACKOFF_SECONDS = (20, 40, 65, 65, 65, 65)
_TRANSIENT_BACKOFF_SECONDS = (3, 8, 15)
_TPM_WINDOW_SECONDS = 60.0
_TPM_MARGIN_SECONDS = 1.0
_PACER_SLEEP_STEP_SECONDS = 30.0


class EmbeddingRateLimitError(RuntimeError):
    """Raised when provider or quota rate-limit retries are exhausted."""


@dataclass
class Measurement:
    tokens: int | None
    source: str


_query_usage: ContextVar[list[Measurement] | None] = ContextVar("query_usage", default=None)


@contextmanager
def query_usage():
    values: list[Measurement] = []
    token = _query_usage.set(values)
    try:
        yield values
    finally:
        _query_usage.reset(token)


def _int_env(name: str, default: int, *, minimum: int = 0) -> int:
    raw = os.getenv(name)
    if raw is None or not raw.strip():
        return max(minimum, default)
    try:
        return max(minimum, int(raw))
    except ValueError:
        return max(minimum, default)


def _iter_error_chain(error: BaseException):
    seen: set[int] = set()
    current: BaseException | None = error
    while current is not None and id(current) not in seen:
        seen.add(id(current))
        yield current
        current = current.__cause__ or current.__context__


def _extract_status_code(error: BaseException) -> int | None:
    for attr in ("code", "status_code"):
        value = getattr(error, attr, None)
        if isinstance(value, int) and not isinstance(value, bool):
            return value
    response = getattr(error, "response", None)
    status_code = getattr(response, "status_code", None)
    if isinstance(status_code, int) and not isinstance(status_code, bool):
        return status_code
    return None


def _is_non_retryable(error: BaseException) -> bool:
    if isinstance(error, ValueError):
        return True
    for err in _iter_error_chain(error):
        if _extract_status_code(err) in _NON_RETRYABLE_STATUS_CODES:
            return True
    return False


def _is_rate_limit_error(error: BaseException) -> bool:
    if _is_non_retryable(error):
        return False
    for err in _iter_error_chain(error):
        if _extract_status_code(err) == 429:
            return True
        status = str(getattr(err, "status", "") or "").upper()
        message = str(err).upper()
        if "RESOURCE_EXHAUSTED" in status or "RESOURCE_EXHAUSTED" in message or "429" in message:
            return True
    return False


def _is_transient_provider_error(error: BaseException) -> bool:
    if _is_non_retryable(error):
        return False
    for err in _iter_error_chain(error):
        if _extract_status_code(err) in (500, 503):
            return True
        status = str(getattr(err, "status", "") or "").upper()
        message = str(err).upper()
        if any(token in status or token in message for token in ("503", "UNAVAILABLE", "500", "DEADLINE_EXCEEDED")):
            return True
    return False


def _extract_retry_after_seconds(error: BaseException) -> float | None:
    for err in _iter_error_chain(error):
        headers = getattr(err, "headers", None)
        if headers is None:
            response = getattr(err, "response", None)
            headers = getattr(response, "headers", None)
        if headers is not None and hasattr(headers, "get"):
            raw = headers.get("Retry-After") or headers.get("retry-after")
            if raw is not None:
                try:
                    value = float(raw)
                except (TypeError, ValueError):
                    value = None
                if value is not None and value > 0:
                    return min(value, 65.0)
    return None


def _prompt_tokens(result) -> int | None:
    metadata = getattr(result, "usage_metadata", None)
    value = getattr(metadata, "prompt_token_count", None)
    return value if isinstance(value, int) and value >= 0 else None


def _worker_quota(path: str, body: dict, *, heartbeat: Callable[[], None] | None = None):
    if os.getenv("AI_TOKEN_QUOTA_ENABLED", "false").lower() != "true":
        return None
    base = os.environ["JAVA_API_BASE_URL"].rstrip("/")
    # The destination is deployment configuration, never supplied by an HTTP caller.
    max_attempts = 10 if path == "reserve" else 1
    for attempt in range(max_attempts):
        response = httpx.post(
            f"{base}/api/v1/internal/documents/ai-quota/{path}", json=body,
            headers={"X-Worker-Api-Key": os.environ["JAVA_WORKER_API_KEY"]}, timeout=10,
            follow_redirects=False,
        )
        if path == "release" and response.status_code == 404:
            return None
        # Background indexing can wait for a minute window without replaying provider work.
        if path == "reserve" and response.status_code == 429 and attempt < max_attempts - 1:
            try:
                delay = int(float(response.headers.get("Retry-After", "60")))
            except (TypeError, ValueError):
                delay = 60
            sleep_seconds = min(max(1, delay), 65)
            if heartbeat is not None:
                heartbeat()
            time.sleep(sleep_seconds)
            continue
        response.raise_for_status()
        return response.json() if response.content else None


def _wait_for_tpm_window(
    window: deque[tuple[float, int]],
    est_tokens: int,
    ceiling: int,
    on_batch_progress: Callable[[], None] | None,
) -> None:
    if ceiling <= 0:
        return
    while True:
        now = time.monotonic()
        while window and now - window[0][0] >= _TPM_WINDOW_SECONDS:
            window.popleft()
        window_tokens = sum(tokens for _, tokens in window)
        if not window or window_tokens + est_tokens <= ceiling:
            return
        oldest_ts = window[0][0]
        remaining = max(0.0, (oldest_ts + _TPM_WINDOW_SECONDS) - now + _TPM_MARGIN_SECONDS)
        if on_batch_progress is not None:
            on_batch_progress()
        while remaining > 0:
            step = min(remaining, _PACER_SLEEP_STEP_SECONDS)
            time.sleep(step)
            remaining -= step
            if on_batch_progress is not None:
                on_batch_progress()
        # Ensure mocked time.sleep without mocked time.monotonic does not spin forever.
        if window and window[0][0] == oldest_ts and (time.monotonic() - oldest_ts) < _TPM_WINDOW_SECONDS:
            window.popleft()


class MeteredEmbeddings(GoogleGenerativeAIEmbeddings):
    """Keep the same task types, dimensions and vectors as the existing adapter."""

    def _embed(self, contents, task_type, title=None, dimensions=None):
        options = HttpOptions(timeout=12_000, retry_options=HttpRetryOptions(attempts=1))
        texts = [contents] if isinstance(contents, str) else [content["parts"][0]["text"] for content in contents]
        if isinstance(contents, list) and len(texts) > 1 and all(len(t.encode("utf-8")) <= 2040 for t in texts):
            total = self.client.models.count_tokens(
                model=self.model,
                contents=contents,
                config=CountTokensConfig(http_options=options),
            ).total_tokens
            counted = None if total is None else total + len(texts)
        else:
            counts = [
                self.client.models.count_tokens(
                    model=self.model,
                    contents=text,
                    config=CountTokensConfig(http_options=options),
                ).total_tokens
                for text in texts
            ]
            # embedding-001 silently truncates overlong input. Count the complete text before embedding.
            if self.model.removeprefix("models/") == "gemini-embedding-001" and any(
                count is None or count > 2040 for count in counts
            ):
                raise ValueError("Embedding input exceeds the model's safe token limit.")
            counted = sum(counts) if all(count is not None for count in counts) else None
        config = self._build_config(task_type=task_type, title=title,
                                    output_dimensionality=dimensions or self.output_dimensionality)
        config.http_options = options
        result = self.client.models.embed_content(model=self.model, contents=contents, config=config)
        actual = _prompt_tokens(result)
        return result, Measurement(actual if actual is not None else counted,
                                   "USAGE_METADATA" if actual is not None else "COUNT_TOKENS")

    def embed_query(self, text: str, *, task_type=None, title=None, output_dimensionality=None):
        result, measurement = self._embed(text, task_type or self.task_type or "RETRIEVAL_QUERY", title, output_dimensionality)
        collector = _query_usage.get()
        if collector is not None:
            collector.append(measurement)
        return list(result.embeddings[0].values)

    def embed_documents(
        self,
        texts: list[str],
        *,
        batch_size=100,
        task_type=None,
        titles=None,
        output_dimensionality=None,
        on_batch_progress: Callable[[], None] | None = None,
    ):
        vectors = []
        # Bound each batch below the demo embedding TPM ceiling. Never bill ingestion to a querying user.
        max_items = min(batch_size, _int_env("EMBEDDING_MAX_BATCH_ITEMS", 20, minimum=1))
        batches: list[list[str]] = []
        batch: list[str] = []
        size = 1024
        for text in texts:
            length = len(text.encode("utf-8"))
            if batch and (size + length > 20_000 or len(batch) >= max_items):
                batches.append(batch)
                batch, size = [], 1024
            batch.append(text)
            size += length
        if batch:
            batches.append(batch)

        tpm_ceiling = _int_env("EMBEDDING_TPM_CEILING", 22000, minimum=0)
        max_rate_limit_retries = _int_env("EMBEDDING_RATE_LIMIT_MAX_RETRIES", 6, minimum=0)
        window: deque[tuple[float, int]] = deque()
        offset = 0
        for batch in batches:
            batch_bytes = sum(len(text.encode("utf-8")) for text in batch)
            est_tokens = max(256, batch_bytes // 3)
            title = titles[offset] if titles and len(batch) == 1 else None
            contents = [{"parts": [{"text": text}]} for text in batch]
            effective_task_type = task_type or self.task_type or "RETRIEVAL_DOCUMENT"

            rate_limit_attempts = 0
            transient_attempts = 0
            while True:
                _wait_for_tpm_window(window, est_tokens, tpm_ceiling, on_batch_progress)
                reservation = None
                try:
                    reservation = _worker_quota(
                        "reserve",
                        {"inputBound": 1024 + batch_bytes},
                        heartbeat=on_batch_progress,
                    )
                    result, measurement = self._embed(
                        contents,
                        effective_task_type,
                        title,
                        output_dimensionality,
                    )
                except Exception as error:
                    if reservation:
                        try:
                            _worker_quota("release", {"reservation": reservation})
                        except Exception:
                            pass
                    if _is_rate_limit_error(error):
                        if rate_limit_attempts >= max_rate_limit_retries:
                            raise EmbeddingRateLimitError("AI embedding rate limit exceeded.") from error
                        retry_after = _extract_retry_after_seconds(error)
                        schedule_delay = _RATE_LIMIT_BACKOFF_SECONDS[
                            min(rate_limit_attempts, len(_RATE_LIMIT_BACKOFF_SECONDS) - 1)
                        ]
                        delay = retry_after if retry_after is not None else schedule_delay
                        rate_limit_attempts += 1
                    elif _is_transient_provider_error(error):
                        if transient_attempts >= len(_TRANSIENT_BACKOFF_SECONDS):
                            raise
                        delay = _TRANSIENT_BACKOFF_SECONDS[transient_attempts]
                        transient_attempts += 1
                    else:
                        raise
                    if on_batch_progress is not None:
                        on_batch_progress()
                    time.sleep(delay)
                    continue

                tokens = measurement.tokens
                if reservation and tokens is not None:
                    _worker_quota(
                        "confirm",
                        {"reservation": reservation, "promptTokens": tokens, "measurement": measurement.source},
                    )
                window.append((time.monotonic(), tokens if tokens is not None else est_tokens))
                vectors.extend(list(embedding.values) for embedding in result.embeddings)
                offset += len(batch)
                if on_batch_progress is not None:
                    on_batch_progress()
                break
        return vectors
