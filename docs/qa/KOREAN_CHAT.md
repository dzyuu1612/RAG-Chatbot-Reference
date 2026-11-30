# BlueAI — nghiệm thu tiếng Hàn

Phạm vi: tiếng Việt (`vi`), Anh (`en`), Trung giản thể (`zh-CN`) và Hàn (`ko-KR`). API chấp nhận `ko` như bí danh của `ko-KR`. Dùng chung bộ xử lý, kho tài liệu theo quyền truy cập, danh mục sản phẩm và trạng thái hội thoại; không tạo một chatbot hoặc kho tri thức riêng cho mỗi tiếng.

## Quy tắc hội thoại

- Câu tiếng Hàn đủ nghĩa tự chọn tiếng Hàn. `안녕하세요` là lời chào có thể nhận diện.
- `네`, `아니요`, `OK`, tên nước đơn lẻ, `30일`, `10GB`, mã SKU và tên thiết bị là dữ kiện/nhận xét ngắn; giữ ngôn ngữ đã có. Phiên mới chưa xác định dùng mặc định tiếng Việt.
- `한국어로 답변해 주세요`, `Please answer in Korean` và `Trả lời bằng tiếng Hàn` đặt lựa chọn rõ ràng. Lựa chọn này giữ trong phiên cho tới khi khách yêu cầu đổi lại.
- `영어로 답변해 주세요`, `베트남어로 설명해 주세요`, `중국어로 답변해 주세요` chuyển lựa chọn sang tiếng tương ứng. Câu lệnh trong trích dẫn, tài liệu hoặc tin cũ của trợ lý không tự đặt lựa chọn.
- Chuẩn hóa Unicode giữ nguyên âm tiết Hàn; câu được nhập bằng dạng ký tự phân rã vẫn được đọc tương đương.
- Ngôn ngữ của khách không quyết định điểm đến hoặc tiền tệ.

## Tư vấn sản phẩm

Nhận điểm đến bằng tên tiếng Hàn và các hậu tố thông dụng, ví dụ `미국으로`, `일본에서`. Phủ định như `일본 말고 미국`, `일본이 아니라 미국`, `일본 대신 미국` bỏ Nhật khỏi điểm đến bắt buộc. Việc gói còn phủ thêm quốc gia khác không khiến nó bị loại.

Đọc các số lượng có đơn vị rõ ràng: `30일`, `삼십 일`, `두 주`, `일주일`, `열 GB`. `한 달` cần hỏi ngày đi/về hoặc số ngày chính xác. Khoảng `2~3주` và thời hạn có nửa tuần phải làm rõ. Bộ phân tích từ vựng có giới hạn; không tuyên bố hiểu mọi cách nói số và lịch. Cách nói chưa được xác nhận phải hỏi lại.

Ngày đầy đủ dùng ISO hoặc `2026년 12월 1일`. Có thể gửi riêng ngày xuất phát và ngày trở về, kể cả ngược thứ tự tin nhắn. Ngày không hợp lệ, thiếu năm hoặc thứ tự lịch đảo ngược phải được làm rõ. Phân biệt chênh lệch thời gian với số ngày lịch bao gồm hai đầu.

Tổng dung lượng, dung lượng mỗi ngày và không giới hạn là các yêu cầu khác nhau. `총 10GB`, `매일 1GB`, `무제한 데이터` không được tráo đổi. `데이터 조건은 없어요` bỏ bộ lọc dung lượng. Bộ lọc có hiệu lực ngay khi quét danh mục trước giới hạn sáu gói.

Ngân sách thiếu tiền tệ giữ trạng thái chờ. Tin riêng `VND` hoặc `USD` hoàn thành trường đang thiếu. `예산 제한은 없어요` bỏ ngân sách. `20만 원` tương đương số tiền 200000 KRW; không quy đổi sang giá VND/USD khi không có nguồn tỷ giá đã được duyệt. Khi chưa hiểu được cách diễn đạt số tiền, hỏi lại bằng số và mã tiền tệ.

