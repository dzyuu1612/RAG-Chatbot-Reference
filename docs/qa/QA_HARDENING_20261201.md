# QA Hardening Phase 1 (2026-12-01)

Tài liệu tổng hợp các bản vá QA Hardening Phase 1 đã merge trên nhánh `codex/qa-hardening-20261201`, hướng dẫn chạy kiểm thử cục bộ trên Windows/Linux, và checklist QA hồi quy thủ công trước release.

---

## 1. Tóm tắt các thay đổi đã merge (`codex/qa-hardening-20261201`)

### 1.1. Backend Privacy, Worker Auth & Runtime Concurrency (`task-101b` — merge `a285b63`, `041d139`, `9f8363b`)

- **Ẩn nguồn tài liệu cho caller `USER` (`sources: []`) & làm sạch text hiển thị:**
  - `RagChatController`, `RagAnswerResponse.withoutDocumentSources()`, `ConversationMessageController`, `ConversationMessageResponse.withoutDocumentSources()`: chỉ caller có quyền `ADMIN` (`ROLE_ADMIN` / `ADMIN`) mới nhận danh sách `sources` và thông tin nguồn tài liệu trong JSON response; caller `USER` nhận `sources: []`.
  - `PublicAnswerText` (`BE/src/main/java/com/blueai/studio/dto/PublicAnswerText.java`): chuẩn hóa và gỡ bỏ inline source markers (`[S1]`, `[S1; S2]`), mục/tiêu đề nguồn tham khảo (`Nguồn tham khảo`, `Sources`, `References`, `参考资料`, `出典`, `참고자료`, v.v.) và dòng tên file tài liệu (`.pdf`, `.docx`, `.md`, `.txt`, `.csv`) khỏi text trả ra Web/Preview/Widget/Messaging.
- **Bảo vệ `X-Worker-Api-Key` trong `ConfiguredAiProviders`:**
  - `ConfiguredAiProviders` (`BE/src/main/java/com/blueai/ai/task/provider/ConfiguredAiProviders.java`): chỉ đính kèm header `X-Worker-Api-Key` khi target URI khớp scheme/host/effective-port của `app.rag.worker-origin` (mặc định `http://127.0.0.1:8000`) và không có `userInfo`, tránh rò rỉ worker key ra endpoint bên ngoài.
- **Đặt DB transaction vào trong `LockHandle` tại `BotRuntimeService`:**
  - `BotRuntimeService` (`BE/src/main/java/com/blueai/studio/service/BotRuntimeService.java`): bỏ `@Transactional` bao ngoài method giữ lock và chuyển các thao tác ghi DB (`inWriteTransaction` qua `TransactionTemplate`) vào bên trong `LockHandle` của `WidgetSessionRequestCoordinator`, bảo đảm lock session chỉ nhả sau khi transaction đã commit.

### 1.2. eSIM Sales Qualification, Budget, Catalog & Cautious Top-up (`task-102b` — merge `4d6d879`, `d7a9483`)

- **Qualification & sửa thời hạn chuyến đi (`ProductAdvisor`, `ProductSalesFlow`, `ProductSelection`):**
  - Xử lý sửa đổi số ngày/thời hạn chuyến đi (duration revision) mà vẫn giữ đúng điểm đến và ràng buộc hiện hành, giữ nguyên `displayedSkus` khi khách chọn theo số thứ tự (ordinal selection) và kiểm tra lại SKU trên snapshot hiện tại.
  - Chuẩn hóa nhận diện acknowledgement/lời cảm ơn ngắn (`ProductSalesFlow.acknowledgement`) để không xóa nhầm ngữ cảnh chuyến đi đang tư vấn.
- **Chuẩn hóa ngân sách & tiền tệ (`ProductBudgetInput`, `ProductCatalogService`):**
  - Hỗ trợ các biến thể tiền tệ tiếng Việt (`đ`, `₫`, `dong` -> `VND`) trong `ProductBudgetInput`; `ProductCatalogService.search(...)` kiểm tra `isSellingPriceCurrencyConfirmed()` khi có `budget` hoặc `currency`, và lọc theo `currencyCode` truyền vào thay vì hard-code `"VND"`.
  - Mở rộng regex trích xuất tốc độ mạng (`2G`–`5G`) trong `ProductCatalogService` và siết kiểm tra xung đột tên vs trường dữ liệu (`DAILY_MARKER`, `TOTAL_MARKER`, dung lượng/thời hạn) trong `ProductQuality`.
