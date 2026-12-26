# Kiểm thử kết nối dịch vụ ngoài

Danh mục ca kiểm thử tiêu biểu cho [Kết nối dịch vụ ngoài](README.md). Liên kết trỏ tới các assertion trong bộ test tự động của ứng dụng thành viên (`frontend`).

## Component test

### INT-CT-01

- **UC liên quan** — [UC-INT-01](README.md#uc-int-01--tra-cứu-và-lọc-danh-mục-tích-hợp).
- **Mục tiêu** — Xác nhận thẻ dịch vụ sắp ra mắt (`coming_soon`) có mô tả `Coming soon` và không có nút hành động; tìm kiếm cập nhật đồng bộ bộ đếm lọc; khi đọc danh sách kết nối lỗi (`500`), nút **Retry** chỉ gọi lại `/api/v1/connectors` mà không gọi lại `/directory`.
- **Điều kiện** — Thành viên mở `/integrations` với danh mục gồm `google`, `telegram`, `http`, `gmail` (`coming_soon`).
- **Dữ liệu** — Kết nối `google`, từ khóa tìm kiếm `"gmail"`, phản hồi lỗi `500` rồi `200` cho `GET /api/v1/connectors`.
- **Các bước** — Kiểm tra thẻ `Gmail`, nhập `"gmail"` vào ô tìm kiếm, kiểm tra số đếm trên nút `All` và `Connected`; chạy riêng trường hợp lỗi `500` rồi nhấn **Retry**.
- **Kết quả mong đợi** — Thẻ `Gmail` không có nút bấm và có mô tả `Coming soon`; tìm `"gmail"` đổi nhãn thành `All (1)` và `Connected (0)`; **Retry** giữ nguyên số lần gọi `/directory` là 1.
- **Liên kết kiểm thử** — [Dịch vụ chưa hỗ trợ và bộ đếm lọc](../../../frontend/src/features/integrations/IntegrationsPage.test.tsx#L67) · [Thử lại chỉ đọc danh sách kết nối](../../../frontend/src/features/integrations/IntegrationsPage.test.tsx#L125)

### INT-CT-02

- **UC liên quan** — [UC-INT-02](README.md#uc-int-02--kết-nối-dịch-vụ-ngoài).
- **Mục tiêu** — Xác nhận kết quả callback của Google OAuth2 được đọc đúng một lần rồi xóa khỏi URL; gửi token Telegram bị từ chối (`400`) vẫn xóa trống ô nhập; kết nối Slack gửi webhook một lần, sau đó chỉ hiển thị tên và nút ngắt kết nối (không lộ URL webhook) và xóa trống ô nhập khi bị từ chối (`400`).
- **Điều kiện** — Thành viên mở `/integrations` hoặc quay về từ `/integrations?connector=google&result=connected`.
- **Dữ liệu** — `botToken: "123:secret"`, `webhookUrl: "https://hooks.slack.com/services/T0/B0/notReal"`, `label: "#ops"`.
- **Các bước** — Mở URL callback Google; thử kết nối Telegram với phản hồi `400`; kết nối Slack thành công (`200`) và thất bại (`400`).
- **Kết quả mong đợi** — URL trở về `/integrations` sau khi báo Google đã kết nối; ô `Bot token` và `Webhook address` trống sau mỗi lần gửi; màn hình sau khi kết nối Slack chỉ có `#ops` và nút `Disconnect`, không chứa chuỗi `hooks.slack.com`.
- **Liên kết kiểm thử** — [Dọn địa chỉ sau Google](../../../frontend/src/features/integrations/IntegrationsPage.test.tsx#L89) · [Xóa token Telegram sau khi gửi](../../../frontend/src/features/integrations/IntegrationsPage.test.tsx#L194) · [Không hiện lại webhook Slack](../../../frontend/src/features/integrations/IntegrationsPage.test.tsx#L235) · [Xóa ô webhook khi bị từ chối](../../../frontend/src/features/integrations/IntegrationsPage.test.tsx#L261)

### INT-CT-03

- **UC liên quan** — [UC-INT-03](README.md#uc-int-03--quản-lý-trạng-thái-sử-dụng-và-ngắt-kết-nối).
- **Mục tiêu** — Xác nhận hoàn tác công tắc `usageEnabled` khi máy chủ trả `503`, hiển thị tùy chọn chờ chọn phòng chat khi Telegram trả `defaultChatId: null`, và tự đóng hộp thoại Telegram khi kết nối đã bị xóa ở nơi khác (`404`).
- **Điều kiện** — Thành viên đã có kết nối Google hoặc Telegram đang hoạt động.
- **Dữ liệu** — Phản hồi `503` cho `PATCH /api/v1/connectors/google`; phản hồi `defaultChatId: null` cho `GET /api/v1/connectors/telegram`; phản hồi `404` cho `PATCH /api/v1/connectors/telegram`.
- **Các bước** — Bấm tắt công tắc Google nhận `503`; mở hộp thoại quản lý Telegram kiểm tra combobox phòng chat mặc định; bấm công tắc trong hộp thoại Telegram khi API trả `404`.
- **Kết quả mong đợi** — Công tắc Google trở về bật kèm thông báo từ máy chủ; combobox hiển thị `Choose a chat` với giá trị rỗng; hộp thoại Telegram đóng lại khi nhận `404`.
- **Liên kết kiểm thử** — [Khôi phục công tắc khi 503](../../../frontend/src/features/integrations/IntegrationsPage.test.tsx#L101) · [Phòng chat mặc định rỗng ở Telegram](../../../frontend/src/features/integrations/IntegrationsPage.test.tsx#L144) · [Đóng hộp thoại khi kết nối bị xóa 404](../../../frontend/src/features/integrations/IntegrationsPage.test.tsx#L168)

## Nghiệm thu thủ công

### INT-AC-01

- **UC liên quan** — [UC-INT-02](README.md#uc-int-02--kết-nối-dịch-vụ-ngoài), [UC-INT-03](README.md#uc-int-03--quản-lý-trạng-thái-sử-dụng-và-ngắt-kết-nối).
- **Trạng thái** — **Chưa tự động hóa (nghiệm thu thủ công cuối-đến-cuối).**
- **Mục tiêu** — Kiểm tra ủy quyền Google OAuth2, kết nối bot Telegram và Slack webhook thật trên môi trường đã cấu hình khóa dịch vụ ngoài, sau đó dùng trong bước gửi kết quả workflow và ngắt kết nối.
- **Điều kiện** — Môi trường cấu hình OAuth2 Google, cờ gửi Telegram/Slack bật và có tài khoản thử nghiệm ngoài.
- **Các bước** — Thực hiện kết nối từng dịch vụ, kiểm tra hoạt động gửi thử, tắt công tắc `usageEnabled` và ngắt kết nối.
- **Kết quả mong đợi** — Kết nối thành công, không rò rỉ token/webhook trên giao diện sau khi lưu, ngắt kết nối thu hồi quyền sử dụng trong lượt chạy.
