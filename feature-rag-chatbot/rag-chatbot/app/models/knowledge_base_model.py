"""Read the bundled CSV knowledge base without constructing a model client."""

from pathlib import Path

from langchain_community.document_loaders.csv_loader import CSVLoader
from langchain_community.document_loaders.directory import DirectoryLoader
from langchain_core.documents import Document

from app.core.config import PROJECT_DIR

CSV_CONTENT_COLUMNS = [
    "title",
    "section",
    "knowledge_group",
    "content",
    "safety_rule",
    "keywords",
]

CSV_METADATA_COLUMNS = [
    "record_id",
    "document_id",
    "doc_owner",
    "effective_from",
    "expires_at",
    "last_reviewed_at",
    "review_cycle_days",
    "product_scope",
    "channel_scope",
    "access_scope",
    "lang",
    "use_cases",
    "answer_mode",
    "approval_status",
    "version",
    "source_type",
    "source_ref",
    "citation_label",
    "content_hash",
]


def _normalize_kb_metadata(documents: list[Document]) -> list[Document]:
    """Ensure access_scope and expires_at metadata keys are preserved and trimmed."""
    for doc in documents:
        meta = dict(doc.metadata or {})
        meta["access_scope"] = str(meta.get("access_scope") or "").strip()
        meta["expires_at"] = str(meta.get("expires_at") or "").strip()
        doc.metadata = meta
    return documents


class KnowledgeBaseModel:
    """Persistence reader for bundled CSV knowledge base records."""

    @staticmethod
    def load_documents(directory: Path | None = None) -> list[Document]:
        """Đọc mỗi dòng CSV thành một LangChain Document và bảo toàn metadata ACL/TTL."""
        target_dir = directory if directory is not None else PROJECT_DIR / "Papers"
        loader = DirectoryLoader(
            path=str(target_dir),
            glob="**/*.csv",
            loader_cls=CSVLoader,
            loader_kwargs={
                "encoding": "utf-8-sig",
                "source_column": "record_id",
                "content_columns": CSV_CONTENT_COLUMNS,
                "metadata_columns": CSV_METADATA_COLUMNS,
            },
            show_progress=True,
            use_multithreading=True,
        )
        return _normalize_kb_metadata(loader.load())


def load_documents(directory: Path | None = None) -> list[Document]:
    """Đọc mỗi dòng CSV thành một LangChain Document."""
    return KnowledgeBaseModel.load_documents(directory=directory)
