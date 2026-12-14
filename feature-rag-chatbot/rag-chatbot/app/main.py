"""ASGI composition root: create the app, register routes and own worker lifetime."""

from contextlib import asynccontextmanager

from fastapi import FastAPI, Request
from fastapi.responses import JSONResponse

from app.controllers import completion, documents, health, retrieval
from app.controllers.completion import get_concurrency_semaphore, read_max_concurrent_requests
from app.core.config import _is_production_env
from app.repositories.faiss_repository import enforce_single_worker_mode
from app.services.runtime import runtime
from app.workers.ingestion import start_worker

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

    for controller in (health, documents, retrieval, completion):
        application.include_router(controller.router)
    application.state.max_concurrent_requests = read_max_concurrent_requests()
    get_concurrency_semaphore()
    return application


app = create_app()