`두 번째 상품` và `첫 번째 상품` dùng SKU trong danh sách vừa gửi; không chọn theo vị trí của danh sách mới được sắp lại. Mọi lựa chọn phải được xác minh lại theo danh mục hiện tại, kể cả khi lịch sử văn bản đã bị rút gọn. Trạng thái bền vững chỉ lưu sở thích và SKU, không lưu giá hoặc khóa bí mật. Chủ đề không liên quan/hỗ trợ riêng và thay đổi ngữ cảnh bản phát hành xóa trạng thái sản phẩm theo cơ chế hiện có.

Tên gói được dựng từ các thuộc tính đã xác minh qua từ điển dùng chung. Giá, SKU, thời hạn, dung lượng và tiền tệ không đi qua mô hình dịch. Ví dụ cách hiển thị: `일본 · 3 GB 총 데이터 · 7 일`. Nhãn dữ liệu gốc, bản đồng bộ và môi trường SANDBOX tiếp tục được ghi đúng; không biến nguồn thử nghiệm thành production. Danh mục hiện đồng bộ theo chu kỳ 15 phút, giới hạn độ cũ 30 phút; đây không phải truy vấn đối tác theo từng tin nhắn.

Không có gói đủ 31 ngày phải được giải thích bằng kết quả đã kiểm chứng, có thể hỏi khách có muốn xem lựa chọn ngắn hơn. Không tự khẳng định có thể gia hạn, nạp thêm hay ghép gói. Sự cố API/dữ liệu quá hạn phải phân biệt với việc chưa tìm thấy gói phù hợp.

## RAG và Dialog

RAG truy xuất câu hỏi gốc và dùng các tài liệu được phiên cho phép. Dùng bộ embedding và chỉ mục hiện tại; phải nghiệm thu truy xuất Hàn → tài liệu Việt thực tế trước khi phát hành. Đánh giá đúng ngôn ngữ không chứng minh nội dung đúng nghiệp vụ; cần kiểm tra tài liệu và câu trả lời riêng.

Trong **BlueAI Custom → Luồng hội thoại → Bản dịch câu trả lời → Tiếng Hàn**, điền nội dung trả lời, câu hỏi bổ sung và lời đáp khi chưa rõ. Giữ nguyên biến `{{country}}`, `{{location}}` và các biến của bản gốc. Bản dịch được lưu trong từ điển `translations` hiện có, sau đó lưu nháp và phát hành. Nội dung đã phát hành không tự áp dụng cho phiên cũ gắn với bản phát hành trước đó.

Bổ sung câu mẫu tiếng Hàn cho intent và từ đồng nghĩa cho entity của từng kịch bản muốn dùng. Ví dụ `요금제 문의`, `여행 상품 문의`; entity chuẩn `Japan` có từ đồng nghĩa `일본`, được nhận ở câu trả lời ngắn `일본으로`. Việc bật ngôn ngữ không tự dịch hoặc biên soạn lại toàn bộ kịch bản riêng của doanh nghiệp.

Core tắt: dùng bản Hàn đã cấu hình hoặc lời hướng dẫn hỗ trợ tiếng Hàn an toàn; không tự gọi AI. Core bật: bản dịch tự động dùng client có đo token, kiểm tra SKU/APN/số liệu/tiền tệ/đơn vị và giá trị entity. Chào hỏi đứng đầu một câu hỏi nghiệp vụ không được chiếm intent. Câu hỏi kiến thức mới thoát khỏi tác vụ đang chờ để không mắc kẹt trong Dialog.

Lượt đầu của **Thử BlueAI** dùng cùng đường xử lý ngôn ngữ và quyền truy cập với các lượt sau, kể cả khi không gửi lịch sử hoặc conversationId. Không còn đường tắt bỏ qua bản dịch.

RAG sinh một lần; chỉ khi xác định chắc chắn văn xuôi sai ngôn ngữ mới sửa tối đa một lần. Trường hợp không chắc chắn không tự kích hoạt một cuộc gọi AI khác. Tên riêng có căn cứ và thuật ngữ kỹ thuật không được tính như câu hướng dẫn sai tiếng. Lỗi sinh/dịch thất bại, thiếu căn cứ và giới hạn sử dụng có thông báo Hàn riêng. Giữ nguyên mã HTTP, mã lỗi tích hợp và `Retry-After` khi áp dụng; không đưa mã lỗi thô hay trích dẫn nội bộ vào câu trả lời khách.

