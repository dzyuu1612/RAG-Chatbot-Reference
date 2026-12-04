"""ASGI composition root: create the app, register routes and own worker lifetime."""

from contextlib import asynccontextmanager

from fastapi import FastAPI, Request
from fastapi.responses import JSONResponse

from app.controllers import completion, documents, health, retrieval
from app.controllers.ingestion_controller import start_worker
from app.core.config import _is_production_env
from app.core.observability import (
    record_http_request,
    reset_correlation_context,
    resolve_request_id,
    sanitize_traceparent,
    set_correlation_context,
)
from app.models.faiss_model import enforce_single_worker_mode
from app.services.runtime import runtime

_OPENAPI_PATHS = frozenset(
    {"/docs", "/docs/oauth2-redirect", "/redoc", "/openapi.json"}
)


@asynccontextmanager
async def lifespan(_app: FastAPI):
    enforce_single_worker_mode()
    worker_task = start_worker(runtime.add_user_document)
    try:
        yield
    finally:
        if worker_task is not None:
            worker_task.cancel()


def create_app() -> FastAPI:
    enforce_single_worker_mode()
    is_prod = _is_production_env()
    application = FastAPI(
        title="BlueAI RAG Service",
        version="1.0.0",
        lifespan=lifespan,
        docs_url=None if is_prod else "/docs",
        redoc_url=None if is_prod else "/redoc",
        openapi_url=None if is_prod else "/openapi.json",
    )

    @application.middleware("http")
    async def block_docs_in_production(request: Request, call_next):
        if _is_production_env() and request.url.path in _OPENAPI_PATHS:
            return JSONResponse(status_code=404, content={"detail": "Not Found"})
        return await call_next(request)

    @application.middleware("http")
    async def correlation_and_metrics_middleware(request: Request, call_next):
        request_id = resolve_request_id(request.headers.get("x-request-id"))
        traceparent = sanitize_traceparent(request.headers.get("traceparent"))
        request.state.request_id = request_id
        request.state.traceparent = traceparent
        tokens = set_correlation_context(request_id, traceparent)
        status_code = 500
        try:
            response = await call_next(request)
            status_code = response.status_code
        finally:
            route = request.scope.get("route")
            route_path = getattr(route, "path", None)
            metric_path = (
                route_path
                if route_path
                else (
                    request.url.path
                    if request.url.path in _OPENAPI_PATHS
                    else "__unmatched__"
                )
            )
            record_http_request(request.method, metric_path, status_code)
            reset_correlation_context(tokens)
        response.headers["X-Request-Id"] = request_id
        if traceparent:
            response.headers["traceparent"] = traceparent
        return response

    for controller in (health, documents, retrieval, completion):
        application.include_router(controller.router)
    return application


app = create_app()
