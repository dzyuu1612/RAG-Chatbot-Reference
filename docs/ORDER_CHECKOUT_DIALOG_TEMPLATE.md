# Mẫu Dialog Chốt Đơn & Handoff Sang Checkout Trong BlueAI Custom

Tài liệu này hướng dẫn cấu hình luồng **chốt đơn eSIM** trong **BlueAI Custom** (Intent, Entity, Dialog Nodes) sử dụng các biến hệ thống chỉ-để-hiển-thị (**render-only `systemVariables`**) được truyền từ bước tư vấn/chọn gói sản phẩm sang `DialogRuntimeService`.

---

## 1. Hợp đồng biến hệ thống (`systemVariables`)

Khi người dùng đã chọn được 1 gói eSIM cụ thể ở lớp sản phẩm và chuyển sang bước chốt đơn, runtime có thể truyền `systemVariables` vào `DialogRuntimeService.evaluate(..., suggestions, systemVariables)`:

| Biến placeholder | Ý nghĩa | Ví dụ giá trị |
| --- | --- | --- |
| `{{selected_sku}}` | Mã SKU gói đang chọn | `ESIM-JP-7D-10GB` |
| `{{selected_plan_name}}` | Tên hiển thị của gói | `Japan 7 Ngày 10GB` |
| `{{selected_price}}` | Giá gói đã định dạng | `290.000 VND` |
| `{{selected_days}}` | Số ngày sử dụng | `7` |
| `{{selected_data}}` | Dung lượng gói | `10GB` |
| `{{selected_coverage}}` | Vùng phủ sóng | `Nhật Bản` |
| `{{selected_sandbox_note}}` | Ghi chú môi trường sandbox (nếu có) | ` (Đơn hàng sandbox, chưa thu tiền thật)` |

> [!IMPORTANT]
> `systemVariables` là **render-only**:
> - Chỉ được gộp tạm vào bước `render(...)` cho `responseText`, `missingEntityPrompt`, `irrelevantResponseText` (biến hội thoại do người dùng cung cấp trong `PreviewContext.variables()` luôn được ưu tiên nếu trùng tên).
> - **Không** tự thỏa mãn `requiredEntityName`.
> - **Không** ghi vào `recognizedEntities` và **không** lưu vào `PreviewContext.variables()`.

---

## 2. Cấu trúc thành phần cần tạo trong BlueAI Custom

1. **Intent: `order_checkout`**
   - Mô tả: Người dùng xác nhận muốn mua/chốt gói eSIM đã chọn.
   - Ví dụ câu mẫu: `chốt gói này`, `tôi muốn đặt mua`, `mua gói này`, `đặt hàng`, `xác nhận mua`.
2. **Entity: `device_esim_ready`**
   - Mô tả: Trạng thái thiết bị của khách hàng có hỗ trợ eSIM hay chưa.
   - Giá trị chuẩn:
     - `supported`: máy đã hỗ trợ eSIM (`máy hỗ trợ esim`, `có esim`, `đã hỗ trợ`, `iphone xs trở lên`, `supported`).
     - `unknown_or_unsupported`: chưa chắc hoặc không hỗ trợ (`chưa chắc`, `không rõ`, `chưa hỗ trợ`, `không hỗ trợ`, `máy lock`).
3. **3 Dialog Nodes (`type: ROUTE`)**:
   - **`Checkout - Confirm Plan`** (root node, `matchIntent: order_checkout`, `requiredEntityName: device_esim_ready`, `nextStep: SKIP_USER_INPUT`):
     - Nếu chưa có `device_esim_ready`, hỏi xác nhận gói `{{selected_plan_name}}` (`{{selected_sku}}`, `{{selected_price}}`) kèm `{{selected_sandbox_note}}` và hỏi thiết bị có hỗ trợ eSIM chưa.
     - Khi đã có `device_esim_ready`, tự động đi tiếp sang node con phù hợp.
   - **`Checkout - Ready`** (`parentNode: Checkout - Confirm Plan`, `matchEntityName: device_esim_ready`, `matchEntityValue: supported`, `nextStep: WAIT_FOR_REPLY`):
     - Xác nhận gói `{{selected_plan_name}}` (`{{selected_sku}}`, `{{selected_price}}`) sẵn sàng chốt và hướng dẫn bước tiếp theo (nhập email nhận mã QR eSIM) kèm `{{selected_sandbox_note}}`.
   - **`Checkout - Check Device First`** (`parentNode: Checkout - Confirm Plan`, `matchEntityName: device_esim_ready`, `matchEntityValue: unknown_or_unsupported`, `nextStep: WAIT_FOR_REPLY`):
     - Nhắc khách kiểm tra `*#06#` (tìm mã `EID`) hoặc xác minh máy quốc tế/mở mạng trước khi thanh toán gói `{{selected_plan_name}}` (`{{selected_sku}}`, `{{selected_price}}`) kèm `{{selected_sandbox_note}}`.

