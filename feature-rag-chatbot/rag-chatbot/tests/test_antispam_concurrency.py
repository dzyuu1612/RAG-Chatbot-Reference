import threading
import unittest
from types import SimpleNamespace
from unittest.mock import Mock, patch

from fastapi.testclient import TestClient

from app import main as api
from app.controllers import completion as completion_controller
from app.services import completion as completion_service
from app.services import runtime as runtime_module


class AntispamAndConcurrencyTest(unittest.TestCase):
    def setUp(self):
        self.enterContext(patch.dict("os.environ", {
            "GEMINI_CHAT_MODEL": "test-primary",
            "GEMINI_CHAT_FALLBACK_MODELS": "test-backup",
            "JAVA_WORKER_API_KEY": "test-worker-key",
        }))
        self.enterContext(patch.object(api, "start_worker", return_value=None))

    def test_completion_always_sets_zero_sdk_retries_and_skips_overload_sleep(self):
        primary = Mock()
        primary.invoke.side_effect = RuntimeError("503 UNAVAILABLE")
        backup = Mock()
        backup.invoke.side_effect = RuntimeError("503 HIGH DEMAND")

        with patch.object(completion_service, "ChatGoogleGenerativeAI", side_effect=[primary, backup]) as factory, \
                TestClient(api.app) as client:
            response = client.post(
                "/v1/chat/completions",
                headers={"X-Worker-Api-Key": "test-worker-key"},
                json={"messages": [{"role": "user", "content": "Hello"}]},
            )
            self.assertEqual(502, response.status_code)
            self.assertEqual([0, 0], [call.kwargs["max_retries"] for call in factory.call_args_list])
            self.assertEqual(1, primary.invoke.call_count)
            self.assertEqual(1, backup.invoke.call_count)

    def test_semaphore_limit_reads_env_default_and_handles_invalid_values(self):
        with patch.dict("os.environ", {}, clear=True):
            self.assertEqual(16, completion_controller.read_max_concurrent_requests())
        with patch.dict("os.environ", {"RAG_MAX_CONCURRENT_REQUESTS": "4"}):
            self.assertEqual(4, completion_controller.read_max_concurrent_requests())
        with patch.dict("os.environ", {"RAG_MAX_CONCURRENT_REQUESTS": "0"}):
            self.assertEqual(1, completion_controller.read_max_concurrent_requests())
        with patch.dict("os.environ", {"RAG_MAX_CONCURRENT_REQUESTS": "not-a-number"}):
            self.assertEqual(16, completion_controller.read_max_concurrent_requests())

    def test_concurrency_semaphore_rejects_excess_completion_and_retrieval_with_503(self):
        entered = threading.Event()
        both_entered = threading.Event()
        release = threading.Event()
        counter_lock = threading.Lock()
        active_calls = 0

        def slow_complete(_request):
            nonlocal active_calls
            with counter_lock:
                active_calls += 1
                if active_calls == 1:
                    entered.set()
                if active_calls == 2:
                    both_entered.set()
            release.wait(timeout=5)
            return completion_service.ChatCompletionResponse(
                id="chatcmpl-ok",
                model="test-primary",
                choices=[
                    completion_service.CompletionChoice(
                        message=completion_service.ChatMessage(role="assistant", content="ok")
                    )
                ],
            )

        with patch.dict("os.environ", {
            "JAVA_WORKER_API_KEY": "test-worker-key",
            "RAG_MAX_CONCURRENT_REQUESTS": "2",
        }), patch.object(runtime_module.runtime, "complete", side_effect=slow_complete), \
                patch.object(runtime_module.runtime, "search", return_value=[]) as search_mock, \
                TestClient(api.app) as client:
            results = []
            threads = []
            for _ in range(2):
                def run_call():
                    res = client.post(
                        "/v1/chat/completions",
                        headers={"X-Worker-Api-Key": "test-worker-key"},
                        json={"messages": [{"role": "user", "content": "Hello"}]},
                    )
                    results.append(res.status_code)

                thread = threading.Thread(target=run_call)
                thread.start()
                threads.append(thread)

            self.assertTrue(both_entered.wait(timeout=5))

            saturated_completion = client.post(
                "/v1/chat/completions",
                headers={"X-Worker-Api-Key": "test-worker-key"},
                json={"messages": [{"role": "user", "content": "Saturated"}]},
            )
            self.assertEqual(503, saturated_completion.status_code)

            saturated_retrieval = client.post(
                "/v1/retrieval/search",
                headers={"X-Worker-Api-Key": "test-worker-key"},
                json={"userId": "user-1", "query": "policy", "limit": 4},
            )
            self.assertEqual(503, saturated_retrieval.status_code)
            search_mock.assert_not_called()

            release.set()
            for thread in threads:
                thread.join(timeout=5)

            self.assertEqual([200, 200], results)

            after_release = client.post(
                "/v1/retrieval/search",
                headers={"X-Worker-Api-Key": "test-worker-key"},
                json={"userId": "user-1", "query": "policy", "limit": 4},
            )
            self.assertEqual(200, after_release.status_code)
            search_mock.assert_called_once()


if __name__ == "__main__":
    unittest.main()
