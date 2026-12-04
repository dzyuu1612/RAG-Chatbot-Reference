"""Compatibility entry point for python chatbot.py."""

from app.controllers.cli_controller import build_rag_chain, main
from app.models.knowledge_base_model import load_documents
from app.views.prompt_views import template

__all__ = [
    "build_rag_chain",
    "load_documents",
    "main",
    "template",
]

if __name__ == "__main__":
    main()
