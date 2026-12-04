"""Compose pluggable index storage and AI services behind the runtime interface."""

from langchain_community.vectorstores import FAISS
from langchain_community.vectorstores.utils import DistanceStrategy
from langchain_core.output_parsers import StrOutputParser
from langchain_core.prompts import ChatPromptTemplate
from langchain_core.runnables import RunnablePassthrough
from langchain_google_genai import ChatGoogleGenerativeAI, GoogleGenerativeAIEmbeddings
from langchain_text_splitters import RecursiveCharacterTextSplitter

from app.core.config import _vector_backend
from app.models.faiss_model import FaissModel
from app.models.schemas import (
    ChatCompletionRequest,
    ChatCompletionResponse,
    RetrievalMatch,
)
from app.models.vector_backend import QdrantVectorRepository
from app.services.completion import CompletionService
from app.services.retrieval import RetrievalService


class RagRuntime(FaissModel):
    def __init__(self, qdrant_repository: QdrantVectorRepository | None = None) -> None:
        super().__init__()
        self._qdrant_repository: QdrantVectorRepository | None = qdrant_repository
        self.retrieval = RetrievalService(self)
        self.completion = CompletionService()

    def _get_qdrant_repository(self) -> QdrantVectorRepository:
        with self._lock:
            if self._qdrant_repository is None:
                self._qdrant_repository = QdrantVectorRepository(
                    embeddings_factory=lambda: super(RagRuntime, self)._embeddings()
                )
            return self._qdrant_repository

    def _embeddings(self):
        if (
            _vector_backend() == "qdrant"
            and self._qdrant_repository is not None
            and self._qdrant_repository._explicit_embeddings is not None
        ):
            return self._qdrant_repository._explicit_embeddings
        return super()._embeddings()

    def is_index_present(self) -> bool:
        if _vector_backend() == "qdrant":
            return self._get_qdrant_repository().is_index_present()
        return super().is_index_present()

    def _get_vectorstore(self):
        if _vector_backend() == "qdrant" and self._vectorstore is None:
            return self._get_qdrant_repository()
        return super()._get_vectorstore()

    def add_user_document(
        self,
        document_id: str,
        owner_id: str,
        source_type: str,
        filename: str,
        text: str,
        chunk_size: int,
        chunk_overlap: int,
        *,
        access_scope: str | None = None,
        expires_at: str | None = None,
        extra_metadata: dict[str, object] | None = None,
    ) -> int:
        if _vector_backend() == "qdrant":
            return self._get_qdrant_repository().add_user_document(
                document_id,
                owner_id,
                source_type,
                filename,
                text,
                chunk_size,
                chunk_overlap,
                access_scope=access_scope,
                expires_at=expires_at,
                extra_metadata=extra_metadata,
            )
        return super().add_user_document(
            document_id,
            owner_id,
            source_type,
            filename,
            text,
            chunk_size,
            chunk_overlap,
            access_scope=access_scope,
            expires_at=expires_at,
            extra_metadata=extra_metadata,
        )

    def purge_document(self, document_id: str) -> int:
        if _vector_backend() == "qdrant":
            return self._get_qdrant_repository().purge_document(document_id)
        return super().purge_document(document_id)

    def search(
        self,
        user_id: str,
        query: str,
        limit: int,
        allowed_document_ids: list[str] | None = None,
    ) -> list[RetrievalMatch]:
        return self.retrieval.search(user_id, query, limit, allowed_document_ids)

    def complete(self, request: ChatCompletionRequest) -> ChatCompletionResponse:
        return self.completion.complete(request)


def build_cli_rag_chain(documents: list, prompt: ChatPromptTemplate):
    """Construct the standalone interactive RAG chain from KB documents and prompt."""
    text_splitter = RecursiveCharacterTextSplitter(
        chunk_size=1200,
        chunk_overlap=200,
        add_start_index=True,
        strip_whitespace=True,
        separators=[
            "\ncontent: ",
            "\nsafety_rule: ",
            "\nkeywords: ",
            "\n",
            " ",
            "",
        ],
    )
    splits = text_splitter.split_documents(documents)

    embeddings = GoogleGenerativeAIEmbeddings(model="models/gemini-embedding-001")
    vectorstore = FAISS.from_documents(
        documents=splits,
        embedding=embeddings,
        distance_strategy=DistanceStrategy.COSINE,
    )
    retriever = vectorstore.as_retriever(
        search_type="similarity_score_threshold",
        search_kwargs={"k": 5, "score_threshold": 0.2},
    )

    llm = ChatGoogleGenerativeAI(
        model="gemini-3.5-flash-lite",
        thinking_level="low",
        max_tokens=2048,
        retries=2,
        request_timeout=60,
    )

    return (
        {"context": retriever, "question": RunnablePassthrough()}
        | prompt
        | llm
        | StrOutputParser()
    )


runtime = RagRuntime()
