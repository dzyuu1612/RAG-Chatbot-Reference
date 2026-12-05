import unittest
from types import SimpleNamespace
from unittest.mock import Mock, patch

import httpx
from google.genai.errors import APIError

from app.services.embedding_usage import (
    EmbeddingRateLimitError,
    MeteredEmbeddings,
    _worker_quota,
    query_usage,
)
from app.models.schemas import ChatCompletionRequest, ChatMessage
from app.services.completion import CompletionService


class EmbeddingUsageTest(unittest.TestCase):
    def adapter(self, usage=None, count=6):
        models = Mock()
        models.count_tokens.return_value = SimpleNamespace(total_tokens=count)
        models.embed_content.return_value = SimpleNamespace(
            embeddings=[SimpleNamespace(values=[0.1, 0.2])], usage_metadata=usage)
        return MeteredEmbeddings.model_construct(model="gemini-embedding-001", client=SimpleNamespace(models=models)), models

    def test_preserves_query_vector_and_uses_provider_count_when_usage_is_absent(self):
        adapter, models = self.adapter()
        with query_usage() as usage:
            self.assertEqual(adapter.embed_query("BlueAI"), [0.1, 0.2])
        self.assertEqual(usage[0].tokens, 6)
        self.assertEqual(usage[0].source, "COUNT_TOKENS")
        self.assertEqual(models.embed_content.call_args.kwargs["config"].task_type, "RETRIEVAL_QUERY")
        self.assertEqual(models.embed_content.call_args.kwargs["config"].http_options.retry_options.attempts, 1)

    def test_prefers_actual_usage_and_isolates_each_query_context(self):
        adapter, _ = self.adapter(SimpleNamespace(prompt_token_count=5))
        with query_usage() as outer:
            adapter.embed_query("one")
            with query_usage() as inner:
                adapter.embed_query("two")
            adapter.embed_query("three")
        self.assertEqual([value.tokens for value in outer], [5, 5])
        self.assertEqual(len(inner), 1)
        self.assertEqual(outer[0].source, "USAGE_METADATA")

    def test_overlong_input_does_not_silently_truncate_or_call_embedding(self):
        adapter, models = self.adapter(count=2041)
        with self.assertRaises(ValueError):
            adapter.embed_query("too long")
        models.embed_content.assert_not_called()

    @patch("app.services.embedding_usage.time.sleep")
    def test_embed_query_keeps_single_attempt_and_never_sleeps_on_429(self, sleep):
        adapter, models = self.adapter()
        models.embed_content.side_effect = APIError(
            429, {"error": {"code": 429, "status": "RESOURCE_EXHAUSTED", "message": "quota"}}
        )
        with self.assertRaises(APIError):
            adapter.embed_query("BlueAI")
        self.assertEqual(models.embed_content.call_count, 1)
        self.assertEqual(models.embed_content.call_args.kwargs["config"].http_options.retry_options.attempts, 1)
        self.assertEqual(models.count_tokens.call_args.kwargs["config"].http_options.retry_options.attempts, 1)
        sleep.assert_not_called()

    @patch("app.services.embedding_usage._worker_quota")
    def test_indexing_is_system_usage_and_is_not_added_to_the_query_counter(self, callback):
        callback.return_value = {"id": "operation"}
        adapter, models = self.adapter()
        with query_usage() as usage:
            self.assertEqual(adapter.embed_documents(["Document text"]), [[0.1, 0.2]])
        self.assertEqual(usage, [])
        self.assertEqual(callback.call_args.args[0], "confirm")
        self.assertEqual(callback.call_args.args[1]["measurement"], "COUNT_TOKENS")
        self.assertEqual(models.embed_content.call_args.kwargs["config"].task_type, "RETRIEVAL_DOCUMENT")

    @patch("app.services.embedding_usage._worker_quota", return_value=None)
    def test_embed_documents_packs_up_to_20_chunks_within_20000_bytes(self, _quota):
        adapter, models = self.adapter(count=100)
        models.embed_content.side_effect = lambda **kwargs: SimpleNamespace(
            embeddings=[SimpleNamespace(values=[float(i)]) for i, _ in enumerate(kwargs["contents"])],
            usage_metadata=None,
        )
        texts = [f"chunk-{i}" for i in range(25)]
        vectors = adapter.embed_documents(texts)
        self.assertEqual(len(vectors), 25)
        self.assertEqual([len(call.kwargs["contents"]) for call in models.embed_content.call_args_list], [20, 5])

        models.embed_content.reset_mock()
        large_texts = ["x" * 6000 for _ in range(4)]
        with patch.dict("os.environ", {"EMBEDDING_TPM_CEILING": "0"}):
            vectors = adapter.embed_documents(large_texts)
        self.assertEqual(len(vectors), 4)
        self.assertEqual([len(call.kwargs["contents"]) for call in models.embed_content.call_args_list], [3, 1])

    @patch("app.services.embedding_usage._worker_quota")
    def test_batch_count_tokens_called_once_when_all_chunks_within_2040_bytes(self, quota):
        quota.return_value = {"id": "op-1"}
        adapter, models = self.adapter(count=30)
        models.embed_content.return_value = SimpleNamespace(
            embeddings=[SimpleNamespace(values=[0.1]), SimpleNamespace(values=[0.2]), SimpleNamespace(values=[0.3])],
            usage_metadata=None,
        )
        vectors = adapter.embed_documents(["alpha", "beta", "gamma"])
        self.assertEqual(vectors, [[0.1], [0.2], [0.3]])
        self.assertEqual(models.count_tokens.call_count, 1)
        self.assertEqual(len(models.count_tokens.call_args.kwargs["contents"]), 3)
        self.assertEqual(models.count_tokens.call_args.kwargs["config"].http_options.retry_options.attempts, 1)
        self.assertEqual(quota.call_args.args[1]["promptTokens"], 33)

    @patch("app.services.embedding_usage.time.sleep")
    @patch("app.services.embedding_usage._worker_quota")
    def test_per_item_count_tokens_and_overlong_guard_when_chunk_exceeds_2040_bytes(self, quota, sleep):
        quota.return_value = {"id": "op-1"}
        adapter, models = self.adapter()
        models.count_tokens.side_effect = [
            SimpleNamespace(total_tokens=10),
            SimpleNamespace(total_tokens=2041),
        ]
        with self.assertRaises(ValueError):
            adapter.embed_documents(["short", "a" * 2041])
        self.assertEqual(models.count_tokens.call_count, 2)
        models.embed_content.assert_not_called()
        sleep.assert_not_called()
        self.assertEqual(quota.call_args.args[0], "release")

    @patch("app.services.embedding_usage._worker_quota", return_value=None)
    def test_tpm_pacer_sleeps_in_30s_steps_calling_progress_and_can_disable(self, _quota):
        adapter, _models = self.adapter(usage=SimpleNamespace(prompt_token_count=400))
        clock = [100.0]
        sleeps: list[float] = []

        def fake_monotonic():
            return clock[0]

        def fake_sleep(seconds):
            sleeps.append(seconds)
            clock[0] += seconds

        progress = Mock()
        fake_time = SimpleNamespace(monotonic=fake_monotonic, sleep=fake_sleep)
        with patch("app.services.embedding_usage.time", fake_time), \
                patch.dict("os.environ", {"EMBEDDING_TPM_CEILING": "500", "EMBEDDING_MAX_BATCH_ITEMS": "1"}):
            vectors = adapter.embed_documents(["first", "second"], on_batch_progress=progress)
        self.assertEqual(len(vectors), 2)
        self.assertEqual(sleeps, [30.0, 30.0, 1.0])
        self.assertGreaterEqual(progress.call_count, 4)

        sleeps.clear()
        with patch("app.services.embedding_usage.time", fake_time), \
                patch.dict("os.environ", {"EMBEDDING_TPM_CEILING": "0", "EMBEDDING_MAX_BATCH_ITEMS": "1"}):
            adapter.embed_documents(["first", "second"])
        self.assertEqual(sleeps, [])

    @patch("app.services.embedding_usage.time.sleep")
    @patch("app.services.embedding_usage._worker_quota")
    def test_rate_limit_429_releases_quota_retries_and_uses_retry_after(self, quota, sleep):
        quota.side_effect = [
            {"id": "res-1"},
            None,
            {"id": "res-2"},
            None,
            {"id": "res-3"},
            None,
        ]
        adapter, models = self.adapter(usage=SimpleNamespace(prompt_token_count=12))
        err_429 = APIError(429, {"error": {"code": 429, "status": "RESOURCE_EXHAUSTED", "message": "limit"}})
        models.embed_content.side_effect = [
            err_429,
            err_429,
            SimpleNamespace(embeddings=[SimpleNamespace(values=[0.5])], usage_metadata=SimpleNamespace(prompt_token_count=12)),
        ]
        progress = Mock()
        vectors = adapter.embed_documents(["hello"], on_batch_progress=progress)
        self.assertEqual(vectors, [[0.5]])
        self.assertEqual([call.args[0] for call in sleep.call_args_list], [20, 40])
        self.assertEqual([call.args[0] for call in quota.call_args_list], ["reserve", "release", "reserve", "release", "reserve", "confirm"])
        self.assertGreaterEqual(progress.call_count, 3)

        sleep.reset_mock()
        quota.reset_mock()
        quota.side_effect = [{"id": "res-4"}, None, {"id": "res-5"}, None]
        resp = httpx.Response(429, headers={"Retry-After": "12"})
        err_retry_after = APIError(429, {"error": {"code": 429, "status": "RESOURCE_EXHAUSTED"}}, response=resp)
        models.embed_content.side_effect = [
            err_retry_after,
            SimpleNamespace(embeddings=[SimpleNamespace(values=[0.9])], usage_metadata=SimpleNamespace(prompt_token_count=10)),
        ]
        self.assertEqual(adapter.embed_documents(["hello"]), [[0.9]])
        sleep.assert_called_once_with(12.0)

    @patch("app.services.embedding_usage.time.sleep")
    @patch("app.services.embedding_usage._worker_quota")
    def test_rate_limit_exhaustion_raises_embedding_rate_limit_error(self, quota, sleep):
        quota.return_value = {"id": "res-1"}
        adapter, models = self.adapter()
        models.embed_content.side_effect = APIError(
            429, {"error": {"code": 429, "status": "RESOURCE_EXHAUSTED"}}
        )
        with patch.dict("os.environ", {"EMBEDDING_RATE_LIMIT_MAX_RETRIES": "2"}):
            with self.assertRaises(EmbeddingRateLimitError):
                adapter.embed_documents(["hello"])
        self.assertEqual(models.embed_content.call_count, 3)
        self.assertEqual([call.args[0] for call in sleep.call_args_list], [20, 40])
        self.assertEqual([call.args[0] for call in quota.call_args_list], ["reserve", "release", "reserve", "release", "reserve", "release"])

    @patch("app.services.embedding_usage.time.sleep")
    @patch("app.services.embedding_usage._worker_quota")
    def test_transient_503_500_retries_with_shorter_backoff_while_400_403_do_not_retry(self, quota, sleep):
        quota.return_value = {"id": "res-1"}
        adapter, models = self.adapter(usage=SimpleNamespace(prompt_token_count=8))
        models.embed_content.side_effect = [
            APIError(503, {"error": {"code": 503, "status": "UNAVAILABLE"}}),
            APIError(500, {"error": {"code": 500, "status": "DEADLINE_EXCEEDED"}}),
            SimpleNamespace(embeddings=[SimpleNamespace(values=[0.2])], usage_metadata=SimpleNamespace(prompt_token_count=8)),
        ]
        self.assertEqual(adapter.embed_documents(["hello"]), [[0.2]])
        self.assertEqual([call.args[0] for call in sleep.call_args_list], [3, 8])

        for code in (400, 401, 403):
            sleep.reset_mock()
            quota.reset_mock()
            models.embed_content.reset_mock()
            models.embed_content.side_effect = APIError(code, {"error": {"code": code, "status": "INVALID_ARGUMENT"}})
            with self.subTest(code=code), self.assertRaises(APIError):
                adapter.embed_documents(["hello"])
            self.assertEqual(models.embed_content.call_count, 1)
            sleep.assert_not_called()
            self.assertEqual([call.args[0] for call in quota.call_args_list], ["reserve", "release"])

    @patch("app.services.embedding_usage.time.sleep")
    @patch("app.services.embedding_usage.httpx.post")
    def test_worker_quota_release_tolerates_404_and_reserve_429_retries_with_heartbeat(self, post, sleep):
        env = {
            "AI_TOKEN_QUOTA_ENABLED": "true",
            "JAVA_API_BASE_URL": "http://java.local",
            "JAVA_WORKER_API_KEY": "worker-key",
        }
        with patch.dict("os.environ", env):
            post.return_value = httpx.Response(404, request=httpx.Request("POST", "http://java.local/release"))
            self.assertIsNone(_worker_quota("release", {"reservation": {"id": "r1"}}))

            post.side_effect = [
                httpx.Response(429, headers={"Retry-After": "90"}, request=httpx.Request("POST", "http://java.local/reserve")),
                httpx.Response(200, json={"id": "r2"}, request=httpx.Request("POST", "http://java.local/reserve")),
            ]
            hb = Mock()
            res = _worker_quota("reserve", {"inputBound": 1024}, heartbeat=hb)
            self.assertEqual(res, {"id": "r2"})
            hb.assert_called_once()
            sleep.assert_called_once_with(65)

    @patch("app.services.completion.ChatGoogleGenerativeAI")
    @patch("app.services.completion._chat_models", return_value=["primary", "backup"])
    def test_accounted_completion_caps_output_and_does_not_replay_an_ambiguous_timeout(self, _models, llm):
        llm.return_value.invoke.side_effect = TimeoutError("provider timeout")
        with self.assertRaises(TimeoutError):
            CompletionService().complete(ChatCompletionRequest(messages=[ChatMessage(role="user", content="hello")],
                operation_id="qa-operation", max_tokens=512))
        self.assertEqual(llm.call_count, 1)
        self.assertEqual(llm.call_args.kwargs["max_tokens"], 512)
        self.assertEqual(llm.call_args.kwargs["max_retries"], 0)


if __name__ == "__main__":
    unittest.main()