- **Chính sách `supportTopUpType` thận trọng:**
  - Trong `ProductCatalogService`, chỉ gán `topUpSupported = false` khi `supportTopUpType == 1`; mọi giá trị khác (`2`, thiếu hoặc không rõ) giữ `null` (chưa xác nhận).
  - Trong `ProductAdvisor`, khi khách yêu cầu gói hỗ trợ nạp thêm (`topUpRequired == true`) mà không có gói nào xác nhận hỗ trợ nhưng snapshot hợp lệ có gói trạng thái chưa xác nhận (`topUpSupported() == null`), trả về `Status.NEEDS_DETAILS` kèm `Detail.TOPUP_UNCONFIRMED` (câu trả lời thận trọng, không khẳng định gói có nạp thêm được).

### 1.3. RAG Failover, Dialog `SAFE_FALLBACK` & CJK/Multilingual Quality (`task-103b` — merge `58d52e0`, `4b28cf9`)

- **Python RAG completion failover & retrieval guards:**
  - `feature-rag-chatbot/rag-chatbot/app/services/completion.py`: cho phép failover sang fallback model trong `_chat_models()` khi gặp lỗi tạm thời ngay cả khi request có `operation_id`, ngoại trừ lỗi ambiguous timeout (`_is_ambiguous_timeout`) để tránh chạy trùng thao tác khi không chắc trạng thái timeout.
  - `feature-rag-chatbot/rag-chatbot/app/services/retrieval.py`: trả sớm `[]` khi FAISS index rỗng (`ntotal == 0`), tách `_collect_visible_matches` kiểm tra quyền sở hữu (`USER_DOCUMENT` theo `owner_id`), `allowed_document_ids`, ngưỡng `minimum_relevance` và chống trùng chunk.
- **Dialog `REPLY_TRANSLATION_FAILED` -> `SAFE_FALLBACK` (`BilingualReplyService`):**
  - `BilingualReplyService.dialogReply(...)`: khi `localize(...)` ném `ApiException` với code `REPLY_TRANSLATION_FAILED`, ghi log cảnh báo và trả về `GroundedReplyComposer.safeFallback(language)` với `AnswerStatus.SAFE_FALLBACK` và `fallback = true`, đồng thời giữ nguyên `PreviewContext` (bảo toàn `matchedNode`, `pendingEntity`, bước Dialog và `language`). Các lỗi khác (bao gồm `429` / `Retry-After`) tiếp tục được propagate bình thường.
- **CJK Context, Grounding & Terminology:**
  - `ContextRelevanceRanker`: bổ sung `NFKC`/`NFC` normalization, tách CJK bigrams & Latin subtokens, bổ sung từ khóa truy vấn/ngữ cảnh cho tiếng Nhật (`ja-JP`), Hàn (`ko-KR`), Trung (`zh-CN`), và dùng substring match cho cụm CJK.
  - `GroundedReplyComposer`, `OutputLanguageAssessment`, `ReplyLanguagePolicy`, `UiTerminology`: cho phép sắp xếp lại placeholder theo ngữ pháp ngôn ngữ đích nhưng vẫn kiểm tra đủ chỉ số `0..n-1` không trùng lặp; kiểm tra `hasTargetScript` theo ngôn ngữ đích; sửa tách câu dấu chấm `。` trong `OutputLanguageAssessment` cho tiếng Nhật; bổ sung từ vựng câu ngắn/địa danh cho tiếng Trung & thuật ngữ thiết bị tiếng Anh trong `ReplyLanguagePolicy`; gỡ chú thích thuật ngữ UI trùng lặp trong ngoặc đơn qua `UiTerminology`.

### 1.4. Frontend Source Hiding, Widget `410`/`429`, Nginx CORS, Studio & Composer (`task-104` — merge `789010c`, `1a5c7c1`)

