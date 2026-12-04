"""Correlation context (X-Request-Id / W3C traceparent) and Prometheus metrics."""

from contextvars import ContextVar, Token
import threading
import uuid

from app.core.config import DEFAULT_VECTOR_BACKEND, _vector_backend

MAX_REQUEST_ID_LENGTH = 128
MAX_TRACEPARENT_LENGTH = 256

_REQUEST_ID_CTX: ContextVar[str | None] = ContextVar("blueai_request_id", default=None)
_TRACEPARENT_CTX: ContextVar[str | None] = ContextVar("blueai_traceparent", default=None)


def _is_safe_header_value(value: str, max_length: int) -> bool:
    if not value or len(value) > max_length:
        return False
    return all(32 <= ord(ch) <= 126 for ch in value)


def resolve_request_id(incoming: str | None) -> str:
    """Preserve a safe incoming X-Request-Id or mint a new UUIDv4."""
    candidate = (incoming or "").strip()
    if _is_safe_header_value(candidate, MAX_REQUEST_ID_LENGTH):
        return candidate
    return str(uuid.uuid4())


def sanitize_traceparent(incoming: str | None) -> str | None:
    """Return a safe single-line W3C traceparent header value if provided."""
    candidate = (incoming or "").strip()
    if _is_safe_header_value(candidate, MAX_TRACEPARENT_LENGTH):
        return candidate
    return None


def set_correlation_context(
    request_id: str, traceparent: str | None
) -> tuple[Token[str | None], Token[str | None]]:
    req_token = _REQUEST_ID_CTX.set(request_id)
    trace_token = _TRACEPARENT_CTX.set(traceparent)
    return req_token, trace_token


def reset_correlation_context(
    tokens: tuple[Token[str | None], Token[str | None]]
) -> None:
    req_token, trace_token = tokens
    _REQUEST_ID_CTX.reset(req_token)
    _TRACEPARENT_CTX.reset(trace_token)


def get_request_id() -> str | None:
    return _REQUEST_ID_CTX.get()


def get_traceparent() -> str | None:
    return _TRACEPARENT_CTX.get()


def outbound_correlation_headers() -> dict[str, str]:
    headers: dict[str, str] = {}
    request_id = get_request_id()
    if request_id:
        headers["X-Request-Id"] = request_id
    traceparent = get_traceparent()
    if traceparent:
        headers["traceparent"] = traceparent
    return headers


def _escape_prometheus_label(value: str) -> str:
    return (
        value.replace("\\", "\\\\")
        .replace("\n", "\\n")
        .replace('"', '\\"')
    )


class PrometheusMetricsRegistry:
    """In-process thread-safe metrics registry exporting Prometheus text 0.0.4."""

    def __init__(self) -> None:
        self._lock = threading.Lock()
        self._http_requests: dict[tuple[str, str, str], int] = {}
        self._ingested_chunks_total: int = 0

    def record_http_request(self, method: str, path: str, status_code: int) -> None:
        key = (method.upper(), path or "/", str(int(status_code)))
        with self._lock:
            self._http_requests[key] = self._http_requests.get(key, 0) + 1

    def record_ingested_chunks(self, count: int) -> None:
        if count <= 0:
            return
        with self._lock:
            self._ingested_chunks_total += int(count)

    def reset(self) -> None:
        with self._lock:
            self._http_requests.clear()
            self._ingested_chunks_total = 0

    def render(self) -> str:
        try:
            active_backend = _vector_backend()
        except ValueError:
            active_backend = DEFAULT_VECTOR_BACKEND

        with self._lock:
            request_snapshot = sorted(self._http_requests.items())
            ingested_total = self._ingested_chunks_total

        lines = [
            "# HELP rag_http_requests_total Total HTTP requests handled by the BlueAI RAG service.",
            "# TYPE rag_http_requests_total counter",
        ]
        for (method, path, status), count in request_snapshot:
            escaped_method = _escape_prometheus_label(method)
            escaped_path = _escape_prometheus_label(path)
            escaped_status = _escape_prometheus_label(status)
            lines.append(
                f'rag_http_requests_total{{method="{escaped_method}",path="{escaped_path}",status="{escaped_status}"}} {count}'
            )

        escaped_backend = _escape_prometheus_label(active_backend)
        lines.extend(
            [
                "# HELP rag_vector_backend_info Configured vector store backend for BlueAI RAG.",
                "# TYPE rag_vector_backend_info gauge",
                f'rag_vector_backend_info{{backend="{escaped_backend}"}} 1',
                "# HELP rag_ingested_chunks_total Total document chunks embedded and stored in the vector backend.",
                "# TYPE rag_ingested_chunks_total counter",
                f"rag_ingested_chunks_total {ingested_total}",
                "",
            ]
        )
        return "\n".join(lines)


METRICS = PrometheusMetricsRegistry()


def record_http_request(method: str, path: str, status_code: int) -> None:
    METRICS.record_http_request(method, path, status_code)


def record_ingested_chunks(count: int) -> None:
    METRICS.record_ingested_chunks(count)


def render_prometheus_metrics() -> str:
    return METRICS.render()