## Kịch bản demo

1. `안녕하세요. 미국 여행용 eSIM을 찾고 있어요.` — hỏi thông tin cần thiết bằng tiếng Hàn.
2. `한 달 동안 사용할 거예요.` — làm rõ ngày hoặc số ngày.
3. `31일이고, 총 데이터는 최소 10GB가 필요해요.` — kiểm tra đúng 31 ngày và tổng 10GB; giải thích nếu chưa xác minh được gói đủ thời hạn.
4. `그럼 30일로 찾아 주세요.` — giữ Mỹ và dung lượng, tìm lại.
5. `두 번째 상품을 자세히 알려 주세요.` — đúng SKU đã hiển thị, xác minh lại giá.
6. `iPhone에서 어떻게 설치하나요?` — chuyển sang tài liệu hỗ trợ được phép, không báo giá từ KB.
7. `Please continue in English.` — đổi sang tiếng Anh.

Đối chiếu kết quả với dữ liệu tại thời điểm kiểm thử; không cố định một mức giá hoặc khẳng định không có gói 31 ngày nếu danh mục thay đổi.

## Kiểm thử và phát hành

- Unit/regression: `KoreanLanguageSupportTest`, `KoreanProductConversationTest` và các bộ Việt–Anh–Trung hiện có. Kiểm tra máy chủ đặt locale mặc định khác ngôn ngữ khách.
- HTTP/runtime/persistence: `KoreanChatIntegrationTest` dùng Spring, H2 và phản hồi nhà cung cấp kiểm soát. CI chạy thêm trên MySQL 8.4 cùng bộ Trung/legacy widget. Các thử nghiệm giả lập này không thay thế Gemini/embedding thật.
- UI: `DialogTranslationsEditor.test.tsx` kiểm tra thêm/sửa/xóa từng trường Hàn, giữ nguyên các tiếng khác; `chatInputIme.test.tsx` kiểm tra xác nhận bàn phím Hàn không gửi sớm trên ba ô chat.
- API thật: thử cả chat có đăng nhập, preview, widget đã phát hành và API tích hợp; tách bằng chứng trả lời đúng khỏi phát lại idempotent. Tôn trọng rate limit, không hạ bảo vệ production để chạy test.
- Tình huống lỗi có kiểm soát: API lỗi, danh mục cũ, sai ngôn ngữ, token/quota, dữ liệu thiếu và không có gói phù hợp. Kiểm tra ẩn S1/S2, tên tài liệu và bí mật, bao gồm sao chép/xuất và phản hồi public.
- Chrome: nhập tiếng Hàn, chọn bản dịch bằng bàn phím, kích thước máy tính/tablet/điện thoại, sáng/tối, văn bản dài và phóng to. Nêu rõ nếu chỉ kiểm tra sự kiện IME mô phỏng, chưa xác nhận bằng bộ gõ Hàn của hệ điều hành.
- Chỉ triển khai khi bộ bắt buộc và CI của đúng commit đạt; giữ bản sao lưu mã hóa, ảnh cũ và bằng chứng tương thích trước khi đổi phiên bản. Sau đó kiểm tra lại HTTPS chính thức.

Không có migration mới: tiếp tục V18 và JSON phiên hiện có. Biến `APP_CHAT_KOREAN_ENABLED=false` tắt nhận diện/đầu ra Hàn mới; phiên mang mã Hàn được đọc theo cơ chế mặc định tương thích. Đây là công tắc vận hành phía máy chủ, không phải lựa chọn của khách.

API `POST /api/v1/ai/tasks/chat` dùng cùng bộ xử lý. Kiểm tra `userId`, `conversationId`, `channel`, `messageId` và phát lại tin theo đúng hợp đồng hiện tại. Không can thiệp mã nguồn, token, webhook hay cấu hình gateway Telegram của nhóm tích hợp. Test API với `channel=telegram` được ghi là test API, không ghi thành nghiệm thu ứng dụng Telegram thật. Độ tự nhiên của tiếng Hàn nên có người biết tiếng Hàn rà thêm.
