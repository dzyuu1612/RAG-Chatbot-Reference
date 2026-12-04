"""Unit tests for QdrantVectorRepository, pickle-free FAISS, ACL/TTL filtering, and observability."""

import asyncio
from datetime import datetime, timedelta, timezone
import inspect
import json
from pathlib import Path
import pickle
import tempfile
from types import SimpleNamespace
import unittest
from unittest.mock import Mock, patch
import uuid

from fastapi.testclient import TestClient
import httpx
from langchain_core.documents import Document
from langchain_core.embeddings import Embeddings

from app import main as api
from app.controllers import health as health_controller
from app.core import config, observability
from app.models import faiss_model, knowledge_base_model, vector_backend
from app.models.vector_backend import QdrantVectorRepository, deterministic_point_id
from app.services import document_parser, ingestion_service, retrieval as retrieval_service
from app.services import runtime as runtime_module
from scripts.check_secrets import find_secrets


class FakeEmbeddings(Embeddings):
    """Deterministic local 3D embeddings for fast offline FAISS/Qdrant tests."""

    def embed_documents(self, texts: list[str]) -> list[list[float]]:
        vectors: list[list[float]] = []
        for idx, text in enumerate(texts):
            lowered = text.lower()
            if "expired" in lowered:
                vectors.append([0.95, 0.05, 0.0])
            elif "restricted" in lowered:
                vectors.append([0.90, 0.10, 0.0])
            elif "valid" in lowered or "active" in lowered or "refund" in lowered:
                vectors.append([0.98, 0.02, 0.0])
            else:
                vectors.append([0.50, 0.50, float(idx % 3) * 0.01])
        return vectors

    def embed_query(self, _text: str) -> list[float]:
        return [1.0, 0.0, 0.0]


class MockQdrantServer:
    """In-memory Qdrant REST API simulator plugged into httpx.MockTransport."""

    def __init__(self, *, create_status: int = 200) -> None:
        self.collections: dict[str, dict[str, object]] = {}
        self.points: dict[str, dict[str, dict[str, object]]] = {}
        self.requests: list[httpx.Request] = []
        self.create_status = create_status

    def handler(self, request: httpx.Request) -> httpx.Response:
        self.requests.append(request)
        parts = [p for p in request.url.path.split("/") if p]
        if len(parts) >= 2 and parts[0] == "collections":
            collection = parts[1]
            # GET / PUT / DELETE /collections/{name}
            if len(parts) == 2:
                if request.method == "GET":
                    if collection not in self.collections:
                        return httpx.Response(404, json={"status": {"error": "Not found"}})
                    return httpx.Response(
                        200, json={"result": self.collections[collection], "status": "ok"}
                    )
                if request.method == "PUT":
                    body = json.loads(request.content.decode("utf-8"))
                    self.collections[collection] = body
                    self.points.setdefault(collection, {})
                    return httpx.Response(
                        self.create_status, json={"result": True, "status": "ok"}
                    )
                if request.method == "DELETE":
                    existed = collection in self.collections
                    self.collections.pop(collection, None)
                    self.points.pop(collection, None)
                    return httpx.Response(
                        200 if existed else 404,
                        json={"result": existed, "status": "ok"},
                    )

            # PUT /collections/{name}/points?wait=true
            if len(parts) == 3 and parts[2] == "points" and request.method == "PUT":
                body = json.loads(request.content.decode("utf-8"))
                bucket = self.points.setdefault(collection, {})
                for point in body.get("points", []):
                    bucket[str(point["id"])] = point
                return httpx.Response(
                    200,
                    json={"result": {"status": "completed"}, "status": "ok"},
                )

            # POST /collections/{name}/points/search
            if (
                len(parts) == 4
                and parts[2] == "points"
                and parts[3] == "search"
                and request.method == "POST"
            ):
                if collection not in self.collections:
                    return httpx.Response(404, json={"status": {"error": "Not found"}})
                body = json.loads(request.content.decode("utf-8"))
                query_vec = body["vector"]
                limit = int(body.get("limit", 6))
                must = (body.get("filter") or {}).get("must") or []

                scored_hits: list[dict[str, object]] = []
                for point in self.points.get(collection, {}).values():
                    payload = point.get("payload") or {}
                    if not self._matches_must(payload, must):
                        continue
                    vec = point["vector"]
                    cosine = sum(float(a) * float(b) for a, b in zip(query_vec, vec))
                    scored_hits.append(
                        {
                            "id": point["id"],
                            "score": cosine,
                            "payload": payload if body.get("with_payload") else None,
                        }
                    )
                scored_hits.sort(key=lambda item: float(item["score"]), reverse=True)
                return httpx.Response(
                    200, json={"result": scored_hits[:limit], "status": "ok"}
                )

            # POST /collections/{name}/points/delete?wait=true
            if (
                len(parts) == 4
                and parts[2] == "points"
                and parts[3] == "delete"
                and request.method == "POST"
            ):
                if collection not in self.collections:
                    return httpx.Response(404, json={"status": {"error": "Not found"}})
                body = json.loads(request.content.decode("utf-8"))
                must = (body.get("filter") or {}).get("must") or []
                bucket = self.points.get(collection, {})
                to_remove = [
                    pid
                    for pid, point in bucket.items()
                    if self._matches_must(point.get("payload") or {}, must)
                ]
                for pid in to_remove:
                    bucket.pop(pid, None)
                return httpx.Response(
                    200,
                    json={
                        "result": {"status": "completed", "deleted": len(to_remove)},
                        "status": "ok",
                    },
                )

        return httpx.Response(404, json={"detail": "Unhandled mock route"})

    @staticmethod
    def _matches_must(
        payload: dict[str, object], must: list[dict[str, object]]
    ) -> bool:
        for cond in must:
            key = cond.get("key")
            match = cond.get("match") or {}
            actual = str(payload.get(key) or "")
            if "value" in match and actual != str(match["value"]):
                return False
            if "any" in match and actual not in {str(v) for v in match["any"]}:
                return False
        return True


