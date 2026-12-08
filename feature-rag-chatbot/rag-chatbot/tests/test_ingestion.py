import asyncio
import io
import tempfile
from types import SimpleNamespace
import unittest
from unittest.mock import Mock, patch

import httpx

from app.repositories.faiss_repository import FaissRepository
from app.services.document_parser import ParsedSegment
from app.workers import ingestion


class FakeResponse:
    def __init__(self, body=None, content=b"", status_code=200):
        self._body = body
        self.content = content
        self.status_code = status_code

    def raise_for_status(self):
        return None

    def json(self):
        return self._body


class FakeClient:
    def __init__(self):
        self.result = None
        self.purge_calls = 0
        self.content_headers = None
        self.result_headers = None

    async def post(self, url, *_args, **_kwargs):
        if url.endswith("/documents/purge"):
            self.purge_calls += 1
            return FakeResponse({"purged": 0})
        return FakeResponse([{
            "id": "doc-1", "ownerId": "owner-1", "contentType": "text/markdown",
            "sourceType": "ENTERPRISE_DOCUMENT",
            "originalFilename": "guide.md", "requestedChunkSize": 800, "requestedChunkOverlap": 100,
            "attemptId": "attempt-1",
        }])

    async def get(self, *_args, **kwargs):
        self.content_headers = kwargs.get("headers")
        return FakeResponse(content=b"# Real uploaded guide")

    async def patch(self, *_args, **kwargs):
        self.result = kwargs["json"]
        self.result_headers = kwargs.get("headers")
        return FakeResponse()