- **Ẩn nguồn/tên file ở FE (`FE/src/components/chat/answerText.ts`):**
  - `withoutDocumentSources`: mở rộng nhận diện tiêu đề nguồn đa ngôn ngữ (bao gồm `出典`, `참고자료`), bullet `•`, và các dòng tên file `.pdf`/`.docx`/`.md`/`.txt`/`.csv` còn sót sau khi BE đã strip `[S#]`.
- **Widget `410`/`429` & IME guard (`FE/public/widget.js`):**
  - Thêm guard `50ms` sau `compositionend` tránh submit nhầm phím `Enter` trên Safari/WebKit IME.
  - Khi gửi tin nhắn bị `401` hoặc `410`, tự reset session và mở lại session mới một lần (`openSession(false)`), giữ nguyên `draft` trong ô nhập nếu gửi thất bại; đọc `Retry-After` chuẩn hóa cho `429`.
- **Nginx `429` JSON + CORS (`FE/nginx.conf`):**
  - Định tuyến `limit_req_status 429` và `limit_conn_status 429` sang `@widget_rate_limited`, trả JSON `429` (`RATE_LIMIT_EXCEEDED`) kèm `Retry-After: 60`, security headers và CORS headers (`Access-Control-Allow-Origin *`, `Access-Control-Expose-Headers "Retry-After"`).
- **Studio save order & dirty activate guard (`FE/src/components/studio/ChatbotStudio.tsx`):**
  - Lưu cấu hình bot (`saveStudioBotConfiguration`) trước rồi mới gọi `saveStudioApiKeySettings` (đồng bộ `draftRevision` nếu bước sau lỗi để tránh lệch revision); khi lỗi `WIDGET_DOCUMENT_UNAVAILABLE`, tự chuyển về tab `"blueai"` và làm mới `documentsVersion` với thông báo hướng dẫn rõ ràng.
  - Chặn `activate` khi `isDirty === true`, yêu cầu bấm `"Phát hành"` trước khi áp dụng cho Hỏi BlueAI.
- **Preview & Composer UX (`TryItOutPanel.tsx`, `Composer.tsx`):**
  - `TryItOutPanel.tsx`: lọc history rỗng trước khi gửi preview, tránh hiển thị banner lỗi `429` trùng lặp khi `QuotaIndicator` đang chặn.
  - `Composer.tsx`: bấm `Escape` khi menu slash command đang mở sẽ đóng menu; bấm `Enter` khi menu đang mở sẽ chọn lệnh khớp đầu tiên và giữ focus trên textarea thay vì gửi tin ngay.

### 1.5. CI MySQL Coverage & Docs (`task-105b`)

- `.github/workflows/verify.yml`: bổ sung `JapaneseChatIntegrationTest` và `SalesAdviceIntegrationTest` vào lệnh test MySQL 8.4 cùng `ChineseChatIntegrationTest,KoreanChatIntegrationTest,WidgetRagDialogIntegrationTest`.
- `BE/PRODUCTION_DEPLOYMENT.md`: cập nhật tham chiếu Flyway schema từ V9/V14 lên latest **V18** (`V18__product_catalog.sql`).
- `docs/qa/QA_HARDENING_20261201.md`: tài liệu này.

---

## 2. Lệnh kiểm thử cục bộ chính xác (Local Verification Commands)

### 2.1. Backend (Java 21 / Maven trên Windows)

> **Lưu ý môi trường Windows:**
> - Repo nằm dưới đường dẫn có dấu ngoặc đơn `D:\ThucTap\RAG(BlueComAI)`. Phải dùng JDK 21 cục bộ tại `D:\ThucTap\RAG(BlueComAI)\.tools\jdk21\jdk-21.0.13.0.2+1` và truyền `-DforkCount=0` để tránh Surefire fork lỗi với dấu ngoặc đơn trên Windows.
> - Thư mục `BE/target` có một số file được Git track; sau khi chạy `mvn test`/`verify` cục bộ, khôi phục lại trạng thái sạch bằng `git checkout -- BE/target`.