> [!NOTE]
> `DialogRuntimeService.isOrderCheckoutResponse(snapshot, response)` sẽ trả về `true` cho các node `ROUTE` (không fallback) có chứa `{{selected_...}}` trong `responseText`/`missingEntityPrompt` hoặc có `matchedIntent` thuộc nhóm checkout (`order_checkout`, `dat_hang`, `chot_don`, ...). Các node tư vấn chung (như `Consultation` / `consult_esim_general`) và node `FALLBACK` luôn trả về `false`.

---

## 3. JSON Blueprint (Sẵn sàng cấu hình trong BlueAI Custom)

```json
{
  "intents": [
    {
      "name": "order_checkout",
      "description": "Khách hàng muốn chốt đơn hoặc đặt mua gói eSIM đang chọn.",
      "examples": [
        "chốt gói này",
        "tôi muốn đặt mua",
        "mua gói này",
        "đặt hàng",
        "xác nhận mua gói này",
        "order this plan"
      ]
    }
  ],
  "entities": [
    {
      "name": "device_esim_ready",
      "description": "Xác nhận thiết bị của khách hàng có hỗ trợ eSIM hay chưa.",
      "values": [
        {
          "value": "supported",
          "synonyms": [
            "máy hỗ trợ esim",
            "hỗ trợ esim",
            "có esim",
            "đã hỗ trợ",
            "máy có hỗ trợ",
            "supported"
          ]
        },
        {
          "value": "unknown_or_unsupported",
          "synonyms": [
            "chưa chắc",
            "không rõ",
            "chưa kiểm tra",
            "chưa hỗ trợ",
            "không hỗ trợ",
            "máy lock",
            "unsupported"
          ]
        }
      ]
    }
  ],
  "dialogNodes": [
    {
      "name": "Checkout - Confirm Plan",
      "type": "ROUTE",
      "parentNode": null,
      "matchIntent": "order_checkout",
      "matchEntityName": null,
      "matchEntityValue": null,
      "requiredEntityName": "device_esim_ready",
      "responseText": "",
      "missingEntityPrompt": "Bạn đang chọn gói {{selected_plan_name}} (mã {{selected_sku}}, giá {{selected_price}}). Trước khi chốt đơn, thiết bị của bạn đã hỗ trợ eSIM chưa? (hỗ trợ eSIM / chưa chắc){{selected_sandbox_note}}",
      "irrelevantResponseText": "Mình chưa rõ thiết bị của bạn có hỗ trợ eSIM cho gói {{selected_plan_name}} ({{selected_sku}}) chưa. Bạn trả lời 'hỗ trợ eSIM' hoặc 'chưa chắc' giúp mình nhé.",
      "nextStep": "SKIP_USER_INPUT",
      "jumpToNode": null,
      "priority": 10,
      "contextReusePolicy": "NONE"
    },
    {
      "name": "Checkout - Ready",
      "type": "ROUTE",
      "parentNode": "Checkout - Confirm Plan",
      "matchIntent": "order_checkout",
      "matchEntityName": "device_esim_ready",
      "matchEntityValue": "supported",
      "requiredEntityName": null,
      "responseText": "Sẵn sàng chốt đơn gói {{selected_plan_name}} (mã {{selected_sku}}, giá {{selected_price}}). Bạn vui lòng nhập email nhận mã QR eSIM để hoàn tất đơn hàng.{{selected_sandbox_note}}",
      "missingEntityPrompt": null,
      "irrelevantResponseText": null,
      "nextStep": "WAIT_FOR_REPLY",
      "jumpToNode": null,
      "priority": 20,
      "contextReusePolicy": "NONE"
    },
    {
      "name": "Checkout - Check Device First",
      "type": "ROUTE",
      "parentNode": "Checkout - Confirm Plan",
      "matchIntent": "order_checkout",
      "matchEntityName": "device_esim_ready",
      "matchEntityValue": "unknown_or_unsupported",
      "requiredEntityName": null,
      "responseText": "Với gói {{selected_plan_name}} (mã {{selected_sku}}, giá {{selected_price}}), bạn nên bấm *#06# để kiểm tra máy có mã EID (hỗ trợ eSIM) và không bị khóa mạng trước khi thanh toán. Nếu cần, bạn nhắn tên dòng máy để mình kiểm tra giúp nhé.{{selected_sandbox_note}}",
      "missingEntityPrompt": null,
      "irrelevantResponseText": null,
      "nextStep": "WAIT_FOR_REPLY",
      "jumpToNode": null,
      "priority": 30,
      "contextReusePolicy": "NONE"
    }
  ]
}
```
