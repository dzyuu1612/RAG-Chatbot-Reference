# Cẩm Nang Kiểm Thử Môi Trường QA & Sandbox Đối Tác (QA Tester Playbook)

Tài liệu này hướng dẫn đội ngũ **QA / Tester** vận hành môi trường kiểm thử độc lập **`blueai-qa`** chỉ với một câu lệnh PowerShell, đồng thời cung cấp bộ kịch bản kiểm thử chuẩn (**TC-01 .. TC-08**) bao phủ toàn bộ các tính năng nghiệp vụ và chốt chặn bảo mật P0 của nền tảng **BlueAI**.

---

## 1. Kiến Trúc Môi Trường Kiểm Thử Độc Lập (`blueai-qa`)

Môi trường QA chạy trên project Docker Compose riêng biệt (`name: blueai-qa`) với bộ ổ đĩa dữ liệu hoàn toàn tách rời (`blueai-qa-mysql`, `blueai-qa-redis`, `blueai-qa-rag-index`, `blueai-qa-documents`), **tuyệt đối không chạm vào dữ liệu Local Dev hay Production**.

```mermaid
flowchart LR
    Tester["Trình duyệt QA Tester"]
    Edge["Frontend Nginx Edge<br/>http://localhost:8088"]
    Sandbox["Partner Website & QA Workbench<br/>http://localhost:8090<br/>(Nội bộ Docker: http://qa-sandbox:9090)"]
    Auth["Spring Boot auth-api:8080<br/>(SPRING_PROFILES_ACTIVE=qa)"]
    Rag["Python rag-ai:8000<br/>(APP_ENV=qa, WEB_CONCURRENCY=1)"]
    Redis["Redis 7.4 (--requirepass + AOF)"]
    MySQL["MySQL 8.4 (blueai_qa)"]

    Tester -->|"Quản trị Studio & Customer Hub"| Edge
    Tester -->|"Giả lập Website Đối tác (Cross-Origin)"| Sandbox
    Sandbox -->|"Nhúng widget.js & customer-embed.js"| Edge
    Sandbox -->|"Server-to-Server CRM Webhook & Mint vtok1.*"| Auth
    Edge -->|"Reverse Proxy + Rate Limit + Security Headers"| Auth
    Auth -->|"SSRF-Safe GET /api/v1/context"| Sandbox
    Auth --> MySQL
    Auth --> Redis
    Auth --> Rag
```

### Bảng Địa Chỉ & Thông Tin Truy Cập Mặc Định

| Thành phần | Địa chỉ truy cập | Ghi chú dành cho Tester |
| :--- | :--- | :--- |
| **BlueAI QA Portal (Nginx Edge)** | `http://localhost:8088` | Giao diện Quản trị viên, Bot Studio, Kho tài liệu RAG & Customer Hub |
| **Partner Website & QA Workbench** | `http://localhost:8090` | Trang đối tác giả lập khác miền (`Origin: http://localhost:8090`) |
| **Mock HubCore URL (nhập trong Studio)** | `http://qa-sandbox:9090` | Dùng cho tính năng kết nối HubCore nội bộ Docker |
| **Mock HubCore Endpoint** | `/api/v1/context` hoặc `/esim/packages` | Trả về gói cước eSIM, chính sách & VIP kèm trường nhạy cảm |
| **Mock HubCore Header & API Key** | `X-Api-Key`: `hc_qa_secret_key_2026` | Cũng hỗ trợ `Authorization: Bearer ...` hoặc `apiKey` |
| **Tài khoản QA Admin khởi tạo** | `qa-admin@blueai.vn` | Mật khẩu ngẫu nhiên in ra màn hình khi chạy `.\scripts\qa-up.ps1` (lưu tại `BE/.env.qa`) |

---

## 2. Khởi Động, Kiểm Tra Nhanh & Dừng Môi Trường

Mở **Windows PowerShell** tại thư mục gốc của dự án và chạy các lệnh sau:

