# Kiến trúc Backend BlueAI (`BE/`)

> Tài liệu hướng dẫn cấu trúc code dành cho team phát triển & bảo trì Backend (`blueai-auth-api`, Java 21 / Spring Boot 3).

---

## 1. Tổng quan: Spring Boot Modular Monolith

Backend không tổ chức kiểu *horizontal MVC toàn cục* (một thư mục `controllers/` chứa mọi module), mà đi theo mô hình **Modular Monolith (Package-by-Feature)** — mỗi miền nghiệp vụ tự đóng gói đầy đủ `controller / config / dto / model / repository / service` riêng:

| Module (`com.blueai.*`) | Vai trò nghiệp vụ chính |
| :--- | :--- |
| `auth` | Đăng nhập, JWT, phân quyền, quản lý user, cấu hình bảo mật & exception toàn cục (`GlobalExceptionHandler`). |
| `studio` | Bot Studio & Public Widget/CEP Runtime (`BotRuntimeController`, `BotRuntimeService`, `WidgetRuntimeSupport`, `DialogRuntimeService`, rate-limiter, metrics). |
| `hubcore` | Kết nối HubCore theo từng bot, mã hóa API key (`HubCoreCipherService`), lọc dữ liệu Data Governance (`HubCoreDataFilterService`), và cung cấp ngữ cảnh runtime cho Studio/Widget/Published API (`HubCoreStudioService`, `HubCoreRuntimeContextService`). |
| `customer` | Customer Data Hub 360 (`CustomerService`), thu thập khách hàng tự động từ runtime (`CustomerRuntimeCaptureFilter`, `CustomerChatCaptureService`), nhúng website bằng HMAC viewer token (`CustomerEmbedViewerTokenService`, `CustomerEmbedController`) và External Ingestion API. |
| `product` | Đồng bộ catalog từ HubCore (`sync/`), chuẩn hóa dữ liệu gói cước (`catalog/`, `model/`) và pipeline tư vấn sản phẩm 3 tầng (`pipeline/tier1..3/`). |
| `rag` | Hỏi đáp RAG (`rag.chat`), quản lý tài liệu (`rag.document`), hội thoại (`rag.conversation`), ngữ cảnh (`rag.context`) và bộ nhớ (`rag.memory`). |
| `ai.task` | Hàng đợi tác vụ AI bất đồng bộ (`AiTask*`, worker/provider/scheduler). |
| `quota` | Kiểm soát hạn mức token AI (`AiTokenQuotaService`). |
| `system` | Kiểm tra sức khỏe hệ thống (`/actuator`, system endpoints). |

### Vị trí cầu nối của Backend trong hạ tầng

1. **HubCore → BE**: `ProductCatalogRefresher` + `BluecomProductClient` (`product/sync/`) đồng bộ danh mục gói eSIM từ HubCore vào PostgreSQL.
2. **BE → Python RAG (`rag-ai`)**: `RagKnowledgeRetriever` gọi endpoint nội bộ của dịch vụ Python để lấy các đoạn tri thức đã index cho Knowledge Base (KB).
3. **CEP / Widget / App UI → BE**: Request từ widget công khai hoặc hệ thống CEP đi qua `BotRuntimeController` → `BotRuntimeService`; request nội bộ từ dashboard đi qua `RagChatController` → `RagChatService`. Cả hai đều chạy qua cùng một nhân điều phối lượt chat (`RagChatTurnPipeline`) và lớp kiểm soát ngôn ngữ/guardrails trước khi trả JSON phản hồi.

---

## 2. Luồng xử lý một lượt chat End-to-End

```mermaid
flowchart TD
    Req["Client / CEP / Widget Request"] --> Ctrl["BotRuntimeController hoặc RagChatController"]
    Ctrl --> Entry["BotRuntimeService / RagChatService"]
    Entry --> Lang["ReplyLanguagePolicy & LocalLanguageDetector"]
    Entry --> Dialog["DialogRuntimeService (Dialog Flow cấu hình trong Studio)"]
    Dialog -->|Chưa chốt hoặc fallback sang AI Core| Turn["RagChatTurnPipeline (Phân nhánh: Cancel / Greeting / Off-topic / Product / KB)"]
    Turn --> Pipe["ProductConsultationPipeline"]
    Pipe --> T1["Tier 1 Deterministic: ProductAdvisor & ProductQueryParser"]
    T1 -->|Cần phân tích ngữ nghĩa sâu| T2["Tier 2 Hybrid: ProductHybridCoordinator & ProductHybridExtractor"]
    T1 -->|Câu hỏi mở cần suy luận catalog| T3["Tier 3 Controlled Tool Calling: ProductCatalogToolAgent"]
    T2 -->|Chưa đủ tự tin| T3
    Turn -->|Câu hỏi chính sách / FAQ| KB["RagKnowledgeRetriever (Gọi Python rag-ai)"]
    T1 --> Reply["RagChatReplyBuilder & RagPromptTemplates"]
    T3 --> Reply
    KB --> Reply
    Reply --> Composer["GroundedReplyComposer (Gọi LLM & chuẩn hóa câu trả lời)"]
    Composer --> Guard["ProductCatalogReplyGuard & CheckoutQuoteText (Chặn bịa SKU/giá)"]
    Guard --> Biling["BilingualReplyService (Đảm bảo đúng ngôn ngữ & thuật ngữ UI)"]
    Biling --> Resp["JSON Response trả về CEP / Widget / UI"]
```

