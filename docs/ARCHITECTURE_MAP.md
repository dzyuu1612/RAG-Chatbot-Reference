# Bản đồ Kiến trúc & Hướng dẫn Đọc Code (`BlueAI Platform`)

Tài liệu này là điểm xuất phát dành cho thành viên mới hoặc bất kỳ ai cần rà nhanh luồng chạy và vị trí code sau đợt refactor module hóa của **BlueAI Platform**.

> [!IMPORTANT]
> **Service Python RAG thật nằm ở `feature-rag-chatbot/rag-chatbot/`** (được `BE/compose.yaml` build qua `context: ../feature-rag-chatbot/rag-chatbot` cho container `rag-ai`).
> Nếu trên máy local của bạn từng xuất hiện thư mục `rag-chatbot/` rỗng hoặc chỉ còn `__pycache__/` ở thư mục gốc của repo, đó **chỉ là tàn dư cũ** — không phải service đang chạy và không nên sửa code ở đó.

---

## 1. Kiến trúc tổng quan

```mermaid
flowchart LR
    SPA["FE React SPA<br/>(FE/src)"] -->|"HTTP /api & /widget.js"| NGINX["Nginx Reverse Proxy<br/>(FE/nginx.conf)"]
    NGINX -->|"Proxy /api/* -> auth-api:8080"| BE["BE Spring Boot<br/>(auth-api · BE/src)"]

    BE -->|"Auth, hội thoại, tài liệu,<br/>Bot Studio, AI tasks"| MYSQL[("MySQL 8.4")]
    BE -->|"Widget rate limit,<br/>session lock, idempotency"| REDIS[("Redis 7.4")]

    BE -->|"Retrieval & Chat completion<br/>(http://rag-ai:8000)"| RAG["Python FastAPI<br/>(rag-ai · feature-rag-chatbot/rag-chatbot)"]
    RAG -->|"Vector search / Ingestion"| FAISS[("FAISS index volume")]
    RAG -->|"Worker poll & callback<br/>(X-Worker-Key)"| BE
    RAG -->|"Embeddings & Generation"| GEMINI["Google Gemini API"]
```

### Tóm tắt trách nhiệm từng lớp

1. **FE React SPA (`FE/src/`)** → giao diện chat nội bộ, quản trị tri thức RAG, màn hình cấu hình **BlueAI Custom (Bot Studio)** và widget nhúng.
2. **Nginx (`FE/nginx.conf`)** → phục vụ static bundle của React và proxy `/api/*` sang `auth-api:8080` (tăng `client_max_body_size` riêng cho upload tài liệu `/api/v1/documents`, nâng `proxy_read_timeout` lên `150s` cho luồng RAG/LLM).
3. **BE Spring Boot (`BE/src/main/java/com/blueai/`)** → cổng nghiệp vụ trung tâm: xác thực JWT/cookie, quản lý hội thoại & context, tư vấn sản phẩm, Bot Studio & Dialog runtime, hàng đợi `ai_task`, và điều phối gọi sang Python RAG.
4. **MySQL & Redis** → MySQL lưu dữ liệu bền vững (user, conversation, document, bot release, ai_task); Redis giữ state ngắn hạn (rate limit, lock, idempotency và context phiên widget).
5. **Python FastAPI `rag-ai` (`feature-rag-chatbot/rag-chatbot/app/`)** → tách chunk, tạo embedding, lưu/tìm vector trong **FAISS**, chạy worker nền xử lý tài liệu mới, và gọi **Gemini** cho embedding + completion.

---

## 2. Đọc code từ đâu? (Theo từng tính năng)

### A. Giao tiếp API từ Frontend (`FE/src/api/`)

Tầng API client đã được tách theo từng domain nhưng vẫn giữ facade `BlueAiApi` để các component gọi thống nhất:

| File | Vai trò |
| --- | --- |
| [`FE/src/api/blueAiApi.ts`](../FE/src/api/blueAiApi.ts) | **Facade chính (`BlueAiApi`)** — giữ nguyên public surface và ủy quyền sang các module domain bên dưới; đồng thời re-export types & mappers. |
| [`FE/src/api/httpClient.ts`](../FE/src/api/httpClient.ts) | `BlueAiHttpClient`, `BlueAiApiError`, `BlueAiApiOptions` — xử lý HTTP request, token/refresh cookie và chuẩn hóa lỗi API. |
| [`FE/src/api/mappers.ts`](../FE/src/api/mappers.ts) | Chuyển đổi payload backend sang model UI (`normalizeAssistantContent`, `ragSourceToCitation`, `conversationMessageToChatMessage`, `ragAnswerToChatMessage`). |
| [`FE/src/api/apiTypes.ts`](../FE/src/api/apiTypes.ts) | Định nghĩa TypeScript types cho Auth, Conversation, Context, Document, UserMemory, Quota, SystemMetrics. |
| [`FE/src/api/studioTypes.ts`](../FE/src/api/studioTypes.ts) | Định nghĩa TypeScript types cho BlueAI Studio (bot config, intent, entity, dialog node, preview, publish, runtime). |
| [`FE/src/api/authApi.ts`](../FE/src/api/authApi.ts) | Endpoints đăng nhập, refresh session, đăng xuất, đổi mật khẩu. |
| [`FE/src/api/conversationsApi.ts`](../FE/src/api/conversationsApi.ts) | CRUD hội thoại, gửi câu hỏi RAG, cấu hình chế độ context và liên kết phiên. |
| [`FE/src/api/documentsApi.ts`](../FE/src/api/documentsApi.ts) | Upload, liệt kê, theo dõi trạng thái và xóa tài liệu kho tri thức. |
| [`FE/src/api/studioApi.ts`](../FE/src/api/studioApi.ts) | Gọi các API quản lý bot trong BlueAI Custom (tạo bot, lưu draft, preview, publish, tích hợp). |
| [`FE/src/api/adminApi.ts`](../FE/src/api/adminApi.ts) | Quản trị user, quota token AI, thống kê Gemini usage và system metrics. |

---

### B. Giao diện BlueAI Custom / Bot Studio (`FE/src/components/studio/`)

Nếu cần sửa màn hình cấu hình bot (Intent, Entity, Dialog cây hội thoại, Core prompt, thử nghiệm và mã nhúng widget):

| File | Vai trò |
| --- | --- |
| [`FE/src/components/studio/ChatbotStudio.tsx`](../FE/src/components/studio/ChatbotStudio.tsx) | **Shell chính của Studio** — quản lý bot đang chọn, trạng thái draft/dirty/revision, điều phối các tab và nút lưu/publish/áp dụng. |
| [`FE/src/components/studio/IntentsEditor.tsx`](../FE/src/components/studio/IntentsEditor.tsx) | Màn hình khai báo danh sách Intent và câu mẫu huấn luyện. |
| [`FE/src/components/studio/EntitiesEditor.tsx`](../FE/src/components/studio/EntitiesEditor.tsx) | Màn hình khai báo Entity và các giá trị/từ đồng nghĩa đi kèm. |
| [`FE/src/components/studio/DialogEditor.tsx`](../FE/src/components/studio/DialogEditor.tsx) | Trình chỉnh sửa cây hội thoại (node, điều kiện khớp, slot cần hỏi thêm, phản hồi, bước chuyển tiếp). |
| [`FE/src/components/studio/dialogTreeUtils.ts`](../FE/src/components/studio/dialogTreeUtils.ts) | Các hàm thuần thao tác và duyệt cây node Dialog cho `DialogEditor`. |
| [`FE/src/components/studio/BlueAiCorePanel.tsx`](../FE/src/components/studio/BlueAiCorePanel.tsx) | Cấu hình lớp Core (vai trò, giọng điệu, quy tắc trả lời, dùng nguồn/AI và tài liệu gắn với bot). |
| [`FE/src/components/studio/TryItOutPanel.tsx`](../FE/src/components/studio/TryItOutPanel.tsx) | Khung chat thử nghiệm bản nháp ngay trong Studio kèm trace intent/entity/node. |
| [`FE/src/components/studio/IntegrationPanel.tsx`](../FE/src/components/studio/IntegrationPanel.tsx) | Hiển thị `publicKey`, cấu hình nhúng `/widget.js` và các tùy chọn tích hợp cho bot đã phát hành. |
| [`FE/src/components/studio/StudioPrimitives.tsx`](../FE/src/components/studio/StudioPrimitives.tsx) | Các UI primitives dùng chung xuyên suốt các tab Studio. |

---

### C. Tư vấn sản phẩm & trích xuất nhu cầu (`BE/src/main/java/com/blueai/product/`)

Module xử lý phân tích câu hỏi mua hàng / gói cước, đối chiếu catalog và tạo grounding snapshot an toàn cho khách hàng:

| File | Vai trò |
| --- | --- |
| [`ProductAdvisor.java`](../BE/src/main/java/com/blueai/product/ProductAdvisor.java) | **Điểm vào chính** — giải quyết intent sản phẩm một lần thành snapshot `Grounding` bất biến (`Status`, `Detail`, `ProductFacts`, `ProductConversationState`). |
| [`ProductQueryParser.java`](../BE/src/main/java/com/blueai/product/ProductQueryParser.java) | Parser rule-based trích xuất quốc gia, số ngày, ngày đi/về, ngân sách, dung lượng, số lượng từ câu hỏi nhiều ngôn ngữ. |
| [`ProductCountryMatcher.java`](../BE/src/main/java/com/blueai/product/ProductCountryMatcher.java) | Chuẩn hóa và đối chiếu tên quốc gia / thành phố / alias đa ngôn ngữ sang danh mục sản phẩm. |
| [`ProductMatchEvaluator.java`](../BE/src/main/java/com/blueai/product/ProductMatchEvaluator.java) | Chấm điểm và lọc các gói sản phẩm phù hợp với ràng buộc người dùng đã nêu. |
| [`ProductHybridCoordinator.java`](../BE/src/main/java/com/blueai/product/ProductHybridCoordinator.java) | Điều phối fallback **Zone A / Zone B**, quyết định khi nào cần gọi LLM extractor và gộp kết quả đã kiểm chứng vào trạng thái deterministic. |
| [`ProductHybridExtractor.java`](../BE/src/main/java/com/blueai/product/ProductHybridExtractor.java) | Gọi LLM để trích xuất slot có cấu trúc khi câu hỏi diễn đạt tự do vượt ngoài parser thuần quy tắc. |
| [`ProductCatalogService.java`](../BE/src/main/java/com/blueai/product/ProductCatalogService.java) | Truy vấn và cung cấp dữ liệu catalog sản phẩm đã đồng bộ trong DB/bộ nhớ. |
| [`ProductCatalogRefresher.java`](../BE/src/main/java/com/blueai/product/ProductCatalogRefresher.java) | Tác vụ làm mới dữ liệu catalog sản phẩm từ nguồn ngoài (`BluecomProductClient`). |

---

### D. Luồng Chat RAG & kiểm soát câu trả lời (`BE/src/main/java/com/blueai/rag/chat/service/`)

Khi người dùng hỏi từ `ChatWorkspace` hoặc gọi `RagChatController`, luồng đi qua các lớp sau:

| File | Vai trò |
| --- | --- |
| [`RagChatService.java`](../BE/src/main/java/com/blueai/rag/chat/service/RagChatService.java) | **Service điều phối trung tâm** của một lượt chat: kiểm tra user/conversation, rate limit, token quota, gọi Dialog/Product/RAG và lưu tin nhắn. |
| [`RagChatDialogCoordinator.java`](../BE/src/main/java/com/blueai/rag/chat/service/RagChatDialogCoordinator.java) | Tra cứu cấu hình bot đang active, lưu/khôi phục trạng thái Dialog của phiên và chạy đánh giá Dialog runtime. |
| [`RagChatReplyBuilder.java`](../BE/src/main/java/com/blueai/rag/chat/service/RagChatReplyBuilder.java) | Dựng câu trả lời cuối cùng từ kết quả retrieval, context, product grounding, citation `[S1]` và phát event hoàn tất lượt chat. |
| [`GroundedReplyComposer.java`](../BE/src/main/java/com/blueai/rag/chat/service/GroundedReplyComposer.java) | Soạn prompt và ép câu trả lời bám sát nguồn tài liệu + facts sản phẩm đã kiểm chứng. |
| [`BilingualReplyService.java`](../BE/src/main/java/com/blueai/rag/chat/service/BilingualReplyService.java) | Đảm bảo ngôn ngữ phản hồi nhất quán theo chính sách ngôn ngữ (`ReplyLanguagePolicy`, `OutputLanguageAssessment`) và bảo toàn facts/số liệu. |
| [`RagCompletionClient.java`](../BE/src/main/java/com/blueai/rag/chat/service/RagCompletionClient.java) | HTTP client từ Spring Boot gọi sang endpoint completion của Python FastAPI `rag-ai`. |

---

### E. Tác vụ AI bất đồng bộ & Tích hợp (`BE/src/main/java/com/blueai/ai/task/service/`)

Quản lý các tác vụ AI chạy theo ledger (`ai_task`) cho kênh tích hợp và bot đã phát hành:

| File | Vai trò |
| --- | --- |
| [`AiTaskService.java`](../BE/src/main/java/com/blueai/ai/task/service/AiTaskService.java) | Điểm vào tạo/theo dõi tác vụ AI, kiểm tra idempotency và điều phối vòng đời task. |
| [`AiTaskPayloadParser.java`](../BE/src/main/java/com/blueai/ai/task/service/AiTaskPayloadParser.java) | Phân tích và validate payload JSON của từng loại tác vụ AI. |
| [`AiTaskExecutionRunner.java`](../BE/src/main/java/com/blueai/ai/task/service/AiTaskExecutionRunner.java) | Thực thi tác vụ AI (retrieval + completion + cập nhật kết quả vào ledger). |
| [`AiTaskRecoveryService.java`](../BE/src/main/java/com/blueai/ai/task/service/AiTaskRecoveryService.java) | Thu hồi/phục hồi các tác vụ bị treo hoặc lỗi giữa chừng để đảm bảo tính nhất quán. |

---

### F. Quản trị Bot Studio & Runtime Widget (`BE/src/main/java/com/blueai/studio/service/`)