### 2.1. Khởi động trọn gói môi trường QA
```powershell
.\scripts\qa-up.ps1
```
- Lệnh tự động sinh tệp `BE/.env.qa` với mật khẩu & khóa ký ngẫu nhiên chuẩn mật mã (CSPRNG) nếu chưa có.
- Tự động kế thừa `GOOGLE_API_KEY` từ biến môi trường hoặc tệp `feature-rag-chatbot/rag-chatbot/.env` (nếu có) mà **không bao giờ in lộ khóa API ra màn hình**.
- Tự động build, khởi chạy 6 container và chờ toàn bộ `healthcheck` đạt trạng thái `healthy` trước khi in thông tin đăng nhập.

### 2.2. Chạy kịch bản Smoke Test tự động (8 bước E2E)
```powershell
.\scripts\qa-smoke-test.ps1
```
- Tự động kiểm tra toàn diện: CSP & Security Headers, chặn `/actuator` & `/api/v1/internal`, đăng nhập Admin, lọc trường nhạy cảm HubCore, tạo khóa tích hợp, đẩy khách hàng CRM, ký `vtok1.*`, từ chối `bai_cust_*` trên `/profile`, và kích hoạt Rate Limit `429`.

### 2.3. Dừng môi trường hoặc làm sạch dữ liệu QA
```powershell
# Dừng container nhưng giữ lại dữ liệu đã test để hôm sau kiểm thử tiếp:
.\scripts\qa-down.ps1

# Dừng và XÓA SẠCH toàn bộ dữ liệu QA (reset về trạng thái mới tinh):
.\scripts\qa-down.ps1 -ResetVolumes
```

---

## 3. Danh Mục Kịch Bản Kiểm Thử Chi Tiết (TC-01 .. TC-08)

### TC-01 — Kiểm tra CSP Không Lỗi Inline Script (`theme-init.js`) & Edge Security Headers
- **Mục tiêu**: Xác minh trang quản trị thực thi giao diện Sáng/Tối mượt mà mà không dùng inline `<script>` và không phát sinh bất kỳ lỗi vi phạm Content-Security-Policy (CSP) nào.
- **Các bước thực hiện**:
  1. Mở trình duyệt tại `http://localhost:8088`, nhấn `F12` mở **DevTools** &rarr; tab **Console** và tab **Network**.
  2. Tải lại trang (`Ctrl + R`) và bấm chuyển đổi giao diện Sáng / Tối, sau đó tải lại trang lần nữa.
  3. Trong tab **Network**, bấm vào tài liệu đầu tiên (`localhost:8088` hoặc `index.html`) và kiểm tra phần **Response Headers**.
- **Kết quả kỳ vọng**:
  - Tab **Console** **không có bất kỳ cảnh báo/lỗi `Refused to execute inline script`** nào.
  - Tệp `/theme-init.js` trả về mã `200 OK`, giữ đúng chế độ Sáng/Tối ngay từ khung hình đầu tiên.
  - Đầy đủ các header bảo mật tại tầng Nginx Edge:
    - `Content-Security-Policy`: chứa `script-src 'self'` và `frame-ancestors 'none'` (không chứa `'unsafe-inline'` trong `script-src`).
    - `X-Content-Type-Options: nosniff`
    - `X-Frame-Options: DENY`
    - `Referrer-Policy: no-referrer`
    - `Permissions-Policy: accelerometer=(), camera=(), geolocation=(), ...`
    - `Cross-Origin-Opener-Policy: same-origin`

---

### TC-02 — Đăng nhập Quản trị QA, Cookie Phiên `HttpOnly` & Cô lập Đường dẫn Nội bộ
- **Mục tiêu**: Xác minh xác thực trình duyệt an toàn trên profile `qa` và đảm bảo các API quản trị hệ thống/worker nội bộ bị chặn hoàn toàn từ Internet.
- **Các bước thực hiện**:
  1. Truy cập trực tiếp `http://localhost:8088/actuator/health` và `http://localhost:8088/api/v1/internal/documents/claim` trên trình duyệt.
  2. Quay lại `http://localhost:8088`, đăng nhập bằng email `qa-admin@blueai.vn` và mật khẩu hiển thị từ lệnh `qa-up.ps1`.
  3. Mở **DevTools** &rarr; **Application** &rarr; **Cookies** &rarr; `http://localhost:8088`.