```powershell
# PowerShell (chạy từ repo root)
$env:JAVA_HOME = 'D:\ThucTap\RAG(BlueComAI)\.tools\jdk21\jdk-21.0.13.0.2+1'
$env:Path = "$env:JAVA_HOME\bin;$env:Path"

Set-Location BE
mvn -B -DforkCount=0 test
# Hoặc chạy đầy đủ verify:
mvn -B -DforkCount=0 verify

# Chạy nhóm test trọng tâm QA Hardening:
mvn -B -DforkCount=0 "-Dtest=PublicAnswerTextTest,UserSourcePrivacyIntegrationTest,ConfiguredAiProvidersTest,BotRuntimeLockCommitTest,ProductSalesQualificationTest,ProductSnapshotIntegrationTest,SalesAdviceSafetyTest,SalesAdviceIntegrationTest,BilingualReplyServiceTest,GroundedReplyComposerTest,OutputLanguageAssessmentTest,ReplyLanguagePolicyTest,PlatformMenuLanguageTest,ContextRelevanceRankerTest,JapaneseChatIntegrationTest,ChineseChatIntegrationTest,KoreanChatIntegrationTest,WidgetRagDialogIntegrationTest" test

# Sau khi chạy xong, khôi phục tracked build artifacts trong BE/target:
Set-Location ..
git checkout -- BE/target
```

### 2.2. Frontend (Node.js 22 / Vitest & Vite Build)

```powershell
Set-Location FE
npm ci
npm test -- --run
npm run build
```

### 2.3. Python RAG Worker (`unittest` với `PYTHONPATH`)

```powershell
# PowerShell (chạy từ repo root hoặc feature-rag-chatbot/rag-chatbot)
$env:PYTHON_DOTENV_DISABLED = '1'
$env:PYTHONPATH = (Resolve-Path '.\feature-rag-chatbot\rag-chatbot').Path
py -3 -m unittest discover -s .\feature-rag-chatbot\rag-chatbot\tests -q
```

### 2.4. Kiểm tra cấu hình Nginx / Compose / Diff (tùy chọn)

```powershell
node BE/ops/test-production-compose.mjs
node BE/ops/test-nginx-ingress.mjs
git diff --check
```

---

## 3. Manual QA Regression Checklist

### 3.1. Ẩn nguồn tài liệu & bảo mật response (`USER` vs `ADMIN`)
- [ ] **Web Chat (`USER`):** Gửi câu hỏi RAG có tài liệu khớp; xác nhận UI bong bóng chat, nút **Copy**, và **Export** đều không hiển thị `[S1]`, không có mục `Nguồn tham khảo` / `Sources` / `参考资料` / `出典` / `참고자료` và không lộ tên file (`.pdf`, `.docx`, `.md`, `.txt`, `.csv`).
- [ ] **JSON API (`USER`):** Kiểm tra Network response của `POST /api/v1/conversations/{id}/ask` và `GET /api/v1/conversations/{id}/messages` với tài khoản `USER`: trường `sources` phải là `[]`, nội dung text không chứa marker/tên file nguồn.
- [ ] **Widget công khai & Preview Studio:** Xác nhận câu trả lời từ widget nhúng và Try-It-Out Preview ẩn toàn bộ `[S#]` và danh sách tên file nguồn.
- [ ] **Tài khoản `ADMIN`:** Xác nhận quyền `ADMIN` vẫn hoạt động theo policy hiện hành mà không làm lộ nguồn sang phiên `USER`.

### 3.2. Tư vấn eSIM đa ngôn ngữ (5 ngôn ngữ: `vi-VN`, `en-US`, `zh-CN`, `ko-KR`, `ja-JP`)
- [ ] **Luồng hỏi tự nhiên 5 ngôn ngữ:** Thử các kịch bản hỏi tư vấn eSIM (điểm đến, số ngày, dung lượng total/daily/unlimited, ngân sách có đơn vị `đ`/`₫`/`dong`/USD/JPY/KRW/CNY) trên Web Chat, Preview và Widget; câu trả lời đúng ngôn ngữ phiên, không lẫn chữ Hán trong tiếng Nhật/Việt/Anh hoặc nhãn UI thừa trong ngoặc.
- [ ] **Sửa thời hạn (Duration revision) & chọn gói theo thứ tự:** Hỏi gói đi 1 nước theo số ngày ban đầu, sau đó sửa lại số ngày (ví dụ 7 ngày -> 15 ngày hoặc chọn ngày đi/về mới) rồi chọn gói theo thứ tự (`gói thứ hai`, `the second option`, `第二款`); bot giữ đúng điểm đến/ràng buộc và đối chiếu lại đúng SKU.
- [ ] **Chính sách `supportTopUpType` thận trọng:**
  - Gói `supportTopUpType = 1`: khẳng định gói **không** hỗ trợ nạp thêm.
  - Gói `supportTopUpType = 2`, thiếu giá trị hoặc không rõ: bot dùng thông điệp **chưa xác nhận** hỗ trợ nạp thêm, không tự suy đoán hoặc khẳng định có/không.