class QdrantAndObservabilityTest(unittest.TestCase):
    def setUp(self) -> None:
        observability.METRICS.reset()

    def test_config_env_contract_defaults_and_validation(self) -> None:
        with patch.dict("os.environ", {}, clear=True):
            self.assertEqual("faiss", config._vector_backend())
            self.assertEqual("", config._qdrant_url())
            self.assertEqual("", config._qdrant_api_key())
            self.assertEqual("blueai_rag_chunks", config._qdrant_collection())
            self.assertEqual(10.0, config._qdrant_timeout_seconds())

        with patch.dict(
            "os.environ",
            {
                "VECTOR_BACKEND": "QDRANT",
                "QDRANT_URL": "http://qdrant:6333/",
                "QDRANT_API_KEY": "qdrant-test-token",
                "QDRANT_COLLECTION": "custom_chunks",
                "QDRANT_TIMEOUT_SECONDS": "15.5",
            },
            clear=True,
        ):
            self.assertEqual("qdrant", config._vector_backend())
            self.assertEqual("http://qdrant:6333", config._qdrant_url())
            self.assertEqual("qdrant-test-token", config._qdrant_api_key())
            self.assertEqual("custom_chunks", config._qdrant_collection())
            self.assertEqual(15.5, config._qdrant_timeout_seconds())

        with patch.dict("os.environ", {"VECTOR_BACKEND": "invalid-store"}, clear=True):
            with self.assertRaisesRegex(ValueError, "Unsupported VECTOR_BACKEND"):
                config._vector_backend()

    def test_deterministic_point_id_is_uuidv5_and_collision_distinct(self) -> None:
        first = deterministic_point_id("doc-alpha", 0)
        second = deterministic_point_id("doc-alpha", 0)
        next_chunk = deterministic_point_id("doc-alpha", 1)
        other_doc = deterministic_point_id("doc-beta", 0)

        parsed = uuid.UUID(first)
        self.assertEqual(5, parsed.version)
        self.assertEqual(first, second)
        self.assertNotEqual(first, next_chunk)
        self.assertNotEqual(first, other_doc)

    def test_qdrant_repository_collection_upsert_search_filters_delete_and_reset(
        self,
    ) -> None:
        server = MockQdrantServer()
        transport = httpx.MockTransport(server.handler)
        repo = QdrantVectorRepository(
            url="http://qdrant.internal:6333",
            api_key="test-qdrant-api-key",
            collection_name="blueai_rag_chunks",
            timeout_seconds=8.0,
            transport=transport,
            embeddings=FakeEmbeddings(),
        )
        self.addCleanup(repo.close)

        chunks = [
            Document(
                page_content="Active refund SLA is 24 hours.",
                metadata={
                    "document_id": "doc-kb-1",
                    "owner_id": "user-1",
                    "source": "sla.md",
                    "filename": "sla.md",
                    "source_type": "ENTERPRISE_DOCUMENT",
                    "chunk_index": 0,
                    "access_scope": "PUBLIC_SAFE",
                    "expires_at": "2099-12-31T23:59:59Z",
                    "approval_status": "READY",
                },
            ),
            Document(
                page_content="Other user private note.",
                metadata={
                    "document_id": "doc-private-2",
                    "owner_id": "user-2",
                    "source": "note.txt",
                    "filename": "note.txt",
                    "source_type": "USER_DOCUMENT",
                    "chunk_index": 0,
                    "access_scope": "",
                    "expires_at": "",
                    "approval_status": "READY",
                },
            ),
        ]
        point_ids = repo.upsert_chunks(
            chunks, [[0.9, 0.1, 0.0], [0.8, 0.2, 0.0]]
        )
        self.assertEqual(
            [
                deterministic_point_id("doc-kb-1", 0),
                deterministic_point_id("doc-private-2", 0),
            ],
            point_ids,
        )

        # Verify GET /collections -> PUT /collections (Cosine) -> PUT /points?wait=true
        methods_and_paths = [
            (req.method, req.url.path, dict(req.url.params))
            for req in server.requests
        ]
        self.assertEqual(
            ("GET", "/collections/blueai_rag_chunks", {}), methods_and_paths[0]
        )
        self.assertEqual(
            ("PUT", "/collections/blueai_rag_chunks", {}), methods_and_paths[1]
        )
        self.assertEqual(
            ("PUT", "/collections/blueai_rag_chunks/points", {"wait": "true"}),
            methods_and_paths[2],
        )
        self.assertEqual(
            {"vectors": {"size": 3, "distance": "Cosine"}},
            server.collections["blueai_rag_chunks"],
        )
        self.assertTrue(
            all(
                req.headers.get("api-key") == "test-qdrant-api-key"
                for req in server.requests
            )
        )

        stored_payload = server.points["blueai_rag_chunks"][point_ids[0]]["payload"]
        self.assertEqual("Active refund SLA is 24 hours.", stored_payload["text"])
        self.assertEqual("doc-kb-1", stored_payload["document_id"])
        self.assertEqual("user-1", stored_payload["owner_id"])
        self.assertEqual("sla.md", stored_payload["source"])
        self.assertEqual(0, stored_payload["chunk_index"])
        self.assertEqual("PUBLIC_SAFE", stored_payload["access_scope"])
        self.assertEqual("2099-12-31T23:59:59Z", stored_payload["expires_at"])

        # Filtered search by owner_id and document_id
        owner_hits = repo.similarity_search_with_score_by_vector(
            [1.0, 0.0, 0.0], k=5, owner_id="user-1", document_id="doc-kb-1"
        )
        self.assertEqual(1, len(owner_hits))
        doc, score = owner_hits[0]
        self.assertEqual("Active refund SLA is 24 hours.", doc.page_content)
        self.assertEqual("PUBLIC_SAFE", doc.metadata["access_scope"])
        self.assertEqual("2099-12-31T23:59:59Z", doc.metadata["expires_at"])
        self.assertAlmostEqual(0.9, score, places=6)

        last_search_body = json.loads(server.requests[-1].content.decode("utf-8"))
        self.assertTrue(last_search_body["with_payload"])
        self.assertEqual(
            {
                "must": [
                    {"key": "owner_id", "match": {"value": "user-1"}},
                    {"key": "document_id", "match": {"value": "doc-kb-1"}},
                ]
            },
            last_search_body["filter"],
        )

        # Delete by document_id (?wait=true)
        removed = repo.delete_document("doc-private-2")
        self.assertEqual(1, removed)
        self.assertEqual(
            ("POST", "/collections/blueai_rag_chunks/points/delete"),
            (server.requests[-1].method, server.requests[-1].url.path),
        )
        self.assertEqual("true", server.requests[-1].url.params.get("wait"))
        remaining = repo.similarity_search_with_score_by_vector([1.0, 0.0, 0.0], k=5)
        self.assertEqual(1, len(remaining))
        self.assertEqual("doc-kb-1", remaining[0][0].metadata["document_id"])

        # Reset collection
        repo.reset_collection()
        self.assertNotIn("blueai_rag_chunks", server.collections)
        self.assertEqual(0, repo.delete_document("doc-kb-1"))

    def test_qdrant_mode_bypasses_pickle_and_allows_multi_replica_workers(self) -> None:
        server = MockQdrantServer(create_status=409)
        transport = httpx.MockTransport(server.handler)
        qdrant_repo = QdrantVectorRepository(
            url="http://qdrant.internal:6333",
            collection_name="blueai_rag_chunks",
            transport=transport,
            embeddings=FakeEmbeddings(),
        )
        self.addCleanup(qdrant_repo.close)

        with tempfile.TemporaryDirectory() as temp_index_dir, patch.dict(
            "os.environ",
            {
                "VECTOR_BACKEND": "qdrant",
                "QDRANT_URL": "http://qdrant.internal:6333",
                "WEB_CONCURRENCY": "4",
                "UVICORN_WORKERS": "4",
                "RAG_INDEX_DIR": temp_index_dir,
                "JAVA_WORKER_API_KEY": "worker-secret-qdrant-test",
            },
            clear=False,
        ), patch.object(
            pickle,
            "load",
            side_effect=AssertionError("pickle.load must NEVER run"),
        ), patch.object(
            pickle,
            "loads",
            side_effect=AssertionError("pickle.loads must NEVER run"),
        ), patch.object(
            api, "start_worker", return_value=None
        ):
            # Multi-worker app boot succeeds without single-worker lock errors
            multi_worker_app = api.create_app()
            rt = runtime_module.RagRuntime(qdrant_repository=qdrant_repo)
            past_iso = (datetime.now(timezone.utc) - timedelta(hours=2)).isoformat()
            future_iso = (datetime.now(timezone.utc) + timedelta(days=7)).isoformat()

            rt.add_user_document(
                "doc-expired",
                "user-1",
                "ENTERPRISE_DOCUMENT",
                "expired.md",
                "Expired policy text for refund",
                400,
                50,
                access_scope="PUBLIC_SAFE",
                expires_at=past_iso,
            )
            rt.add_user_document(
                "doc-valid",
                "user-1",
                "ENTERPRISE_DOCUMENT",
                "valid.md",
                "Valid active policy text for refund",
                400,
                50,
                access_scope="PUBLIC_SAFE",
                expires_at=future_iso,
            )

            matches = rt.search("user-1", "refund policy", 5)
            self.assertEqual(["doc-valid"], [m.documentId for m in matches])
            self.assertGreater(matches[0].score, 0.9)
            self.assertEqual([], list(Path(temp_index_dir).iterdir()))

            with TestClient(multi_worker_app) as client:
                health_resp = client.get("/health")
                self.assertEqual(200, health_resp.status_code)
                self.assertTrue(health_resp.json()["indexPresent"])

    def test_faiss_mode_is_100_percent_pickle_free_and_preserves_csv_acl_and_ttl(
        self,
    ) -> None:
        faiss_source = inspect.getsource(faiss_model)
        backend_source = inspect.getsource(vector_backend)
        self.assertNotIn("allow_dangerous_deserialization=True", faiss_source)
        self.assertNotIn("import pickle", faiss_source)
        self.assertNotIn("import pickle", backend_source)

        past_iso = "2020-01-01T00:00:00Z"
        future_iso = "2099-12-31T23:59:59Z"
        csv_bytes = (
            "record_id,title,content,access_scope,expires_at\n"
            f"ROW-EXP,Old Policy,Expired promo policy,{ 'PUBLIC_SAFE' },{past_iso}\n"
            f"ROW-RES,Secret SOP,Restricted internal SOP,INTERNAL_RESTRICTED,{future_iso}\n"
            f"ROW-OK,Current Policy,Valid customer refund policy,PUBLIC_SAFE,{future_iso}\n"
        ).encode("utf-8")
        extracted_csv = document_parser.extract_text(csv_bytes, "text/csv", "kb.csv")

        with tempfile.TemporaryDirectory() as index_dir, patch.dict(
            "os.environ",
            {"VECTOR_BACKEND": "faiss", "RAG_INDEX_DIR": index_dir},
            clear=False,
        ), patch.object(
            pickle,
            "load",
            side_effect=AssertionError("pickle.load must never be called"),
        ), patch.object(
            pickle,
            "dump",
            side_effect=AssertionError("pickle.dump must never be called"),
        ):
            # Seed KB from synthetic single-doc list without hitting network
            seed_doc = Document(
                page_content="Seed baseline public entry",
                metadata={
                    "record_id": "SEED-1",
                    "document_id": "DOC-SEED",
                    "source_type": "APPROVED_KB",
                    "access_scope": "PUBLIC_SAFE",
                    "expires_at": future_iso,
                    "approval_status": "APPROVED",
                },
            )
            rt = runtime_module.RagRuntime()
            with patch.object(
                faiss_model, "load_documents", return_value=[seed_doc]
            ), patch.object(rt, "_embeddings", return_value=FakeEmbeddings()):
                chunk_count = rt.add_user_document(
                    "doc-csv-acl",
                    "admin-1",
                    "ENTERPRISE_DOCUMENT",
                    "kb.csv",
                    extracted_csv,
                    800,
                    100,
                )
                self.assertEqual(3, chunk_count)

                files_on_disk = {p.name for p in Path(index_dir).iterdir() if p.is_file()}
                self.assertIn("index.faiss", files_on_disk)
                self.assertIn("docstore.json", files_on_disk)
                self.assertIn("manifest.json", files_on_disk)
                self.assertNotIn("index.pkl", files_on_disk)

            # Reload from disk in a brand-new RagRuntime instance (zero pickle!)
            reloaded = runtime_module.RagRuntime()
            with patch.object(reloaded, "_embeddings", return_value=FakeEmbeddings()):
                matches = reloaded.search("user-1", "refund policy", 10)
                returned_chunk_ids = [m.chunkId for m in matches]
                self.assertIn("ROW-OK", returned_chunk_ids)
                self.assertNotIn("ROW-EXP", returned_chunk_ids)
                self.assertNotIn("ROW-RES", returned_chunk_ids)

    def test_bundled_kb_loader_and_worker_ingestion_preserve_access_scope_and_expires_at(
        self,
    ) -> None:
        docs = knowledge_base_model.load_documents()
        self.assertGreater(len(docs), 0)
        self.assertTrue(all("access_scope" in d.metadata for d in docs))
        self.assertTrue(all("expires_at" in d.metadata for d in docs))
        self.assertTrue(any(d.metadata["access_scope"] == "PUBLIC_SAFE" for d in docs))

        captured_calls: list[tuple[tuple, dict]] = []

        def governance_indexer(*args, **kwargs) -> int:
            captured_calls.append((args, kwargs))
            return 1

        class ClaimClient:
            async def post(self, url, **_kwargs):
                if url.endswith("/purge"):
                    return SimpleNamespace(status_code=200, raise_for_status=lambda: None)
                return SimpleNamespace(
                    status_code=200,
                    raise_for_status=lambda: None,
                    json=lambda: [
                        {
                            "id": "doc-gov-1",
                            "ownerId": "admin-1",
                            "sourceType": "ENTERPRISE_DOCUMENT",
                            "contentType": "text/plain",
                            "originalFilename": "gov.txt",
                            "requestedChunkSize": 600,
                            "requestedChunkOverlap": 50,
                            "attemptId": "att-gov-1",
                            "accessScope": "INTERNAL",
                            "expiresAt": "2030-06-01T00:00:00Z",
                        }
                    ],
                )

            async def get(self, *_args, **_kwargs):
                return SimpleNamespace(
                    status_code=200,
                    content=b"Enterprise governance policy",
                    raise_for_status=lambda: None,
                )

            async def patch(self, *_args, **_kwargs):
                return SimpleNamespace(status_code=200, raise_for_status=lambda: None)

        processed = asyncio.run(
            ingestion_service.claim_and_process_documents(
                ClaimClient(), "http://java:8080", "worker-key", governance_indexer
            )
        )
        self.assertEqual(1, processed)
        self.assertEqual(
            {
                "access_scope": "INTERNAL",
                "expires_at": "2030-06-01T00:00:00Z",
            },
            captured_calls[0][1],
        )

    def test_request_id_traceparent_propagation_metrics_and_unchanged_readiness_schema(
        self,
    ) -> None:
        server = MockQdrantServer()
        qdrant_repo = QdrantVectorRepository(
            url="http://qdrant.internal:6333",
            transport=httpx.MockTransport(server.handler),
            embeddings=FakeEmbeddings(),
        )
        self.addCleanup(qdrant_repo.close)

        traceparent_val = "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01"
        healthy_worker = {
            "configured": True,
            "running": True,
            "consecutiveFailures": 0,
            "lastSuccessAt": datetime.now(timezone.utc).isoformat(),
            "intervalSeconds": 5,
        }

        with patch.dict(
            "os.environ",
            {
                "GEMINI_API_KEY": "test-gemini-key",
                "JAVA_WORKER_API_KEY": "test-worker-secret",
                "VECTOR_BACKEND": "qdrant",
                "QDRANT_URL": "http://qdrant.internal:6333",
            },
            clear=False,
        ), patch.object(api, "start_worker", return_value=None), patch.object(
            runtime_module.runtime, "_qdrant_repository", qdrant_repo
        ), patch.object(
            health_controller, "worker_status", return_value=healthy_worker
        ):
            test_app = api.create_app()
            with TestClient(test_app) as client:
                # 1) Incoming X-Request-Id + traceparent echoed & propagated outbound
                search_resp = client.post(
                    "/v1/retrieval/search",
                    headers={
                        "X-Worker-Api-Key": "test-worker-secret",
                        "X-Request-Id": "req-corr-001",
                        "traceparent": traceparent_val,
                    },
                    json={"userId": "user-1", "query": "refund", "limit": 3},
                )
                self.assertEqual(200, search_resp.status_code)
                self.assertEqual("req-corr-001", search_resp.headers["X-Request-Id"])
                self.assertEqual(traceparent_val, search_resp.headers["traceparent"])
                self.assertTrue(
                    any(
                        req.headers.get("X-Request-Id") == "req-corr-001"
                        and req.headers.get("traceparent") == traceparent_val
                        for req in server.requests
                    )
                )

                # 2) Missing X-Request-Id mints a valid UUIDv4 & keeps /readiness schema untouched
                readiness_resp = client.get("/readiness")
                self.assertEqual(200, readiness_resp.status_code)
                generated_id = readiness_resp.headers.get("X-Request-Id", "")
                self.assertEqual(4, uuid.UUID(generated_id).version)
                self.assertEqual(
                    {
                        "status": "ready",
                        "provider": "gemini",
                        "documentWorker": "ready",
                    },
                    readiness_resp.json(),
                )

                # 3) Record chunk ingestion and scrape Prometheus /metrics
                qdrant_repo.add_user_document(
                    "doc-metric-1",
                    "user-1",
                    "USER_DOCUMENT",
                    "metric.txt",
                    "Chunk text recorded in Prometheus metrics.",
                    400,
                    50,
                )
                metrics_resp = client.get("/metrics")
                self.assertEqual(200, metrics_resp.status_code)
                self.assertTrue(
                    metrics_resp.headers["content-type"].startswith(
                        "text/plain; version=0.0.4"
                    )
                )
                body = metrics_resp.text
                self.assertIn("# TYPE rag_http_requests_total counter", body)
                self.assertIn(
                    'rag_http_requests_total{method="POST",path="/v1/retrieval/search",status="200"} 1',
                    body,
                )
                self.assertIn(
                    'rag_http_requests_total{method="GET",path="/readiness",status="200"} 1',
                    body,
                )
                self.assertIn('rag_vector_backend_info{backend="qdrant"} 1', body)
                self.assertIn("rag_ingested_chunks_total 1", body)

                # 4) Malformed/CRLF X-Request-Id is sanitized to UUIDv4 even on 401 errors
                unauth_resp = client.post(
                    "/v1/retrieval/search",
                    headers={"X-Request-Id": "bad\r\ninjected: 1"},
                    json={"userId": "user-1", "query": "refund", "limit": 1},
                )
                self.assertEqual(401, unauth_resp.status_code)
                self.assertEqual(
                    4, uuid.UUID(unauth_resp.headers["X-Request-Id"]).version
                )

    def test_legacy_pickle_faiss_index_is_refused_and_replaced_without_unpickling(
        self,
    ) -> None:
        seed_doc = Document(
            page_content="Rebuilt safe knowledge base chunk",
            metadata={
                "record_id": "SAFE-1",
                "document_id": "DOC-SAFE",
                "source_type": "APPROVED_KB",
                "access_scope": "PUBLIC_SAFE",
                "expires_at": "2099-01-01T00:00:00Z",
                "approval_status": "APPROVED",
            },
        )
        with tempfile.TemporaryDirectory() as index_dir, patch.dict(
            "os.environ",
            {"VECTOR_BACKEND": "faiss", "RAG_INDEX_DIR": index_dir},
            clear=False,
        ), patch.object(
            pickle,
            "load",
            side_effect=AssertionError("pickle.load must never execute on legacy index.pkl"),
        ):
            # Plant a legacy index.faiss + untrusted index.pkl without docstore.json
            Path(index_dir, "index.faiss").write_bytes(b"legacy-faiss-stub")
            Path(index_dir, "index.pkl").write_bytes(b"cos\nsystem\n(S'echo pwned'\ntR.")

            rt = runtime_module.RagRuntime()
            with patch.object(
                faiss_model, "load_documents", return_value=[seed_doc]
            ), patch.object(rt, "_embeddings", return_value=FakeEmbeddings()):
                matches = rt.search("user-1", "safe knowledge", 3)
                self.assertEqual(["DOC-SAFE"], [m.documentId for m in matches])

            files_after = {p.name for p in Path(index_dir).iterdir() if p.is_file()}
            self.assertIn("docstore.json", files_after)
            self.assertIn("manifest.json", files_after)
            self.assertNotIn("index.pkl", files_after)

    def test_repository_secret_scanner_remains_clean(self) -> None:
        rag_root = Path(__file__).resolve().parents[1]
        self.assertEqual([], find_secrets(rag_root))


if __name__ == "__main__":
    unittest.main()