class IngestionTest(unittest.IsolatedAsyncioTestCase):
    def test_extracts_text_from_a_valid_pdf(self):
        # Build a tiny PDF in memory so this exercises the installed pypdf
        # version without relying on an external fixture or service.
        stream = b"BT /F1 12 Tf 50 250 Td (BlueAI PDF smoke test) Tj ET"
        objects = [
            b"<< /Type /Catalog /Pages 2 0 R >>",
            b"<< /Type /Pages /Kids [3 0 R] /Count 1 >>",
            b"<< /Type /Page /Parent 2 0 R /MediaBox [0 0 300 300] "
            b"/Resources << /Font << /F1 4 0 R >> >> /Contents 5 0 R >>",
            b"<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica >>",
            b"<< /Length %d >>\nstream\n%s\nendstream" % (len(stream), stream),
        ]
        pdf = io.BytesIO(b"%PDF-1.4\n")
        pdf.seek(0, io.SEEK_END)
        offsets = [0]
        for number, value in enumerate(objects, start=1):
            offsets.append(pdf.tell())
            pdf.write(b"%d 0 obj\n%s\nendobj\n" % (number, value))
        xref_offset = pdf.tell()
        pdf.write(b"xref\n0 6\n0000000000 65535 f \n")
        for offset in offsets[1:]:
            pdf.write(b"%010d 00000 n \n" % offset)
        pdf.write(b"trailer\n<< /Size 6 /Root 1 0 R >>\nstartxref\n%d\n%%%%EOF\n" % xref_offset)

        text = ingestion.extract_text(pdf.getvalue(), "application/pdf", "guide.pdf")
        self.assertIn("BlueAI PDF smoke test", text)

    def test_extracts_utf8_text(self):
        self.assertEqual("Xin chào", ingestion.extract_text("Xin chào".encode(), "text/plain", "note.txt"))

    def test_extracts_csv_rows_with_column_labels(self):
        content = "\ufeffsku,name,refund_hours\nSB47,\"Sao Băng, 47\",24\n".encode("utf-8")

        text = ingestion.extract_text(content, "text/csv", "products.csv")

        self.assertIn("CSV row 1", text)
        self.assertIn("sku: SB47", text)
        self.assertIn("name: Sao Băng, 47", text)
        self.assertIn("refund_hours: 24", text)

    def test_rejects_csv_without_data_rows(self):
        with self.assertRaisesRegex(ValueError, "at least one data row"):
            ingestion.extract_text(b"sku,name\n", "text/csv", "products.csv")

    async def test_worker_passes_owner_and_marks_document_ready(self):
        client = FakeClient()
        indexed = []

        def indexer(*args):
            indexed.append(args)
            return 2

        count = await ingestion.run_worker_once(client, "http://java", "worker-key", indexer)
        self.assertEqual(1, count)
        self.assertEqual("owner-1", indexed[0][1])
        self.assertEqual("ENTERPRISE_DOCUMENT", indexed[0][2])
        self.assertEqual({"attemptId": "attempt-1", "status": "READY", "producedChunkCount": 2}, client.result)
        self.assertEqual("attempt-1", client.content_headers["X-Worker-Attempt-Id"])
        self.assertEqual("attempt-1", client.result_headers["X-Worker-Attempt-Id"])
        self.assertEqual(1, client.purge_calls)

    async def test_worker_reports_failure_with_the_same_attempt_token(self):
        client = FakeClient()

        def failing_indexer(*_args):
            raise ValueError("parser failed")

        await ingestion.run_worker_once(client, "http://java", "worker-key", failing_indexer)
        self.assertEqual({
            "attemptId": "attempt-1", "status": "FAILED", "failureReason": "Document format or content is invalid.",
        }, client.result)
        self.assertEqual("attempt-1", client.result_headers["X-Worker-Attempt-Id"])

    async def test_trigger_wakes_the_loop_before_the_interval_elapses(self):
        ingestion.request_run()
        # A 60s delay would block the loop; the pending trigger must return at once.
        await asyncio.wait_for(ingestion._sleep_or_trigger(60), timeout=1)
        self.assertFalse(ingestion._run_requested.is_set(), "the trigger must be consumed")

    async def test_sleep_returns_after_the_delay_when_no_trigger_arrives(self):
        ingestion._run_requested.clear()
        await asyncio.wait_for(ingestion._sleep_or_trigger(0.01), timeout=1)
        self.assertFalse(ingestion._run_requested.is_set())

    def test_worker_status_exposes_target_and_last_error_without_secrets(self):
        with patch.dict("os.environ", {
            "JAVA_API_BASE_URL": "http://127.0.0.1:8080",
            "JAVA_WORKER_API_KEY": "super-secret-key",
        }):
            status = ingestion.worker_status()
        self.assertTrue(status["configured"])
        self.assertEqual("http://127.0.0.1:8080", status["javaApiBaseUrl"])
        self.assertIn("lastError", status)
        self.assertIn("claimedTotal", status)
        self.assertNotIn("super-secret-key", str(status))

    def test_failures_are_recorded_instead_of_being_swallowed(self):
        ingestion._state["consecutiveFailures"] = 0
        ingestion._state["lastError"] = None
        ingestion._record_failure("POST http://auth-api:8080/claim -> HTTP 401")
        self.assertEqual(1, ingestion._state["consecutiveFailures"])
        self.assertIn("401", str(ingestion._state["lastError"]))

    async def test_worker_passes_throttled_heartbeat_and_tolerates_non_409_heartbeat_errors(self):
        client = FakeClient()
        hb_calls = []

        def indexer_with_heartbeat(*_args, heartbeat=None):
            self.assertIsNotNone(heartbeat)
            heartbeat()  # t=10 (<60s): throttled
            heartbeat()  # t=65 (>=60s): sends POST
            heartbeat()  # t=70 (<60s since 65): throttled
            heartbeat()  # t=130 (>=60s): sends POST (404 ignored)
            heartbeat()  # t=195 (>=60s): sends POST (RequestError ignored)
            hb_calls.append("done")
            return 3

        fake_time = SimpleNamespace(monotonic=Mock(side_effect=[0.0, 10.0, 65.0, 70.0, 130.0, 195.0]))
        with patch("app.workers.ingestion.time", fake_time), \
                patch("app.workers.ingestion.httpx.post") as post:
            post.side_effect = [
                httpx.Response(204, request=httpx.Request("POST", "http://java/heartbeat")),
                httpx.Response(404, request=httpx.Request("POST", "http://java/heartbeat")),
                httpx.ConnectError("network blip"),
            ]
            count = await ingestion.run_worker_once(client, "http://java", "worker-key", indexer_with_heartbeat)
        self.assertEqual(1, count)
        self.assertEqual(["done"], hb_calls)
        self.assertEqual(3, post.call_count)
        self.assertEqual("http://java/api/v1/internal/documents/doc-1/heartbeat", post.call_args_list[0].args[0])
        self.assertEqual("attempt-1", post.call_args_list[0].kwargs["headers"]["X-Worker-Attempt-Id"])
        self.assertEqual({"attemptId": "attempt-1", "status": "READY", "producedChunkCount": 3}, client.result)

    async def test_worker_aborts_on_409_stale_heartbeat_and_skips_result_patch(self):
        client = FakeClient()

        def indexer_with_heartbeat(*_args, heartbeat=None):
            heartbeat()
            return 1

        fake_time = SimpleNamespace(monotonic=Mock(side_effect=[0.0, 65.0]))
        with patch("app.workers.ingestion.time", fake_time), \
                patch("app.workers.ingestion.httpx.post") as post:
            post.return_value = httpx.Response(409, request=httpx.Request("POST", "http://java/heartbeat"))
            count = await ingestion.run_worker_once(client, "http://java", "worker-key", indexer_with_heartbeat)
        self.assertEqual(1, count)
        self.assertIsNone(client.result)

    def test_faiss_repository_forwards_heartbeat_only_when_provided(self):
        repo = FaissRepository()
        fake_store = Mock()
        fake_store.docstore = Mock(_dict={})
        repo._vectorstore = fake_store
        fake_embeddings = Mock()
        fake_embeddings.embed_documents.return_value = [[0.1, 0.2]]
        hb = Mock()

        with tempfile.TemporaryDirectory() as directory, \
                patch.dict("os.environ", {"RAG_INDEX_DIR": directory}), \
                patch.object(repo, "_embeddings", return_value=fake_embeddings), \
                patch.object(repo, "_save_vectorstore_atomically"):
            repo.add_user_document("doc-1", "u1", "USER_DOCUMENT", "a.txt", "hello world", 500, 0)
            self.assertNotIn("on_batch_progress", fake_embeddings.embed_documents.call_args.kwargs)
            repo.add_user_document("doc-1", "u1", "USER_DOCUMENT", "a.txt", "hello world", 500, 0, heartbeat=hb)
            self.assertIs(fake_embeddings.embed_documents.call_args.kwargs["on_batch_progress"], hb)


