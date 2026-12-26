# Mô hình chat và sổ sử dụng

Quản trị viên chọn và xếp thứ tự các mô hình mà chat của thành viên hỏi. Mô hình đầu lỗi trước khi trả lời thì mô hình kế tiếp thay thế. Mỗi lượt chat để lại một dòng sử dụng trong `chat_turn_usage`: mô hình đã trả lời, token vào và ra, chi phí ước tính và kết cục.

Chat chỉ chạy khi `FLOWCORTEX_CHAT_ENABLED=true` (mặc định tắt). Khi chưa chọn mô hình nào trong `llm_slot_chain`, chat dùng `flowcortex.chat.model` (một mô hình, hoặc nhiều mô hình cách nhau bằng dấu phẩy được hỏi theo thứ tự).

## UC-CHATMODEL-01 — Cấu hình chuỗi mô hình chat

- **Tác nhân** — Quản trị viên có quyền `ai.model.view` (xem) và `ai.model.update` (chỉnh sửa).
- **Điều kiện trước** — Quản trị viên đã đăng nhập vào trang quản trị và mở **Danh mục mô hình > Mô hình chat**.
- **Luồng chính** — Giao diện gọi `GET /api/v1/admin/ai/chat-chain` để đọc chuỗi hiện tại, mô hình mặc định và danh sách ứng viên đạt chuẩn (vừa hỗ trợ streaming vừa gọi được công cụ: hiện là `gemini-3.5-flash-lite`, `gemini-3.8-flash` và `ollama/qwen3.5:4b`). Quản trị viên có quyền `ai.model.update` thêm, sắp xếp lại (hỗ trợ cả bàn phím) hoặc xóa về danh sách rỗng rồi lưu qua `PUT /api/v1/admin/ai/chat-chain`. Mỗi lần lưu hợp lệ ghi nhật ký kiểm toán `chat_chain.update`; các lượt chat bắt đầu sau thời điểm lưu sẽ dùng danh sách mới.
- **Luồng thay thế** — Lưu danh sách rỗng (`[]`) đưa hệ thống quay về mô hình mặc định `flowcortex.chat.model`. Quản trị viên chỉ có quyền `ai.model.view` thấy danh sách ở chế độ chỉ đọc.
- **Ngoại lệ** — Thành viên thường hoặc khách gọi API bị từ chối `401`/`403`. Gửi mô hình không gọi được công cụ, danh sách trùng lặp, quá 5 mô hình hoặc thiếu trường `models` trả `400 Bad Request`.
- **Kết quả** — Chuỗi mô hình chat được lưu trong `llm_slot_chain` (slot `'chat'`) kèm bản ghi audit `chat_chain.update`.
- **Kiểm thử liên quan** — [CHATMODEL-IT-01](testing.md#chatmodel-it-01), [CHATMODEL-CT-01](testing.md#chatmodel-ct-01).

## UC-CHATMODEL-02 — Định tuyến lượt chat có dự phòng và ghi sổ sử dụng

- **Tác nhân** — Thành viên đã đăng nhập (gửi tin nhắn trong Trò chuyện).
- **Điều kiện trước** — `FLOWCORTEX_CHAT_ENABLED=true` và thành viên gửi tin nhắn trong hội thoại.
- **Luồng chính** — Khi bắt đầu lượt chat, `ChatGateway` đọc chuỗi mô hình cấu hình (hoặc mặc định), lọc bỏ mô hình thiếu khóa, đang tắt hoặc đang trong thời gian nghỉ cooldown (riêng mô hình cuối chuỗi không bao giờ bị bỏ qua vì đang nghỉ). Nếu mô hình trả lời có lời gọi công cụ, các vòng kế tiếp trong cùng lượt giữ nguyên chính mô hình đó. Khi lượt kết thúc (`done`, `stopped`, `failed` hoặc `discarded`), `TurnUsageLedger` ghi một dòng vào `chat_turn_usage` gồm `model_key`, `usage_state` (`known` / `partial` / `unknown`), tổng `input_tokens`, `output_tokens` qua mọi vòng công cụ và `cost_credits` tính theo bảng giá `text` lúc ghi (không trừ ví credit của thành viên).
- **Luồng thay thế** — Khi lỗi kết nối hoặc timeout xảy ra **trước khi phát chữ đầu tiên hoặc lời gọi công cụ**, hệ thống thử lại một lần sau 1 giây (`flowcortex.llm.chat.attempts`, `retry-waits`) rồi chuyển sang mô hình kế tiếp; nếu bị từ chối hoặc hết hạn mức thì chuyển ngay. Lượt bị bỏ dở do sự cố tiến trình được `TurnSweeper` ghi `outcome = 'failed'`, `error_code = 'timeout'`, `usage_state = 'unknown'`. Với mô hình mặc định `ollama/qwen3.5:4b` (ngữ cảnh 16.384 token, tối đa 4.096 cho câu trả lời), hệ thống tự bỏ bớt các tin cũ nhất trong 20 tin gần nhất để vừa cửa sổ ngữ cảnh.
- **Ngoại lệ** — Nếu lỗi xảy ra sau khi đã phát chữ đầu tiên hoặc đã gọi công cụ, lượt không thử lại và không chuyển mô hình (vẫn tính lỗi vào bộ nghỉ cooldown). Nếu thành viên bấm dừng trong lúc chờ thử lại, hệ thống dừng ngay không hỏi thêm mô hình nào. Lỗi không ghi được vào `chat_turn_usage` chỉ ghi log `chat.usage outcome=write_failed` và giữ nguyên câu trả lời thành viên đã nhận. Mô hình chưa có giá (như `gemini-3.5-flash`) ghi `cost_credits = NULL`. Không có số đếm token ghi `NULL` (tuyệt đối không ghi `0`).
- **Kết quả** — Lượt chat đạt khả năng chịu lỗi cao qua chuỗi mô hình và để lại dữ liệu đo lường minh bạch trong `chat_turn_usage`.
- **Kiểm thử liên quan** — [CHATMODEL-UT-01](testing.md#chatmodel-ut-01) đến [CHATMODEL-UT-04](testing.md#chatmodel-ut-04), [CHATMODEL-IT-01](testing.md#chatmodel-it-01), [CHATMODEL-IT-03](testing.md#chatmodel-it-03).

## UC-CHATMODEL-03 — Xem và xuất báo cáo mức dùng và chi phí chat

- **Tác nhân** — Quản trị viên có quyền `ai.model.view` (và `user.account.view_pii` nếu cần xem/xuất email đầy đủ).
- **Điều kiện trước** — Quản trị viên mở **Trò chuyện > Mức dùng và chi phí** (`/chat/usage`).
- **Luồng chính** — Giao diện gọi `GET /api/v1/admin/chat/usage` và `GET /api/v1/admin/chat/usage/members` (mặc định 30 ngày gần nhất theo giờ Việt Nam, tối đa 366 ngày) để hiển thị tổng hợp theo ngày, theo mô hình và theo thành viên (có phân trang). Lượt đếm một phần (`partial`), không đếm được (`unknown`) và chưa có giá (`unpriced`) được tách thành cột riêng; tổng thiếu số liệu hiển thị nhãn «ít nhất» hoặc «Không có số liệu» (không hiển thị `0`). Quản trị viên có thể xuất CSV tối đa 1.000 dòng cho từng bảng qua `GET /api/v1/admin/chat/usage/export?by=day|model|member` (ô thiếu số liệu để trống).
- **Luồng thay thế** — Khi người gọi không có quyền `user.account.view_pii`, email thành viên được che trên cả bảng và tệp CSV xuất ra (và không ghi audit xuất PII).
- **Ngoại lệ** — Khi xuất tệp theo thành viên có email đầy đủ (`user.account.view_pii`), hệ thống bắt buộc ghi audit `chat_usage.export` trước khi đọc email; nếu không ghi được audit thì từ chối `503` và không trả tệp. Khoảng ngày ngược, vượt 366 ngày, sai định dạng, `size=0` hoặc tham số `by` sai trả `400 Bad Request`. Thiếu quyền `ai.model.view` trả `403`.
- **Kết quả** — Quản trị viên nắm rõ số lượt, token, chi phí ước tính theo credit và xuất báo cáo CSV an toàn về quyền riêng tư.
- **Kiểm thử liên quan** — [CHATMODEL-IT-02](testing.md#chatmodel-it-02), [CHATMODEL-CT-02](testing.md#chatmodel-ct-02), [CHATMODEL-AC-01](testing.md#chatmodel-ac-01).

## Quy tắc nghiệp vụ và giới hạn

### Trạng thái ghi sổ `chat_turn_usage`

| `usage_state` | Ý nghĩa |
|---|---|
| `known` | Nhà cung cấp trả số token của mọi vòng. Token là tổng các vòng, kể cả vòng gọi công cụ. |
| `partial` | Có vòng bị cắt, không có số đếm, hoặc có lần thử lỗi có thể đã tốn token trước khi thử lại hay chuyển mô hình. Token của lần thử bỏ dở không được cộng nên giá trị là mức tối thiểu. |
| `unknown` | Không có số đếm nào. Token và chi phí là `NULL`, không phải `0`. |

- `outcome`: `done`, `stopped`, `failed`, hoặc `discarded` (lượt có trả lời nhưng không ai giữ lại).
- `cost_credits` tính theo bảng giá `text` tại thời điểm ghi, chưa làm tròn lên; mô hình chưa có giá để `NULL`. Sổ này không trừ credit của thành viên.
- Mô hình Gemini mô tả theo mức suy nghĩ (`LEVEL`) dùng mức thấp nhất; mô hình theo ngân sách (`BUDGET`) hoặc chưa có mô tả dùng `thinkingBudget`.
- `flowcortex.chat.turn-timeout` giới hạn tổng thời gian cả lượt chat.
- Với `ollama/qwen3.5:4b` (chi phí 0 credit, `OLLAMA_CONTEXT_LENGTH = 16384`, câu trả lời tối đa `4096`), lịch sử gửi đi luôn bắt đầu bằng một tin nhắn của thành viên; lượt chỉ thất bại (`rejected`, hoàn lượt) khi riêng tin cuối kèm chỉ dẫn, công cụ và kết quả công cụ của lượt đó vượt quá cửa sổ ngữ cảnh.

## Sơ đồ use case

![Use case mô hình chat và sổ sử dụng](diagrams/images/use-case.svg)

[Nguồn PlantUML](diagrams/source/use-case.puml)

## Sơ đồ hoạt động

![Hoạt động định tuyến mô hình chat và ghi sổ sử dụng](diagrams/images/activity.svg)

[Nguồn PlantUML](diagrams/source/activity.puml)

## Sơ đồ tuần tự

![Tuần tự cấu hình chuỗi, định tuyến dự phòng và xuất báo cáo sử dụng](diagrams/images/sequence.svg)

[Nguồn PlantUML](diagrams/source/sequence.puml)

## Sơ đồ lớp miền

![Các lớp miền của định tuyến mô hình và sổ sử dụng chat](diagrams/images/domain-class.svg)

Sơ đồ mô tả các thành phần ghi nhận sử dụng lượt chat trong mã nguồn: `TurnJob`, `TurnUsage`, `TurnUsage.State`, `TurnUsageLedger`, `LlmChatTurn`, `LlmChatOutcome` và `LlmTextCosts`. [Nguồn PlantUML](diagrams/source/domain-class.puml) · [ERD](../../ERD.md#mô-hình-chat-và-sổ-sử-dụng-v20261223320--v20261223321)

## Kiểm thử

Danh mục chi tiết từng ca kiểm thử Unit, Component, Integration và Thủ công nằm tại [testing.md](testing.md):

- **Unit test (backend):** [CHATMODEL-UT-01](testing.md#chatmodel-ut-01) đến [CHATMODEL-UT-04](testing.md#chatmodel-ut-04) (tiêu biểu: [Thử lại sau gián đoạn rồi chuyển sang mô hình kế tiếp](../../../backend/modules/llm/src/test/java/com/flowcortex/llm/gateway/ChatGatewayTest.java#L142)).
- **Component test (admin):** [CHATMODEL-CT-01](testing.md#chatmodel-ct-01), [CHATMODEL-CT-02](testing.md#chatmodel-ct-02).
- **Integration test (backend):** [CHATMODEL-IT-01](testing.md#chatmodel-it-01) đến [CHATMODEL-IT-03](testing.md#chatmodel-it-03).
- **Nghiệm thu thủ công:** [CHATMODEL-AC-01](testing.md#chatmodel-ac-01).