Tách riêng phần **chỉnh sửa/phát hành bot** với phần **chạy runtime cho widget/preview**:

| File | Vai trò |
| --- | --- |
| [`BotStudioService.java`](../BE/src/main/java/com/blueai/studio/service/BotStudioService.java) | Quản lý CRUD bot, tạo từ template, lưu cấu hình theo `expectedRevision`, preview và publish release. |
| [`BotStudioStarterTemplates.java`](../BE/src/main/java/com/blueai/studio/service/BotStudioStarterTemplates.java) | Khởi tạo dữ liệu mẫu ban đầu khi tạo bot mới từ template. |
| [`BotStudioSnapshotMapper.java`](../BE/src/main/java/com/blueai/studio/service/BotStudioSnapshotMapper.java) | Chuyển đổi giữa entity cấu hình Studio và immutable `BotSnapshot` khi publish/preview. |
| [`BotStudioConfigurationManager.java`](../BE/src/main/java/com/blueai/studio/service/BotStudioConfigurationManager.java) | Validate và ghi nhận thay đổi Intent, Entity, EntityValue và DialogNode vào DB. |
| [`BotRuntimeService.java`](../BE/src/main/java/com/blueai/studio/service/BotRuntimeService.java) | Xử lý phiên chat public của widget: tạo session theo `publicKey`, kiểm tra quota/idempotency/lock qua Redis và trả lời. |
| [`DialogRuntimeService.java`](../BE/src/main/java/com/blueai/studio/service/DialogRuntimeService.java) | Bộ máy khớp Intent/Entity, điều hướng node Dialog, hỏi slot còn thiếu và quyết định khi nào chuyển sang RAG/fallback. |

---

### G. Service Python FastAPI RAG (`feature-rag-chatbot/rag-chatbot/app/`)

Service chạy độc lập ở container `rag-ai` (cổng nội bộ `8000`):

| Đường dẫn | Vai trò |
| --- | --- |
| [`app/main.py`](../feature-rag-chatbot/rag-chatbot/app/main.py) | Composition root của FastAPI: khởi tạo `app`, gắn 4 router (`health`, `documents`, `retrieval`, `completion`) và quản lý lifecycle của worker nền. |
| [`app/controllers/`](../feature-rag-chatbot/rag-chatbot/app/controllers/) | HTTP endpoints: `health.py` (`/health`, `/ready`, `/readiness`), `documents.py`, `retrieval.py`, `completion.py`. |
| [`app/services/`](../feature-rag-chatbot/rag-chatbot/app/services/) | Nghiệp vụ cốt lõi: `completion.py` (gọi Gemini chat + failover model + đo token usage), `retrieval.py` (tìm đoạn liên quan), `document_parser.py` (đọc PDF/DOCX/CSV/TXT/MD), `embedding_usage.py`, `provider_error.py`, `runtime.py`. |
| [`app/repositories/`](../feature-rag-chatbot/rag-chatbot/app/repositories/) | Lưu trữ vector: `faiss_repository.py` (quản lý FAISS index thread-safe, chunking, embedding và thay thế tài liệu) và `knowledge_base.py`. |
| [`app/workers/ingestion.py`](../feature-rag-chatbot/rag-chatbot/app/workers/ingestion.py) | Worker nền poll tài liệu mới từ Spring Boot (`X-Worker-Key`), nạp vào FAISS và callback cập nhật trạng thái `READY` / lỗi. |
| `app/core/`, `app/models/`, `app/prompts/` | Cấu hình env & security (`config.py`, `security.py`), Pydantic schemas (`schemas.py`) và prompt chuẩn (`knowledge_base.py`). |

---

## 3. Gợi ý thứ tự đọc nhanh khi cần sửa một luồng

1. **Sửa giao diện hoặc payload gọi API từ FE:** bắt đầu ở `FE/src/api/blueAiApi.ts` + domain file tương ứng (`conversationsApi.ts`, `studioApi.ts`...) rồi đối chiếu Controller tương ứng trong `BE/src/main/java/com/blueai/`.
2. **Sửa hành vi trả lời chat nội bộ:** đọc `RagChatService.java` → `RagChatDialogCoordinator.java` → `ProductAdvisor.java` (nếu là câu hỏi sản phẩm) → `RagChatReplyBuilder.java`.
3. **Sửa cây Dialog / Bot Studio:** FE xem `ChatbotStudio.tsx` + `DialogEditor.tsx`; BE xem `BotStudioService.java` → `DialogRuntimeService.java` → `BotRuntimeService.java`.
4. **Sửa ingestion tài liệu, chunking, FAISS hoặc gọi Gemini:** đọc thẳng trong `feature-rag-chatbot/rag-chatbot/app/main.py` → `workers/ingestion.py` → `repositories/faiss_repository.py` → `services/completion.py`.
