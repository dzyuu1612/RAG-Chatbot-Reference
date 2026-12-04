"""Interactive CLI controller delegating chain execution to services and CLI views."""

from langchain_core.prompts import ChatPromptTemplate

from app.models.knowledge_base_model import load_documents
from app.services.runtime import build_cli_rag_chain
from app.views.cli_view import (
    configure_terminal_utf8,
    prompt_question,
    render_answer,
    render_document_count,
)
from app.views.prompt_views import build_rag_prompt, template

__all__ = [
    "ChatPromptTemplate",
    "template",
    "build_rag_chain",
    "main",
]


def build_rag_chain():
    """Tạo retriever, prompt và Gemini LLM cho chatbot."""
    documents = load_documents()
    render_document_count(len(documents))
    prompt = build_rag_prompt()
    return build_cli_rag_chain(documents, prompt)


def main() -> None:
    rag_chain = build_rag_chain()
    question = prompt_question()
    answer = rag_chain.invoke(question)
    render_answer(answer)


if __name__ == "__main__":
    configure_terminal_utf8()
    main()