class _FakeVectorStore:
    def __init__(self, initial_docs=None):
        self.docstore = SimpleNamespace(_dict=dict(initial_docs or {}))
        self.deleted_batches = []
        self.added_batches = []
        self._next_id = 1

    def delete(self, ids):
        self.deleted_batches.append(list(ids))
        for vector_id in ids:
            self.docstore._dict.pop(vector_id, None)

    def add_embeddings(self, text_embeddings, metadatas=None):
        items = list(text_embeddings)
        metas = list(metadatas or [{} for _ in items])
        self.added_batches.append((items, metas))
        for (text, _vector), metadata in zip(items, metas):
            vector_id = f"vec-{self._next_id}"
            self._next_id += 1
            self.docstore._dict[vector_id] = SimpleNamespace(
                page_content=text, metadata=dict(metadata)
            )


class _ConfigurableFakeClient:
    def __init__(self, *, content_type: str, filename: str, content: bytes):
        self._content_type = content_type
        self._filename = filename
        self._content = content
        self.result = None

    async def post(self, url, *_args, **_kwargs):
        if url.endswith("/documents/purge"):
            return FakeResponse({"purged": 0})
        return FakeResponse([{
            "id": "doc-seg-1",
            "ownerId": "owner-9",
            "contentType": self._content_type,
            "sourceType": "USER_DOCUMENT",
            "originalFilename": self._filename,
            "requestedChunkSize": 1000,
            "requestedChunkOverlap": 150,
            "attemptId": "attempt-seg-1",
        }])

    async def get(self, *_args, **_kwargs):
        return FakeResponse(content=self._content)

    async def patch(self, *_args, **kwargs):
        self.result = kwargs["json"]
        return FakeResponse()


