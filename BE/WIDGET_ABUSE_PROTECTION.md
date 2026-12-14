# Public widget & CEP API: chống spam, khoá phiên và lưu context

Tài liệu này mô tả ranh giới bảo vệ cho các endpoint public widget và Published Bot / CEP chat:

- `POST /api/v1/widget/{publicKey}/sessions`
- `POST /api/v1/runtime/sessions/{sessionId}/messages`
- `POST /api/v1/runtime/sessions/{sessionId}/feedback`
- `POST /api/v1/published/chat` và `POST /api/v1/ai/tasks/chat` (CEP / Published Bot API)

## Nguyên tắc

CORS chỉ giới hạn website mà trình duyệt được phép gọi API; nó không ngăn một
script gọi thẳng API. Vì vậy hệ thống dùng nhiều lớp: WAF/CDN + Nginx ở biên,
per-bot origin & quota (`V22`), rate limit trong application, session token,
idempotency, optimistic/distributed session lock và context ngắn hạn.

## Luồng tạo phiên và kiểm tra Origin theo từng bot (`V22`)

1. Tại `POST /api/v1/widget/{publicKey}/sessions`, `BotRuntimeService` kiểm tra
   rate limit theo IP (`session:{clientKey}`, mặc định `10/phút/IP`).
2. `WidgetOriginValidator` xác thực header `Origin` theo cột `allowed_origins`
   của từng bot trên bảng `studio_bots` (migration `V22__anti_spam_hardening.sql`);
   nếu bot không cấu hình riêng thì fallback về `APP_WIDGET_ALLOWED_ORIGINS`. Origin
   không khớp bị chặn `403 WIDGET_ORIGIN_FORBIDDEN`.
3. Nếu bot cấu hình `widget_rpm` / `widget_rpd`, `WidgetOriginValidator` áp dụng
   thêm rate limit theo phút (`bot-session:{publicKey}`, `bot-msg:{publicKey}`)
   và theo ngày (`bot-session:rpd:{publicKey}`, `bot-msg:rpd:{publicKey}`).

## Luồng một tin nhắn widget

1. `WidgetMessageNormalizer.sanitizeRaw` chuẩn hoá NFKC (giữ dấu câu CJK toàn
   chiều) và loại bỏ ký tự format ẩn (`\p{Cf}`) / control character trước khi
   băm `requestDigest` và xử lý.
2. Trước khi tra phiên/token, backend kiểm tra `message-auth-fail:{clientKey}`
   (tối đa `30/phút/IP`); các lỗi xác thực/tra cứu phiên (`401`/`404`/`410`) sẽ
   tăng bộ đếm này để chặn dò `sessionId`/`X-Widget-Token`.
3. Backend xác thực session token và kiểm tra session chưa hết hạn. Nếu
   `requestId` đã tồn tại với cùng `requestDigest`, backend trả lại response cũ
   ngay (idempotency replay, không tiêu thêm quota hay gọi AI lần nữa).
4. Backend tăng bộ đếm rate limit theo client pseudonymous (`message-client:{clientKey}`)
   và theo session (`message-session:{sessionId}`), cộng thêm giới hạn `widget_rpm`/`widget_rpd` của bot.
5. `WidgetConversationContextStore` đối chiếu `duplicateDigest` (tính từ
   ngôn ngữ + `WidgetMessageNormalizer.canonicalForDuplicate`) với ring-buffer
   tối đa **6** entry còn hạn gần nhất trong session. Sau quá `2` lần replay
   (`duplicateReplayLimit`), backend trả `429 WIDGET_DUPLICATE_MESSAGE`.
6. `WidgetSessionRequestCoordinator` lấy khoá Redis theo session với **TTL 90 giây**
   (`APP_WIDGET_REQUEST_LOCK_TTL`) kèm **daemon watchdog** tự gia hạn định kỳ
   (`RENEW_IF_OWNER`, chu kỳ `max(5s, ttl/3)`) lên tối đa **180 giây**
   (`APP_WIDGET_REQUEST_LOCK_MAX_HOLD`), giải phóng an toàn bằng Lua script kiểm tra
   `ownerToken` (`RELEASE_IF_OWNER`). Song song đó, `BotSession` dùng `@Version`
   optimistic locking (`WIDGET_SESSION_CONFLICT` 409) để ngăn ghi đè trạng thái đồng thời.
7. Request hợp lệ chạy Phase 2 ngoài DB transaction với phạm vi quota tách biệt
   (`AiUsageActor.forPublicWidget`), rồi Phase 3 commit vào MySQL (`studio_bot_sessions`,
   `studio_bot_turns`) và cập nhật ring-buffer vào Redis.

## Bảo vệ endpoint `/feedback`

`POST /api/v1/runtime/sessions/{sessionId}/feedback` được bảo vệ nhiều lớp:

- **Edge (`FE/nginx.conf`)**: `30r/m` (`burst=10`, `limit_conn=10`, `client_max_body_size 32k`).
- **Java (`BotRuntimeService.submitFeedback`)**:
  - Rate limit theo IP: `feedback-client:{clientKey}` tối đa `20/phút/IP` (`APP_WIDGET_MAX_FEEDBACK_PER_CLIENT`).
  - Xác thực `sessionId`, `X-Widget-Token` và `requestId` tồn tại trong phiên.
  - Rate limit theo session: `feedback-session:{sessionId}` tối đa `12/phút/session` (`APP_WIDGET_MAX_FEEDBACK_PER_SESSION`).
  - Chiếm session lock qua `WidgetSessionRequestCoordinator` trước khi commit đánh giá.

## Bảo vệ CEP / Published Bot API (`/api/v1/published/chat`, `/api/v1/ai/tasks/chat`)

- **Edge (`FE/nginx.conf`)**: location riêng `600r/m` (`burst=60`, `limit_conn=60`, `client_max_body_size 128k`).
- **Java (`PublishedBotApiService`)**:
  - Quota theo API key (`requests_per_minute`, mặc định `30/phút/key`).
  - Rate limit theo `userId` trong cùng key: `published-user:{keyId}:{clientKey}` tối đa
    **20/phút/userId** (`APP_WIDGET_MAX_MESSAGES_PER_INTEGRATION_USER`), cô lập user spam
    khỏi các user khác dùng chung key.
  - Rate limit tạo phiên tích hợp mới: `published-session:{keyId}:{clientKey}` tối đa
    `10/phút/userId` (`APP_WIDGET_MAX_SESSION_CREATIONS_PER_INTEGRATION_USER`).
  - Rate limit theo session tích hợp: `15/phút/session` (`APP_WIDGET_MAX_MESSAGES_PER_INTEGRATION_SESSION`)
    cùng ring-buffer chống duplicate tin nhắn free-text.
  - **Session auto-rotation**: khi `studio_bot_sessions.turn_count >= 120` (hoặc session hết hạn / bot đổi `published_release_id`),
    `PublishedBotApiService` tự động tạo phiên mới cho `context_hash` thay vì lỗi `SESSION_TURN_LIMIT`.
  - Cô lập AI token quota theo API key qua `AiUsageActor.forPublishedBotKey`.

## Vì sao không block người dùng đang chưa hiểu

Chỉ **nội dung giống hệt sau chuẩn hoá** (NFKC, bỏ ký tự vô hình `\p{Cf}`, chuẩn hoá
khoảng trắng/chữ thường/dấu câu lặp & cuối câu) trong **6** entry gần nhất của
ring-buffer mới tính là duplicate. Một câu như “giải thích lại”, “cho ví dụ”, hoặc
câu hỏi có thông tin mới luôn đi vào luồng hội thoại bình thường.

## Redis, hành vi fail-closed / fallback và quyền riêng tư

Redis chỉ giữ state tạm thời; Compose không publish cổng Redis. Địa chỉ client
được hash kèm salt `APP_WIDGET_CLIENT_KEY_SALT` trước khi dùng làm rate-limit key.

| Key pattern | TTL | Nội dung |
|---|---:|---|
| `blueai:widget:rate:*` | 1 phút (hoặc 1 ngày với `rpd:`) | Counter IP / session / bot / feedback / CEP user |
| `blueai:widget:context:{sessionId}` | 2 phút mặc định | Ring-buffer tối đa 6 hash + response cache, `clarificationCount` |
| `blueai:widget:lock:session:{sessionId}` | 90 giây (watchdog gia hạn tối đa 180 giây) | Khoá `ownerToken` chống request đồng thời |

`BotSession` trong MySQL có TTL 30 phút (index `idx_studio_session_expires_at` từ `V22`)
và cleanup job tiếp tục xoá session và turn đã hết hạn.

- **`WidgetRateLimiter` (fail-closed khi bật Redis)**: khi `APP_WIDGET_REDIS_ENABLED=true`
  (bắt buộc ở profile `prod`) mà Redis lỗi hoặc không khả dụng, `WidgetRateLimiter`
  **fail-closed** — ghi metric `redis_fallback` và trả **`503 WIDGET_PROTECTION_UNAVAILABLE`**
  để tránh vượt quota/bypass trên nhiều replica. Chế độ đếm in-memory (giới hạn `10.000`
  window) chỉ dùng khi tắt Redis ở môi trường local dev.
- **`WidgetConversationContextStore` & `WidgetSessionRequestCoordinator` (fallback in-memory)**:
  khi Redis tạm gián đoạn, hai thành phần này log cảnh báo một lần, ghi metric
  `redis_fallback` và chuyển sang fallback in-memory cục bộ trên instance hiện tại.