- **Kết quả kỳ vọng**:
  - Cả `/actuator/health` lẫn `/api/v1/internal/...` đều bị Nginx chặn ngay tại biên với mã **`404 Not Found`**.
  - Đăng nhập thành công vào không gian làm việc BlueAI.
  - Cookie `blueai_refresh` có cờ **`HttpOnly = true`**, **`SameSite = Strict`**, và không bị lộ trong `localStorage`.

---

### TC-03 — Kết nối Mock HubCore & Kiểm thử Quản trị Lọc Dữ liệu Nhạy cảm (Data Governance)
- **Mục tiêu**: Xác minh BlueAI kết nối được tới Mock HubCore nội bộ (`http://qa-sandbox:9090`), tự động loại bỏ khóa nhạy cảm mặc định (`apiKey`) và lọc chính xác `blockedFields` / `allowedFields`.
- **Các bước thực hiện**:
  1. Tại `http://localhost:8088`, mở **Bot Studio**, chọn một Bot (hoặc tạo Bot mới) &rarr; chuyển sang mục cấu hình **HubCore**.
  2. Nhập thông số kết nối:
     - **HubCore Base URL**: `http://qa-sandbox:9090`
     - **Endpoint Path**: `/api/v1/context` (hoặc `/esim/packages`)
     - **Auth Header**: `X-Api-Key`
     - **API Key**: `hc_qa_secret_key_2026`
     - **Blocked Fields (Trường bị chặn)**: `costPrice, internalMargin, supplierSecret`
  3. Bấm **Kiểm tra & Xem trước dữ liệu (Test Preview)**.
  4. Thử điền thêm **Allowed Fields (Chỉ cho phép)**: `sku, name, country, dataPlan, sellingPriceVnd` rồi bấm **Test Preview** lại.
  5. *(Kiểm thử âm tính)*: Đổi **HubCore Base URL** sang một domain khác (ví dụ `https://evil.example.com`) mà **không nhập lại API Key mới**, bấm **Test Preview**; hoặc nhập sai API Key (`wrong_key`).
- **Kết quả kỳ vọng**:
  - Khi cấu hình đúng: Trạng thái báo **Kết nối thành công (`200`)**, danh sách `strippedFields` ghi nhận đã cắt bỏ `costPrice`, `internalMargin`, `supplierSecret`, `apiKey`, và bảng dữ liệu xem trước **tuyệt đối không xuất hiện giá vốn hay bí mật nhà cung cấp**.
  - Khi giới hạn `allowedFields`: Bản ghi trả về chỉ giữ đúng 5 trường được chỉ định.
  - Khi đổi URL sang host khác mà không cung cấp API Key mới: Hệ thống chặn ngay với lỗi **`400 Bad Request`** (không bao giờ gửi khóa API đã lưu sang máy chủ lạ). Khi nhập sai khóa: trả về **`401`**.

---

### TC-04 — Nhúng Trực tiếp Widget Chat Đa Miền (`localhost:8090` &rarr; `localhost:8088`) & Chống CSS Injection
- **Mục tiêu**: Kiểm thử khách truy cập trên trang đối tác bên ngoài (`http://localhost:8090`) trò chuyện mượt mà với Bot đã xuất bản và không thể tiêm CSS độc hại qua `data-primary-color`.
- **Các bước thực hiện**:
  1. Trong **Bot Studio** (`http://localhost:8088`), bấm **Publish (Xuất bản)** Bot và sao chép mã **`publicKey`** (ví dụ `bot_pub_...`).
  2. Mở Bàn Kiểm Thử Đối Tác tại `http://localhost:8090` &rarr; **Mục 1: Nhúng Trực tiếp Widget Chat**.
  3. Dán `publicKey` vào ô `Bot Public Key`, bấm **"Thử Màu CSS Injection"**, sau đó bấm **"Nhúng & Mở Widget Chat"**.
  4. Gửi tin nhắn hỏi thông tin gói cước / tài liệu trong cửa sổ chat nổi góc phải dưới.
- **Kết quả kỳ vọng**:
  - Cửa sổ chat mở ra bình thường trên miền `http://localhost:8090`, chuỗi màu độc hại bị vô hiệu hóa và tự động quay về màu xanh mặc định `#1e4fd8`.
  - Tin nhắn gửi và nhận phản hồi thành công mà không bị lỗi CORS.