class SegmentIngestionWiringTests(unittest.IsolatedAsyncioTestCase):
    def test_faiss_add_user_document_with_segments_preserves_metadata_and_count(self):
        repo = FaissRepository()
        fake_store = _FakeVectorStore()
        repo._vectorstore = fake_store
        fake_embeddings = Mock()
        fake_embeddings.embed_documents.side_effect = (
            lambda texts, **_kw: [[0.1, 0.2] for _ in texts]
        )
        segments = [
            ParsedSegment(
                text="CSV row 1\ncountry_vi: Nhật Bản",
                metadata={"csv_row": 1},
                context_prefix="country_vi: Nhật Bản",
                preserve_whole=True,
            ),
            ParsedSegment(
                text="CSV row 2\ncountry_vi: Hàn Quốc",
                metadata={"csv_row": 2},
                context_prefix="country_vi: Hàn Quốc",
                preserve_whole=True,
            ),
        ]

        with tempfile.TemporaryDirectory() as directory, \
                patch.dict("os.environ", {"RAG_INDEX_DIR": directory}), \
                patch.object(repo, "_embeddings", return_value=fake_embeddings), \
                patch.object(repo, "_save_vectorstore_atomically"):
            chunk_count = repo.add_user_document(
                "doc-seg-1",
                "owner-1",
                "USER_DOCUMENT",
                "countries.csv",
                "\n\n".join(s.text for s in segments),
                1000,
                150,
                segments=segments,
            )

        self.assertEqual(2, chunk_count)
        self.assertEqual(1, len(fake_store.added_batches))
        added_items, added_metas = fake_store.added_batches[0]
        self.assertEqual(2, len(added_items))
        self.assertEqual(
            [
                {
                    "csv_row": 1,
                    "document_id": "doc-seg-1",
                    "owner_id": "owner-1",
                    "filename": "countries.csv",
                    "source_type": "USER_DOCUMENT",
                    "approval_status": "READY",
                },
                {
                    "csv_row": 2,
                    "document_id": "doc-seg-1",
                    "owner_id": "owner-1",
                    "filename": "countries.csv",
                    "source_type": "USER_DOCUMENT",
                    "approval_status": "READY",
                },
            ],
            added_metas,
        )

    def test_faiss_add_user_document_idempotent_retry_replaces_existing_vectors(self):
        repo = FaissRepository()
        fake_store = _FakeVectorStore(
            initial_docs={
                "old-1": SimpleNamespace(
                    page_content="stale chunk 1", metadata={"document_id": "doc-retry"}
                ),
                "old-2": SimpleNamespace(
                    page_content="stale chunk 2", metadata={"document_id": "doc-retry"}
                ),
                "other-1": SimpleNamespace(
                    page_content="untouched", metadata={"document_id": "doc-other"}
                ),
            }
        )
        repo._vectorstore = fake_store
        fake_embeddings = Mock()
        fake_embeddings.embed_documents.side_effect = (
            lambda texts, **_kw: [[0.3, 0.4] for _ in texts]
        )
        segments = [
            ParsedSegment(
                text="CSV row 1\nname: Fresh row",
                metadata={"csv_row": 1},
                context_prefix="name: Fresh row",
                preserve_whole=True,
            )
        ]

        with tempfile.TemporaryDirectory() as directory, \
                patch.dict("os.environ", {"RAG_INDEX_DIR": directory}), \
                patch.object(repo, "_embeddings", return_value=fake_embeddings), \
                patch.object(repo, "_save_vectorstore_atomically"):
            count_first = repo.add_user_document(
                "doc-retry", "owner-1", "USER_DOCUMENT", "retry.csv", "Fresh row", 1000, 150, segments=segments
            )
            count_retry = repo.add_user_document(
                "doc-retry", "owner-1", "USER_DOCUMENT", "retry.csv", "Fresh row", 1000, 150, segments=segments
            )

        self.assertEqual(1, count_first)
        self.assertEqual(1, count_retry)
        self.assertEqual([["old-1", "old-2"], ["vec-1"]], fake_store.deleted_batches)
        self.assertIn("other-1", fake_store.docstore._dict)
        retry_docs = [
            doc for doc in fake_store.docstore._dict.values()
            if doc.metadata.get("document_id") == "doc-retry"
        ]
        self.assertEqual(1, len(retry_docs))
        self.assertEqual(1, retry_docs[0].metadata["csv_row"])

    def test_faiss_add_user_document_segments_none_is_backward_compatible(self):
        repo = FaissRepository()
        fake_store = _FakeVectorStore()
        repo._vectorstore = fake_store
        fake_embeddings = Mock()
        fake_embeddings.embed_documents.side_effect = (
            lambda texts, **_kw: [[0.5, 0.6] for _ in texts]
        )
        plain_text = " ".join(f"Token{i:03d}" for i in range(1, 90))

        with tempfile.TemporaryDirectory() as directory, \
                patch.dict("os.environ", {"RAG_INDEX_DIR": directory}), \
                patch.object(repo, "_embeddings", return_value=fake_embeddings), \
                patch.object(repo, "_save_vectorstore_atomically"):
            chunk_count = repo.add_user_document(
                "doc-plain",
                "owner-2",
                "USER_DOCUMENT",
                "notes.txt",
                plain_text,
                200,
                20,
            )

        self.assertGreater(chunk_count, 1)
        stored_docs = list(fake_store.docstore._dict.values())
        self.assertEqual(chunk_count, len(stored_docs))
        for doc in stored_docs:
            self.assertEqual("doc-plain", doc.metadata["document_id"])
            self.assertEqual("owner-2", doc.metadata["owner_id"])
            self.assertEqual("notes.txt", doc.metadata["filename"])
            self.assertEqual("READY", doc.metadata["approval_status"])

    async def test_worker_forwards_segments_to_indexer_accepting_segments(self):
        csv_bytes = (
            "country_vi,note\n"
            "Nhật Bản,Mang hộ chiếu\n"
            "Hàn Quốc,Khai báo hải quan\n"
        ).encode("utf-8")
        client = _ConfigurableFakeClient(
            content_type="text/csv",
            filename="travel.csv",
            content=csv_bytes,
        )
        captured = {}

        def segment_aware_indexer(
            document_id,
            owner_id,
            source_type,
            filename,
            text,
            chunk_size,
            chunk_overlap,
            heartbeat=None,
            segments=None,
        ):
            captured["args"] = (
                document_id,
                owner_id,
                source_type,
                filename,
                text,
                chunk_size,
                chunk_overlap,
            )
            captured["heartbeat"] = heartbeat
            captured["segments"] = segments
            return len(segments or [])

        count = await ingestion.run_worker_once(
            client, "http://java", "worker-key", segment_aware_indexer
        )

        self.assertEqual(1, count)
        self.assertIsNotNone(captured["heartbeat"])
        segments = captured["segments"]
        self.assertIsInstance(segments, list)
        self.assertEqual(2, len(segments))
        self.assertTrue(all(isinstance(s, ParsedSegment) for s in segments))
        self.assertEqual([{"csv_row": 1}, {"csv_row": 2}], [s.metadata for s in segments])
        self.assertEqual(
            {
                "attemptId": "attempt-seg-1",
                "status": "READY",
                "producedChunkCount": 2,
            },
            client.result,
        )

    async def test_worker_supports_legacy_seven_arg_positional_indexer_without_segments(self):
        csv_bytes = "sku,name\nSB1,Item One\n".encode("utf-8")
        client = _ConfigurableFakeClient(
            content_type="text/csv",
            filename="legacy.csv",
            content=csv_bytes,
        )
        captured = []

        def legacy_indexer(
            document_id,
            owner_id,
            source_type,
            filename,
            text,
            chunk_size,
            chunk_overlap,
        ):
            captured.append(
                (document_id, owner_id, source_type, filename, text, chunk_size, chunk_overlap)
            )
            return 1

        count = await ingestion.run_worker_once(
            client, "http://java", "worker-key", legacy_indexer
        )

        self.assertEqual(1, count)
        self.assertEqual(1, len(captured))
        self.assertEqual("doc-seg-1", captured[0][0])
        self.assertEqual("legacy.csv", captured[0][3])
        self.assertIn("sku: SB1", captured[0][4])
        self.assertEqual(
            {
                "attemptId": "attempt-seg-1",
                "status": "READY",
                "producedChunkCount": 1,
            },
            client.result,
        )
