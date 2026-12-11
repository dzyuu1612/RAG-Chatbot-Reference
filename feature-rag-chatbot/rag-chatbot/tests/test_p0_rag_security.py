"""Security and concurrency regression suite for P0-03 (CRIT-05, CRIT-06, RAG-03, RAG-05, RAG-06)."""

from datetime import datetime, timezone
import io
import os
from pathlib import Path
import subprocess
import sys
import tempfile
import threading
from types import SimpleNamespace
import unittest
from unittest.mock import Mock, patch
import zipfile

from docx import Document as DocxDocument
from fastapi.testclient import TestClient
from langchain_core.documents import Document
from pydantic import ValidationError

from app import main as api
from app.controllers import documents as document_controller
from app.core import config
from app.models import schemas
from app.repositories import faiss_repository
from app.services import document_parser, retrieval as retrieval_service, runtime as runtime_module


def _build_minimal_docx(
    *,
    paragraphs: list[str] | None = None,
    table_rows: list[list[str]] | None = None,
) -> bytes:
    doc = DocxDocument()
    for text in paragraphs or []:
        doc.add_paragraph(text)
    if table_rows:
        cols = max(len(row) for row in table_rows)
        table = doc.add_table(rows=len(table_rows), cols=cols)
        for r_idx, row in enumerate(table_rows):
            for c_idx, cell_value in enumerate(row):
                table.cell(r_idx, c_idx).text = cell_value
    buf = io.BytesIO()
    doc.save(buf)
    return buf.getvalue()