---

### TC-05 — Form Thu Thập Lead (`customer-embed.js` — `data-mode="capture"`) & Kiểm tra `allowedOrigins`
- **Mục tiêu**: Kiểm thử nhúng biểu mẫu thu thập khách hàng tiềm năng bằng `embedPublicKey` công khai và kiểm chứng cơ chế bắt buộc `Origin` hợp lệ.
- **Các bước thực hiện**:
  1. Trên `http://localhost:8088`, vào mục **Khách hàng (Customer Hub)** &rarr; **Tích hợp & API**.
  2. Tạo một khóa tích hợp mới:
     - **Tên khóa**: `QA Partner Key`
     - **Allowed Origins**: `http://localhost:8090`
     - Bật **Cho phép đọc hồ sơ Embed (`allowEmbedRead`)**.
  3. Sao chép cả **Khóa Bí mật `bai_cust_...`** (chỉ hiển thị 1 lần) và **`embedPublicKey`** (`emb_pub_...`).
  4. Sang `http://localhost:8090` &rarr; **Mục 2: Nhúng Form Thu Thập Lead**, dán `embedPublicKey` và bấm **"Nhúng Form Capture Tại Chỗ"**.
  5. Điền Họ tên, Email, Công ty, Nhu cầu tư vấn và bấm **"Gửi thông tin"**.
  6. Quay lại danh sách Khách hàng trên `http://localhost:8088` để đối chiếu.
- **Kết quả kỳ vọng**:
  - Form hiển thị thông báo ghi nhận thành công; khách hàng mới xuất hiện trong Customer Hub với nguồn `CUSTOMER_EMBED`.
  - Trong mã HTML của trang đối tác (`Inspect Element`), **không hề tồn tại khóa `bai_cust_...`**.

---

### TC-06 — Thẻ Hồ Sơ 360° Bảo mật (`data-mode="profile"`) với HMAC Viewer Token (`vtok1.*`)
- **Mục tiêu**: Kiểm chứng bản vá bảo mật trọng yếu P0 (`CRIT-01`): `/profile` chỉ chấp nhận `viewerToken` ngắn hạn (5 phút, ràng buộc đúng 1 khách hàng) và từ chối hoàn toàn khóa gốc `bai_cust_*`.
- **Các bước thực hiện**:
  1. Trên `http://localhost:8090` &rarr; **Mục 3: Giả lập CRM / Webhook**, dán khóa `bai_cust_...` vào ô `X-Customer-Api-Key` và bấm **"Đẩy 1 Khách hàng VIP (Single Webhook)"** để tạo hồ sơ `cust_vip_001`.
  2. Xuống **Mục 4: Thẻ Hồ sơ Bảo mật 360°**, giữ mã `cust_vip_001` và bấm **"Server Mint Viewer Token & Nhúng Hồ Sơ"**.
  3. Quan sát mã token sinh ra (`vtok1....`) và thẻ Hồ sơ Khách hàng 360° hiển thị bên dưới.
  4. Bấm nút đỏ **"Kiểm thử Âm tính: Gửi Raw bai_cust_* (Phải bị chặn)"**.
- **Kết quả kỳ vọng**:
  - Khi dùng `vtok1.*`: Thẻ Hồ sơ 360° tải và hiển thị đầy đủ Họ tên (`Nguyễn Minh Châu`), Email, Công ty, nhãn `#vip-b2b`, và `vipTier: PLATINUM`.
  - Khi gửi khóa gốc `bai_cust_*` vào endpoint `/profile`: Hệ thống **từ chối ngay lập tức với mã HTTP `401` hoặc `403`** (báo xanh `ĐẠT KỲ VỌNG BẢO MẬT` trên màn hình Workbench).

---