### 3.3. Dialog `SAFE_FALLBACK`, Widget `410`/`429` & Studio/Composer UX
- [ ] **Dialog `SAFE_FALLBACK`:** Khi dịch câu trả lời Dialog gặp `REPLY_TRANSLATION_FAILED`, backend trả `answerStatus = SAFE_FALLBACK` với nội dung an toàn theo ngôn ngữ phiên và vẫn giữ nguyên bước Dialog (`matchedNode` / `pendingEntity`); các lỗi `429` vẫn giữ nguyên HTTP status và header `Retry-After`.
- [ ] **Widget `410` recovery & `429` CORS:**
  - Giả lập session widget hết hạn/bị thu hồi (`410` hoặc `401`): widget tự tạo lại phiên mới âm thầm và gửi lại tin nhắn; nếu thất bại hoàn toàn thì vẫn giữ nguyên text đang gõ trong ô nhập.
  - Kích hoạt rate limit tại Nginx (`429`): response là JSON `RATE_LIMIT_EXCEEDED`, có `Retry-After: 60` và header `Access-Control-Allow-Origin: *` + `Access-Control-Expose-Headers: Retry-After` để trang nhúng đọc được thông báo chờ.
- [ ] **Studio Save/Activate & Tài liệu không khả dụng:**
  - Chỉnh sửa draft và đổi giới hạn API key rồi bấm Lưu: kiểm tra revision không bị lệch nếu bước cập nhật API key gặp lỗi.
  - Thử bấm Áp dụng cho Hỏi BlueAI khi đang có thay đổi chưa phát hành (`isDirty`): hệ thống chặn và yêu cầu **Phát hành** trước.
  - Khi bot gắn tài liệu widget bị lỗi/đã xóa (`WIDGET_DOCUMENT_UNAVAILABLE`): Studio tự chuyển sang tab **BlueAI chính** với hướng dẫn bỏ tài liệu không hợp lệ.
- [ ] **Composer & IME:** Mở menu `/` (slash command), bấm `Escape` để đóng menu; bấm `Enter` để chọn lệnh đầu tiên mà không gửi tin ngay; kiểm tra gõ tiếng Việt/Nhật/Hàn/Trung bằng IME (`compositionend` + `Enter`) trên Chrome/Safari không gửi nhầm tin chưa hoàn tất.

### 3.4. Ghi chú phạm vi & hạng mục chờ Phase 2
- [ ] **Phạm vi kiểm thử Telegram API:** Kiểm thử tích hợp Telegram hiện tại chỉ xác minh tới tầng **BlueAI Backend API** (`POST /api/v1/ai/tasks/chat` với channel/định danh Telegram giả lập); kiểm thử end-to-end trên ứng dụng Telegram thật thuộc phạm vi gateway của đội tích hợp / staging có bot token thật.
- [ ] **Rà soát nguồn KB cho iPhone:** Cần QA nội dung rà soát lại các tài liệu KB hướng dẫn cài đặt eSIM trên **iPhone / iOS** (chỉ mục đường dẫn `Cài đặt > Di động`, `Chuyển vùng dữ liệu`, `Cho phép chuyển đổi dữ liệu di động`) để bảo đảm thông tin gốc trong kho tri thức nhất quán, không chứa bước mâu thuẫn hoặc nhắc tên file nội bộ.
- [ ] **Tiếng Pháp (`fr-FR`) — chờ duyệt Phase 2:** Chưa bật nhận diện và trả lời tiếng Pháp trong Phase 1; việc bổ sung chính sách ngôn ngữ, bản dịch Dialog và bộ kiểm thử `fr-FR` sẽ thực hiện sau khi có phê duyệt Phase 2.