## Cấu hình mặc định

| Biến | Giá trị mặc định | Mục đích |
|---|---:|---|
| `APP_WIDGET_REDIS_ENABLED` | `false` ngoài Compose | Bật Redis shared state (`true` ở prod) |
| `APP_WIDGET_MAX_SESSION_CREATIONS` | 10/phút/IP | Hạn chế tạo hàng loạt session widget |
| `APP_WIDGET_MAX_MESSAGES_PER_CLIENT` | 30/phút/IP | Chặn burst tin nhắn widget từ một client |
| `APP_WIDGET_MAX_MESSAGES_PER_SESSION` | 12/phút/session | Giữ tốc độ chat widget hợp lý |
| `APP_WIDGET_MAX_MESSAGES_PER_SESSION_TOTAL` | 120 | Giới hạn lượt một session widget (CEP auto-rotate) |
| `APP_WIDGET_MAX_FEEDBACK_PER_CLIENT` | 20/phút/IP | Giới hạn gửi `/feedback` theo IP |
| `APP_WIDGET_MAX_FEEDBACK_PER_SESSION` | 12/phút/session | Giới hạn gửi `/feedback` theo session |
| `APP_WIDGET_MAX_AUTH_FAILURES_PER_CLIENT` | 30/phút/IP | Chặn brute-force token/session widget |
| `APP_WIDGET_MAX_MESSAGES_PER_INTEGRATION_USER` | 20/phút/userId | Chặn user spam trên endpoint CEP |
| `APP_WIDGET_MAX_MESSAGES_PER_INTEGRATION_SESSION` | 15/phút/session | Giới hạn tốc độ mỗi phiên CEP |
| `APP_WIDGET_MAX_SESSION_CREATIONS_PER_INTEGRATION_USER` | 10/phút/userId | Hạn chế tạo phiên CEP liên tục |
| `APP_WIDGET_DUPLICATE_REPLAY_LIMIT` | 2 | Số retry nội dung giống hệt được replay |
| `APP_WIDGET_DUPLICATE_WINDOW` | 2m | Cửa sổ phát hiện duplicate (ring-buffer 6 entry) |
| `APP_WIDGET_REQUEST_LOCK_TTL` | 90s | TTL ban đầu của session lock |
| `APP_WIDGET_REQUEST_LOCK_MAX_HOLD` | 180s | Trần gia hạn tối đa bởi lock watchdog |

## Proxy tin cậy, IPv6 `/64`, edge limit và WAF

Mặc định backend dùng `request.getRemoteAddr()` và bỏ qua `X-Forwarded-For` để
không nhận IP giả mạo. `WidgetClientAddressResolver` giữ nguyên IPv4 `/32` và
mask địa chỉ IPv6 về **`/64`** để các địa chỉ SLAAC/privacy xoay vòng trong cùng
allocation `/64` dùng chung rate-limit bucket.

Chỉ khi đồng thời bật `APP_WIDGET_TRUST_FORWARDED_HEADERS=true` và địa chỉ kết
nối trực tiếp nằm trong `APP_WIDGET_TRUSTED_PROXY_CIDRS`, backend mới đọc
`X-Forwarded-For` và duyệt từ **phải sang trái** (rightmost untrusted hop) để lấy
hop đầu tiên không thuộc danh sách proxy tin cậy. Nếu thiếu CIDR hoặc nguồn không
khớp, backend fail-closed và dùng địa chỉ remote trực tiếp.

`FE/nginx.conf` là lớp edge trong stack Compose: nó thay, không append,
`X-Forwarded-For`, rate-limit các endpoint public widget (`20r/m` sessions,
`90r/m` messages, `30r/m` feedback), CEP chat (`600r/m`), document upload (`15r/m`)
trước Java và chặn `/actuator/**` và `/api/v1/internal/**` ra ngoài. Preflight
`OPTIONS` không tiêu quota POST/GET (nhưng bị giới hạn flood riêng `180r/m`).
Khi CDN đứng trước Nginx, cấu hình `real_ip` ở edge chỉ với dải IP CDN chính
thức trước khi ghi header client.

## Metric không chứa dữ liệu người dùng

Metric `blueai.widget.protection.events` dùng hai tag enum cố định `event` và
`scope`, nên không thể vô tình tạo tag từ IP, token, session/request ID hay nội
dung chat. Theo dõi đặc biệt `redis_fallback`, `rate_limited`,
`duplicate_blocked` và `request_in_progress`. `/actuator/metrics` yêu cầu
quyền `ADMIN`; health check vẫn public. Quy trình deploy, alert và test staging
đầy đủ nằm trong [`PRODUCTION_DEPLOYMENT.md`](PRODUCTION_DEPLOYMENT.md).