### TC-07 — Đồng bộ Lô Khách hàng (Batch CRM) & Phân tầng Độ tin cậy Nguồn Dữ liệu (Source Trust Tiering)
- **Mục tiêu**: Đảm bảo kênh công khai không xác thực (`CUSTOMER_EMBED`, `WIDGET_CHAT`) không thể ghi đè thông tin định danh đã được xác thực từ CRM (`EXTERNAL_API`).
- **Các bước thực hiện**:
  1. Tại **Mục 3** trên `http://localhost:8090`, bấm **"Đẩy Lô 3 Khách hàng B2B (Batch Webhook)"** và kiểm tra cả 3 khách hàng (`cust_vip_001`, `cust_b2b_002`, `cust_b2b_003`) xuất hiện trên BlueAI Portal.
  2. Tại **Mục 2 (Form Capture)** trên `http://localhost:8090`, nhập trùng địa chỉ email `chau.nguyen@viettravel-corp.vn` (của khách VIP `Nguyễn Minh Châu`), nhưng cố tình nhập tên giả mạo là `"Kẻ Giả Mạo"` và số điện thoại giả `"+84000000000"`, rồi bấm **Gửi thông tin**.
  3. Kiểm tra lại hồ sơ của `chau.nguyen@viettravel-corp.vn` trên `http://localhost:8088` (hoặc bấm tải lại Thẻ Hồ sơ 360° ở Mục 4).
- **Kết quả kỳ vọng**:
  - Lịch sử tương tác mới được ghi nhận thêm vào hồ sơ, **nhưng Họ tên gốc (`Nguyễn Minh Châu`), Số điện thoại gốc (`+84901234567`) và `externalId` (`cust_vip_001`) được bảo toàn nguyên vẹn, không bị ghi đè bởi dữ liệu ẩn danh**.

---

### TC-08 — Kiểm thử Chống Flood / Rate Limiting (`429`) & Quản lý Hạn ngạch AI Token Quota
- **Mục tiêu**: Xác minh tầng Nginx Edge và ứng dụng cắt lưu lượng bất thường bằng mã `429 Too Many Requests` kèm JSON chuẩn, đồng thời giám sát hạn ngạch AI Token.
- **Các bước thực hiện**:
  1. Chạy lệnh `.\scripts\qa-smoke-test.ps1` và quan sát bước `[8/8]` bắn luồng burst liên tiếp vào `/api/v1/embed/customers/{embedPublicKey}/collect` (hoặc bấm gửi liên tiếp > 20 lần trong 1 phút).
  2. Trên giao diện quản trị `http://localhost:8088`, kiểm tra bảng hiển thị **AI Token Quota** (5 giờ & hàng tuần) trước và sau khi gửi câu hỏi cho Bot hoặc tải lên tài liệu PDF/DOCX hợp lệ (kích thước tối đa 20MB, độ chồng lấp chunk `chunkOverlap <= chunkSize / 4`).
- **Kết quả kỳ vọng**:
  - Các yêu cầu vượt ngưỡng nhận mã **`429 Too Many Requests`**, trả về JSON `{"code":"RATE_LIMIT_EXCEEDED",...}`, có header `Retry-After: 60` và giữ nguyên CORS + Security Headers.
  - Bộ đếm **AI Token Quota** luôn ở trạng thái kích hoạt (`APP_AI_QUOTA_ENABLED=true`) và đọc số liệu tức thì không gây nghẽn kết nối cơ sở dữ liệu.

---

## 4. Xử Lý Sự Cố Thường Gặp (Troubleshooting)

1. **Lỗi xung đột cổng `8088` hoặc `8090` trên máy Tester**:
   - Mở tệp `BE/.env.qa`, đổi `QA_PORT=18088` và `QA_SANDBOX_PORT=18090` (đồng thời cập nhật cổng tương ứng trong `APP_CORS_ALLOWED_ORIGINS` và `APP_WIDGET_ALLOWED_ORIGINS`), sau đó chạy lại `.\scripts\qa-up.ps1`.
2. **Muốn tạo lại mật khẩu Admin QA mới từ đầu**:
   - Chạy `.\scripts\qa-down.ps1 -ResetVolumes -RemoveEnv` rồi chạy lại `.\scripts\qa-up.ps1`.
3. **Kiểm tra nhật ký (logs) chi tiết của từng dịch vụ khi báo lỗi**:
   ```powershell
   docker compose -f BE/compose.yaml -f BE/compose.qa.yaml --env-file BE/.env.qa logs -f auth-api rag-ai frontend qa-sandbox
   ```