---

## 3. Cấu trúc subpackage mới của `product` & `rag.chat`

### 3.1. `com.blueai.product`

```text
com.blueai.product/
├── controller/   # REST API đồng bộ & tra cứu danh mục sản phẩm (ProductController)
├── config/       # Cấu hình module sản phẩm (ProductProperties)
├── model/        # Entity Product, ProductFacts, ProductConversationState, SalesFlow
├── repository/   # Spring Data JPA (ProductRepository)
├── sync/         # Client gọi HubCore (BluecomProductClient) & job đồng bộ (ProductCatalogRefresher)
├── catalog/      # Tra cứu/lọc công khai & chấm chất lượng dữ liệu (ProductCatalogService, ProductPublicProjection, ProductQuality)
├── locale/       # Nhận diện ý định/số lượng đa ngôn ngữ (ProductLabels + 14 lớp *SalesInput / KoreanNumbers)
└── pipeline/
    ├── ProductConsultationPipeline.java  # Nhạc trưởng gọi tuần tự Tier 1 -> Tier 2 -> Tier 3
    ├── tier1/    # Matching deterministic nhanh (ProductAdvisor, ProductQueryParser, ProductIntentPatterns, ProductCountryMatcher, ...)
    ├── tier2/    # Hybrid extractor LLM + rule (ProductHybridCoordinator, ProductHybridExtractor)
    └── tier3/    # Controlled tool calling (ProductCatalogToolAgent, CatalogToolPrompt, CatalogToolPlanParser)
```

### 3.2. `com.blueai.rag.chat`

```text
com.blueai.rag.chat/
├── RagChatProperties.java   # Cấu hình chat & feature flags (giữ nguyên package để tương thích ai.task)
├── controller/              # RagChatController
├── dto/                     # AskQuestionRequest, RagAnswerResponse, RagSourceResponse, ...
├── guard/                   # Bảo vệ đầu vào & hậu kiểm chống bịa giá/SKU:
│                            #   ChatInputGuard, ProductCatalogReplyGuard, CheckoutQuoteText, NetworkControlAdvice, ProtectedFacts
├── locale/                  # Phát hiện & ép chuẩn ngôn ngữ trả lời:
│   │                        #   BilingualReplyService, LocalLanguageDetector, OutputLanguageAssessment,
│   │                        #   ReplyLanguagePolicy, ReplyLanguages, UiTerminology
│   └── languages/           # 11 lớp hỗ trợ từng ngôn ngữ riêng (ThaiLanguage, ArabicLanguage, KhmerLanguage, ...)
└── service/                 # Điều phối hội thoại & gọi LLM/RAG:
                             #   RagChatService, RagChatTurnPipeline, RagChatReplyBuilder,
                             #   RagKnowledgeRetriever, RagPromptTemplates,
                             #   RagChatDialogCoordinator, GroundedReplyComposer, RagCompletionClient, RagRestClientFactory, LlmChatMessage
```

> **Lưu ý ResourceBundle:** Các file ngôn ngữ tại `BE/src/main/resources/com/blueai/product/labels*.properties`, `BE/src/main/resources/com/blueai/rag/chat/messages*.properties` và `ui_terms*.properties` giữ nguyên đường dẫn `com.blueai.product.labels`, `com.blueai.rag.chat.messages`, `com.blueai.rag.chat.ui_terms` để không làm gãy bất kỳ bộ nạp bundle nào.

### 3.3. `com.blueai.hubcore` & `com.blueai.customer`

Cả hai module `com.blueai.hubcore` và `com.blueai.customer` đều tuân thủ nghiêm ngặt cấu trúc **Modular Monolith** (0 file `.java` ở root package; chỉ dùng 6 subpackage chuẩn):

