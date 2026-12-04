"""Compose index storage and AI services behind the runtime interface."""

from langchain_community.vectorstores import FAISS
from langchain_community.vectorstores.utils import DistanceStrategy
from langchain_core.output_parsers import StrOutputParser
from langchain_core.prompts import ChatPromptTemplate
from langchain_core.runnables import RunnablePassthrough
from langchain_google_genai import ChatGoogleGenerativeAI, GoogleGenerativeAIEmbeddings
from langchain_text_splitters import RecursiveCharacterTextSplitter

from app.models.faiss_model import FaissModel
from app.models.schemas import (
    ChatCompletionRequest,
    ChatCompletionResponse,
    RetrievalMatch,
)
from app.services.completion import CompletionService
from app.services.retrieval import RetrievalService


class RagRuntime(FaissModel):
    def __init__(self) -> None:
        super().__init__()
        self.retrieval = RetrievalService(self)
        self.completion = CompletionService()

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