class P0RagSecurityTest(unittest.TestCase):
    # --- CRIT-06: Stride-1 chunking, PDF/DOCX bombs, table extraction ---

    def test_faiss_rejects_stride_one_overlap_and_excessive_chunks_before_embedding(self):
        runtime = runtime_module.RagRuntime()
        embeddings = Mock()
        with patch.object(runtime, "_embeddings", return_value=embeddings):
            with self.assertRaisesRegex(ValueError, "chunk_overlap"):
                runtime.add_user_document(
                    "doc-1", "user-1", "USER_DOCUMENT", "a.txt", "hello world", 200, 199
                )
            with self.assertRaisesRegex(ValueError, "chunk_overlap"):
                runtime.add_user_document(
                    "doc-1", "user-1", "USER_DOCUMENT", "a.txt", "hello world", 200, 51
                )
            with self.assertRaisesRegex(ValueError, "chunk_size"):
                runtime.add_user_document(
                    "doc-1", "user-1", "USER_DOCUMENT", "a.txt", "hello world", 100, 10
                )
            # 200-char chunks with 50 overlap (stride 150) over 250,000 non-whitespace chars > 1,500 chunks
            dense_text = ("word " * 60_000)[:250_000]
            with self.assertRaisesRegex(ValueError, "1500-chunk"):
                runtime.add_user_document(
                    "doc-many", "user-1", "USER_DOCUMENT", "many.txt", dense_text, 200, 50
                )
            embeddings.embed_documents.assert_not_called()

    def test_pdf_parser_enforces_page_limit_encryption_and_streaming_char_cap(self):
        fake_encrypted = SimpleNamespace(is_encrypted=True, pages=[])
        with patch.object(document_parser, "PdfReader", return_value=fake_encrypted):
            with self.assertRaisesRegex(ValueError, "Encrypted"):
                document_parser.extract_text(b"%PDF-1.4", "application/pdf", "enc.pdf")

        too_many_pages = SimpleNamespace(
            is_encrypted=False, pages=[Mock() for _ in range(document_parser.MAX_PDF_PAGES + 1)]
        )
        with patch.object(document_parser, "PdfReader", return_value=too_many_pages):
            with self.assertRaisesRegex(ValueError, "500-page"):
                document_parser.extract_text(b"%PDF-1.4", "application/pdf", "pages.pdf")

        # Verify page-by-page abort BEFORE later pages are extracted or joined
        page_1 = Mock(extract_text=Mock(return_value="a" * 900_000))
        page_2 = Mock(extract_text=Mock(return_value="b" * 700_000))
        page_3 = Mock(extract_text=Mock(side_effect=AssertionError("must abort before page 3")))
        bomb_reader = SimpleNamespace(is_encrypted=False, pages=[page_1, page_2, page_3])
        with patch.object(document_parser, "PdfReader", return_value=bomb_reader):
            with self.assertRaisesRegex(ValueError, "1500000-character"):
                document_parser.extract_text(b"%PDF-1.4", "application/pdf", "bomb.pdf")
        page_3.extract_text.assert_not_called()

    def test_docx_extracts_paragraphs_and_tables_and_blocks_dtd_and_zip_bombs(self):
        valid_docx = _build_minimal_docx(
            paragraphs=["Chính sách hoàn tiền"],
            table_rows=[["SKU", "Giá"], ["SB47", "199000"]],
        )
        extracted = document_parser.extract_text(
            valid_docx, document_parser.DOCX_CONTENT_TYPE, "catalog.docx"
        )
        self.assertIn("Chính sách hoàn tiền", extracted)
        self.assertIn("SKU: SB47", extracted)
        self.assertIn("Giá: 199000", extracted)

        # Reject XML DTD / XXE inside word/document.xml
        xxe_buf = io.BytesIO()
        with zipfile.ZipFile(xxe_buf, "w", compression=zipfile.ZIP_DEFLATED) as zf:
            zf.writestr("[Content_Types].xml", "<Types/>")
            zf.writestr("_rels/.rels", "<Relationships/>")
            zf.writestr(
                "word/document.xml",
                '<?xml version="1.0"?><!DOCTYPE foo [<!ENTITY xxe "boom">]><w:document/>',
            )
        with self.assertRaisesRegex(ValueError, "DTD|entity"):
            document_parser.extract_text(xxe_buf.getvalue(), "", "xxe.docx")

        # Reject > 2048 zip entries
        many_entries_buf = io.BytesIO()
        with zipfile.ZipFile(many_entries_buf, "w") as zf:
            zf.writestr("[Content_Types].xml", "<Types/>")
            zf.writestr("_rels/.rels", "<Relationships/>")
            zf.writestr("word/document.xml", "<w:document/>")
            for idx in range(document_parser.MAX_DOCX_ENTRIES):
                zf.writestr(f"word/media/f{idx}.txt", "x")
        with self.assertRaisesRegex(ValueError, "entry"):
            document_parser.extract_text(many_entries_buf.getvalue(), "", "many.docx")

        # Reject highly expanded entry (> 16 MB single entry / > 64 MB total)
        oversized_buf = io.BytesIO()
        with zipfile.ZipFile(oversized_buf, "w", compression=zipfile.ZIP_DEFLATED) as zf:
            zf.writestr("[Content_Types].xml", "<Types/>")
            zf.writestr("_rels/.rels", "<Relationships/>")
            zf.writestr("word/document.xml", "<w:document/>")
            zf.writestr("word/media/huge.bin", b"\x00" * (16 * 1024 * 1024 + 1))
        with self.assertRaisesRegex(ValueError, "limits"):
            document_parser.extract_text(oversized_buf.getvalue(), "", "bomb.docx")

    # --- RAG-03 & RAG-05: Single embed_query outside _lock + deny-by-default metadata ---

    def test_retrieval_embeds_query_once_outside_lock_even_across_progressive_expansion(self):
        class TrackingRLock:
            def __init__(self):
                self._inner = threading.RLock()
                self.depth = 0

            def __enter__(self):
                self._inner.__enter__()
                self.depth += 1
                return self

            def __exit__(self, exc_type, exc, tb):
                self.depth -= 1
                return self._inner.__exit__(exc_type, exc, tb)

        class VectorExpandingStore:
            def __init__(self, results):
                self.results = results
                self.index = SimpleNamespace(ntotal=len(results))
                self.vector_calls: list[tuple[list[float], int]] = []

            def similarity_search_with_score_by_vector(self, embedding, k):
                self.vector_calls.append((embedding, k))
                return self.results[:k]

            def similarity_search_with_score(self, *_args, **_kwargs):
                raise AssertionError("must use similarity_search_with_score_by_vector")

        other_docs = [
            (
                Document(
                    page_content=f"other {i}",
                    metadata={
                        "document_id": f"other-{i}",
                        "owner_id": "user-2",
                        "source_type": "USER_DOCUMENT",
                    },
                ),
                0.05,
            )
            for i in range(220)
        ]
        own_docs = [
            (
                Document(
                    page_content="owned chunk 1",
                    metadata={
                        "document_id": "mine-1",
                        "owner_id": "user-1",
                        "source_type": "USER_DOCUMENT",
                    },
                ),
                0.20,
            ),
            (
                Document(
                    page_content="owned chunk 2",
                    metadata={
                        "document_id": "mine-2",
                        "owner_id": "user-1",
                        "source_type": "USER_DOCUMENT",
                    },
                ),
                0.25,
            ),
        ]

        runtime = runtime_module.RagRuntime()
        tracking_lock = TrackingRLock()
        runtime._lock = tracking_lock
        store = VectorExpandingStore(other_docs + own_docs)
        runtime._vectorstore = store

        lock_depths_during_embed: list[int] = []

        def fake_embed_query(text: str):
            lock_depths_during_embed.append(tracking_lock.depth)
            self.assertEqual("refund policy", text)
            return [0.25, 0.75]

        fake_embeddings = SimpleNamespace(embed_query=Mock(side_effect=fake_embed_query))
        with patch.object(runtime, "_embeddings", return_value=fake_embeddings):
            matches = runtime.search("user-1", "  refund   policy \n", 2)

        self.assertEqual(["mine-1", "mine-2"], [m.documentId for m in matches])
        self.assertEqual(1, fake_embeddings.embed_query.call_count)
        self.assertEqual([0], lock_depths_during_embed, "embed_query must run outside _lock")
        self.assertGreater(len(store.vector_calls), 1, "progressive expansion must reuse vector")
        self.assertTrue(all(vec == [0.25, 0.75] for vec, _ in store.vector_calls))

    def test_collect_visible_matches_enforces_deny_by_default_expiry_and_access_scope(self):
        now = datetime(2026, 12, 4, 12, 0, tzinfo=timezone.utc)
        candidates = [
            (
                Document(
                    page_content="unknown source",
                    metadata={"document_id": "d-unknown", "source_type": "UNKNOWN"},
                ),
                0.1,
            ),
            (
                Document(
                    page_content="missing source",
                    metadata={"document_id": "d-missing"},
                ),
                0.1,
            ),
            (
                Document(
                    page_content="expired kb",
                    metadata={
                        "document_id": "d-expired",
                        "source_type": "APPROVED_KB",
                        "expires_at": "2026-11-29",
                        "access_scope": "PUBLIC_SAFE",
                    },
                ),
                0.1,
            ),
            (
                Document(
                    page_content="malformed expiry kb",
                    metadata={
                        "document_id": "d-bad-exp",
                        "source_type": "APPROVED_KB",
                        "expires_at": "not-a-date",
                        "access_scope": "PUBLIC_SAFE",
                    },
                ),
                0.1,
            ),
            (
                Document(
                    page_content="restricted demo",
                    metadata={
                        "document_id": "d-restricted",
                        "source_type": "SYNTHETIC_DEMO",
                        "expires_at": "2099-01-01",
                        "access_scope": "INTERNAL_RESTRICTED",
                    },
                ),
                0.1,
            ),
            (
                Document(
                    page_content="valid approved kb",
                    metadata={
                        "document_id": "d-valid-kb",
                        "source_type": "APPROVED_KB",
                        "expires_at": "2099-01-01",
                        "access_scope": "PUBLIC_SAFE",
                    },
                ),
                0.1,
            ),
        ]
        default_matches = retrieval_service._collect_visible_matches(
            candidates, "user-1", None, 0.0, now_utc=now
        )
        self.assertEqual(["d-valid-kb"], [m.documentId for m in default_matches])

        restricted_matches = retrieval_service._collect_visible_matches(
            candidates, "admin-1", None, 0.0, allow_restricted=True, now_utc=now
        )
        self.assertEqual(
            ["d-restricted", "d-valid-kb"], [m.documentId for m in restricted_matches]
        )

    # --- CRIT-05 & RAG-06: Single-worker gate, file lock, dotenv, async ingest, prod gates, schemas ---

    def test_single_worker_guard_blocks_multi_worker_env_vars(self):
        for var in ("WEB_CONCURRENCY", "UVICORN_WORKERS"):
            with self.subTest(var=var), patch.dict("os.environ", {var: "2"}):
                with self.assertRaisesRegex(RuntimeError, "WEB_CONCURRENCY=1"):
                    faiss_repository.FaissRepository()
                with self.assertRaisesRegex(RuntimeError, "WEB_CONCURRENCY=1"):
                    with TestClient(api.app):
                        pass

        with patch.dict("os.environ", {"WEB_CONCURRENCY": "1", "UVICORN_WORKERS": "1"}):
            faiss_repository.enforce_single_worker_mode()

    def test_cross_process_index_file_lock_blocks_concurrent_process_until_released(self):
        child_script = (
            "import sys\n"
            "from pathlib import Path\n"
            "from app.repositories.faiss_repository import acquire_index_file_lock\n"
            "index_dir = Path(sys.argv[1])\n"
            "with acquire_index_file_lock(index_dir, timeout_seconds=5.0):\n"
            "    print('LOCKED', flush=True)\n"
            "    sys.stdin.readline()\n"
        )
        project_root = str(Path(__file__).resolve().parents[1])
        with tempfile.TemporaryDirectory() as directory:
            index_dir = Path(directory)
            proc = subprocess.Popen(
                [sys.executable, "-c", child_script, str(index_dir)],
                cwd=project_root,
                stdin=subprocess.PIPE,
                stdout=subprocess.PIPE,
                stderr=subprocess.PIPE,
                text=True,
            )
            try:
                line = proc.stdout.readline().strip()
                self.assertEqual("LOCKED", line)
                with self.assertRaises(TimeoutError):
                    with faiss_repository.acquire_index_file_lock(
                        index_dir, timeout_seconds=0.1
                    ):
                        pass
                proc.stdin.write("\n")
                proc.stdin.flush()
                proc.wait(timeout=5)
                with faiss_repository.acquire_index_file_lock(
                    index_dir, timeout_seconds=1.0
                ) as lock_path:
                    self.assertEqual(".index.lock", lock_path.name)
            finally:
                if proc.poll() is None:
                    proc.kill()
                    proc.wait(timeout=5)
                for pipe in (proc.stdin, proc.stdout, proc.stderr):
                    if pipe is not None:
                        pipe.close()

    def test_atomic_index_meta_write_leaves_no_temp_files(self):
        with tempfile.TemporaryDirectory() as directory:
            index_dir = Path(directory)
            with patch.dict("os.environ", {"GEMINI_EMBEDDING_MODEL": "gemini-embedding-001"}):
                faiss_repository.FaissRepository._write_index_model(index_dir)
            files = {p.name for p in index_dir.iterdir()}
            self.assertEqual({config.INDEX_METADATA_FILENAME}, files)
            self.assertEqual(
                "gemini-embedding-001", faiss_repository.FaissRepository._read_index_model(index_dir)
            )

    def test_get_vectorstore_always_acquires_rlock_without_unlocked_fast_path(self):
        repo = faiss_repository.FaissRepository()
        sentinel = SimpleNamespace()
        repo._vectorstore = sentinel
        entries = 0
        inner = threading.RLock()

        class CountingLock:
            def __enter__(self_lock):
                nonlocal entries
                entries += 1
                return inner.__enter__()

            def __exit__(self_lock, exc_type, exc, tb):
                return inner.__exit__(exc_type, exc, tb)

        repo._lock = CountingLock()
        self.assertIs(sentinel, repo._get_vectorstore())
        self.assertEqual(1, entries)

    def test_dotenv_uses_override_false_and_skips_in_production(self):
        with tempfile.TemporaryDirectory() as directory:
            dotenv_file = Path(directory) / ".env"
            dotenv_file.write_text(
                "TEST_DOTENV_KEEP=from_dotenv\nTEST_DOTENV_NEW=loaded_from_dotenv\n",
                encoding="utf-8",
            )
            with patch.dict(
                "os.environ", {"APP_ENV": "dev", "TEST_DOTENV_KEEP": "from_process"}, clear=False
            ):
                os.environ.pop("PYTHON_DOTENV_DISABLED", None)
                os.environ.pop("TEST_DOTENV_NEW", None)
                try:
                    self.assertTrue(config._load_dotenv_if_allowed(dotenv_file))
                    self.assertEqual("from_process", os.environ["TEST_DOTENV_KEEP"])
                    self.assertEqual("loaded_from_dotenv", os.environ["TEST_DOTENV_NEW"])
                finally:
                    os.environ.pop("TEST_DOTENV_NEW", None)

            for prod_value in ("prod", "production", "PRODUCTION"):
                with self.subTest(app_env=prod_value), patch.dict(
                    "os.environ", {"APP_ENV": prod_value}, clear=False
                ):
                    os.environ.pop("TEST_DOTENV_NEW", None)
                    self.assertFalse(config._load_dotenv_if_allowed(dotenv_file))
                    self.assertNotIn("TEST_DOTENV_NEW", os.environ)

    def test_async_trigger_ingest_executes_on_event_loop_thread(self):
        loop_threads: list[int] = []
        trigger_threads: list[int] = []

        def fake_start_worker(_indexer):
            loop_threads.append(threading.get_ident())
            return None

        def record_request_run():
            trigger_threads.append(threading.get_ident())

        with patch.dict(
            "os.environ",
            {"JAVA_API_BASE_URL": "http://auth-api:8080", "JAVA_WORKER_API_KEY": "worker-secret"},
        ), patch.object(api, "start_worker", side_effect=fake_start_worker), patch.object(
            document_controller, "request_run", side_effect=record_request_run
        ), TestClient(api.app) as client:
            resp = client.post(
                "/v1/internal/ingest/run", headers={"X-Worker-Api-Key": "worker-secret"}
            )
        self.assertEqual(202, resp.status_code)
        self.assertEqual(loop_threads[0], trigger_threads[0])

    def test_production_disables_openapi_docs_and_redacts_internal_health_fields(self):
        with patch.dict(
            "os.environ",
            {
                "APP_ENV": "production",
                "JAVA_API_BASE_URL": "http://internal-java:8080",
                "JAVA_WORKER_API_KEY": "worker-secret",
            },
        ), patch.object(api, "start_worker", return_value=None):
            prod_app = api.create_app()
            with TestClient(prod_app) as client:
                for path in ("/docs", "/redoc", "/openapi.json"):
                    self.assertEqual(404, client.get(path).status_code, path)
                health = client.get("/health").json()
                self.assertEqual("ok", health["status"])
                self.assertNotIn("javaApiBaseUrl", str(health))
                self.assertNotIn("retrievalTuning", health)
                self.assertNotIn("chatModel", health)

    def test_schema_bounds_reject_oversized_messages_and_queries(self):
        with self.assertRaises(ValidationError):
            schemas.ChatMessage(role="user", content="x" * 32_001)
        schemas.ChatMessage(role="user", content="x" * 32_000)

        msg = schemas.ChatMessage(role="user", content="hi")
        with self.assertRaises(ValidationError):
            schemas.ChatCompletionRequest(messages=[msg] * 51)
        schemas.ChatCompletionRequest(messages=[msg] * 50)

        with self.assertRaises(ValidationError):
            schemas.RetrievalRequest(userId="u1", query="q" * 8_001)
        schemas.RetrievalRequest(userId="u1", query="q" * 8_000)


if __name__ == "__main__":
    unittest.main()