```text
com.blueai.hubcore/                     com.blueai.customer/
├── config/       # HubCoreProperties   ├── config/       # SecurityConfiguration, CustomerApiKeyAuthFilter, CustomerRuntimeCaptureFilter
├── controller/   # BotHubCoreController├── controller/   # CustomerController, CustomerEmbedController, CustomerExternalIngestionController, CustomerIngestionKeyController
├── dto/          # *ConfigView, *Request/Response
├── model/        # BotHubCoreConfig, HubCoreReleasePolicy | Customer, CustomerInteraction, CustomerIngestionKey, ...
├── repository/   # BotHubCoreConfigRepository             | CustomerRepository, CustomerInteractionRepository, CustomerIngestionKeyRepository
└── service/      # HubCoreStudioService, HubCoreRuntimeContextService, HubCoreClientService, HubCoreDataFilterService, HubCoreCipherService
                  # CustomerService, CustomerChatCaptureService, CustomerAttributeExtractorService, CustomerEmbedService, CustomerEmbedViewerTokenService, ...
```

**Ranh giới import bắt buộc (`ArchitectureGuardTest`):**
- Không đặt file `.java` ở root `com.blueai.hubcore` hoặc `com.blueai.customer`, và không tạo flat MVC package ở root (`com.blueai.{controller,service,model,repository,view}`).
- Không import `*.controller.*` giữa các module khác nhau hoặc từ non-controller/non-exception package.
- `hubcore/**` và `customer/**` không được import `com.blueai.product.*`, `com.blueai.rag.chat.controller.*`, hoặc các orchestrator cấp cao của `rag.chat` (`RagChatService`, `RagChatTurnPipeline`, `RagChatReplyBuilder`, `RagChatDialogCoordinator`).

---

## 4. Bảng tra cứu nhanh (*"Sửa tính năng X thì mở file nào?"*)

| Muốn đọc / sửa tính năng gì? | Mở file / thư mục này |
| :--- | :--- |
| **API Widget & luồng tích hợp CEP** | `studio/controller/BotRuntimeController.java`, `studio/service/BotRuntimeService.java`, `studio/service/WidgetRuntimeSupport.java` |
| **Cấu hình HubCore & Data Governance runtime** | `hubcore/controller/BotHubCoreController.java`, `hubcore/service/HubCoreStudioService.java`, `hubcore/service/HubCoreRuntimeContextService.java`, `hubcore/service/HubCoreDataFilterService.java` |
| **Customer Data Hub, thu thập chat & HMAC embed** | `customer/controller/CustomerController.java`, `customer/controller/CustomerEmbedController.java`, `customer/config/CustomerRuntimeCaptureFilter.java`, `customer/service/CustomerChatCaptureService.java`, `customer/service/CustomerEmbedViewerTokenService.java` |
| **Đồng bộ gói eSIM từ HubCore** | `product/sync/BluecomProductClient.java`, `product/sync/ProductCatalogRefresher.java` |
| **Phân tích câu hỏi khách (quốc gia, số ngày, ngân sách, số lượng)** | `product/pipeline/tier1/ProductQueryParser.java`, `product/pipeline/tier1/ProductIntentPatterns.java`, `product/pipeline/tier1/ProductCountryMatcher.java` |
| **Luồng tư vấn sản phẩm 3 tầng (Tier 1 → 2 → 3)** | `product/pipeline/ProductConsultationPipeline.java` (gọi `tier1/ProductAdvisor`, `tier2/ProductHybridCoordinator`, `tier3/ProductCatalogToolAgent`) |
| **Prompt & phân tích JSON kế hoạch của Tier 3 Tool Calling** | `product/pipeline/tier3/CatalogToolPrompt.java`, `product/pipeline/tier3/CatalogToolPlanParser.java`, `product/pipeline/tier3/ProductCatalogToolAgent.java` |
| **Chặn emoji/gibberish/off-topic hoặc hủy mua** | `rag/chat/guard/ChatInputGuard.java`, `rag/chat/service/RagChatTurnPipeline.java` |
| **Chặn LLM bịa SKU, sai giá checkout hoặc sai tiền tệ** | `rag/chat/guard/ProductCatalogReplyGuard.java`, `rag/chat/guard/CheckoutQuoteText.java` |
| **Truy vấn Python RAG (`rag-ai`) lấy đoạn tri thức KB** | `rag/chat/service/RagKnowledgeRetriever.java` |
| **System Prompt, directive tư vấn sản phẩm & khóa đơn hàng** | `rag/chat/service/RagPromptTemplates.java` |
| **Nhận diện & giữ đúng ngôn ngữ trả lời (14+ ngôn ngữ)** | `rag/chat/locale/ReplyLanguagePolicy.java`, `rag/chat/locale/BilingualReplyService.java`, `rag/chat/locale/languages/` |
