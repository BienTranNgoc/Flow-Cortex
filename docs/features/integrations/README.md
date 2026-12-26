# Kết nối dịch vụ ngoài

## UC-INT-01 — Tra cứu và lọc danh mục tích hợp

- **Tác nhân** — Thành viên.
- **Điều kiện trước** — Thành viên đã đăng nhập và mở [`/integrations`](../../../frontend/src/App.tsx#L285).
- **Luồng chính** — Giao diện gọi song song `GET /api/v1/connectors/directory` để lấy danh mục dịch vụ và `GET /api/v1/connectors` để lấy các kết nối hiện có của thành viên. Thành viên tìm kiếm theo tên và lọc theo trạng thái; tìm kiếm và bộ đếm trên các nút lọc dùng chung một logic.
- **Luồng thay thế** — Các dịch vụ ở trạng thái `coming_soon` hiển thị thông tin giới thiệu, gắn mô tả trạng thái `Coming soon` cho trình đọc màn hình và không có nút hành động kết nối.
- **Ngoại lệ** — Nếu `GET /api/v1/connectors` lỗi (`500`), trang hiển thị lỗi và nút **Retry** chỉ gọi lại `/api/v1/connectors` mà không tải lại danh mục `/directory`.
- **Kết quả** — Thành viên nắm được dịch vụ nào đã kết nối, cần kết nối lại, khả dụng hay sắp ra mắt.
- **Kiểm thử** — [INT-CT-01](testing.md#int-ct-01)

## UC-INT-02 — Kết nối dịch vụ ngoài

- **Tác nhân** — Thành viên, Dịch vụ ngoài (Google, Telegram, Slack).
- **Điều kiện trước** — Dịch vụ đang ở trạng thái hỗ trợ (`available`) trên `/integrations`.
- **Luồng chính** — Thành viên bấm **Connect** và hoàn tất theo cơ chế xác thực của từng dịch vụ:
  - **Google (OAuth2)**: [Giao diện](../../../frontend/src/features/integrations/IntegrationsPage.tsx#L70) gọi `POST /api/v1/connectors/google/authorize` rồi chuyển trình duyệt tới `authorizationUrl` trong phản hồi. Khi quay về `/integrations?connector=google&result=...`, giao diện đọc kết quả một lần, thông báo và xóa tham số khỏi thanh địa chỉ.
  - **Telegram (Bot token)**: Gửi `POST /api/v1/connectors/telegram/connect` với `botToken` một lần và xóa trống trường nhập.
  - **Slack (Webhook)**: Gửi `POST /api/v1/connectors/slack/connect` với `webhookUrl` và tên tùy chọn một lần; sau khi kết nối thành công chỉ hiển thị tên và thao tác ngắt kết nối, không hiển thị lại địa chỉ webhook.
- **Luồng thay thế** — Thành viên có thể đặt tên gợi nhớ tùy chọn cho kết nối Slack để phân biệt kênh đích.
- **Ngoại lệ** — Khi token Telegram hoặc webhook Slack bị máy chủ từ chối (`400`), giao diện hiển thị lý do lỗi và vẫn xóa trống trường nhập bí mật.
- **Kết quả** — Kết nối mới được lưu cho tài khoản thành viên mà không lưu lại hay hiển thị ngược thông tin bí mật trên giao diện.
- **Kiểm thử** — [INT-CT-02](testing.md#int-ct-02) · [INT-AC-01](testing.md#int-ac-01)

## UC-INT-03 — Quản lý trạng thái sử dụng và ngắt kết nối

- **Tác nhân** — Thành viên.
- **Điều kiện trước** — Thành viên đã có kết nối hợp lệ với dịch vụ ngoài.
- **Luồng chính** — Thành viên bật/tắt công tắc cho phép dùng dịch vụ trong các lượt chạy (`PATCH /api/v1/connectors/{provider}` với `{ usageEnabled }`), chọn phòng chat mặc định với Telegram (`GET /api/v1/connectors/telegram`) hoặc ngắt kết nối trong hộp thoại quản lý.
- **Luồng thay thế** — Khi Telegram trả `defaultChatId: null`, hộp chọn hiển thị tùy chọn mặc định `Choose a chat` với giá trị rỗng để tránh chọn nhầm phòng chat.
- **Ngoại lệ** — Nếu máy chủ từ chối thay đổi công tắc sử dụng (`503`), giao diện hiển thị chi tiết lỗi và khôi phục công tắc về giá trị trước đó. Nếu kết nối đã bị xóa ở nơi khác (`404`), hộp thoại quản lý tự đóng và làm mới danh sách.
- **Kết quả** — Trạng thái sử dụng hoặc việc ngắt kết nối được cập nhật đồng bộ với backend.
- **Kiểm thử** — [INT-CT-03](testing.md#int-ct-03) · [INT-AC-01](testing.md#int-ac-01)

## Quy tắc nghiệp vụ và API liên quan

- Route thành viên: [`/integrations`](../../../frontend/src/App.tsx#L285).
- API chính:
  - [`/api/v1/connectors/directory`](../../openapi.yaml#L14665)
  - [`/api/v1/connectors`](../../openapi.yaml#L14309)
  - [`/api/v1/connectors/google/authorize`](../../openapi.yaml#L6638)
  - [`/api/v1/connectors/telegram/connect`](../../openapi.yaml#L6571)
  - [`/api/v1/connectors/slack/connect`](../../openapi.yaml#L6589)

## Sơ đồ use case

![Use case kết nối dịch vụ ngoài](diagrams/images/use-case.svg)

Luồng tra cứu danh mục, kết nối theo cơ chế xác thực (OAuth2, bot token, webhook) và quản lý/ngắt kết nối của thành viên với dịch vụ ngoài. [Nguồn PlantUML](diagrams/source/use-case.puml)

## Sơ đồ hoạt động

![Activity kết nối dịch vụ ngoài](diagrams/images/activity.svg)

Phân nhánh tải danh mục, xử lý dịch vụ sắp ra mắt, ba luồng xác thực và xử lý lỗi `400`/`404`/`503`. [Nguồn PlantUML](diagrams/source/activity.puml)

## Sơ đồ tuần tự

![Sequence kết nối dịch vụ ngoài](diagrams/images/sequence.svg)

Tương tác giữa giao diện thành viên, backend và dịch vụ ngoài qua Google OAuth2, Telegram bot token, Slack webhook và cập nhật `usageEnabled`. [Nguồn PlantUML](diagrams/source/sequence.puml)

## Sơ đồ lớp miền

Không áp dụng sơ đồ lớp miền riêng: mỗi kết nối là một bản ghi độc lập theo cặp `(user, provider)` lấy danh mục tĩnh từ `/connectors/directory` và lưu thông tin xác thực mã hóa, không tạo đồ thị quan hệ nhiều thực thể miền cần mô hình hóa riêng.

## Kiểm thử

Danh mục ca kiểm thử chi tiết nằm tại [testing.md](testing.md):

- [INT-CT-01](testing.md#int-ct-01) — Dịch vụ sắp ra mắt, bộ đếm tìm kiếm và thử lại chỉ đọc `/connectors` ([IntegrationsPage.test.tsx](../../../frontend/src/features/integrations/IntegrationsPage.test.tsx#L67)).
- [INT-CT-02](testing.md#int-ct-02) — Dọn URL sau callback Google, xóa token Telegram và ẩn webhook Slack ([IntegrationsPage.test.tsx](../../../frontend/src/features/integrations/IntegrationsPage.test.tsx#L89), [Xóa token](../../../frontend/src/features/integrations/IntegrationsPage.test.tsx#L194), [Slack](../../../frontend/src/features/integrations/IntegrationsPage.test.tsx#L235)).
- [INT-CT-03](testing.md#int-ct-03) — Khôi phục công tắc khi `503`, chọn phòng chat mặc định Telegram và đóng dialog khi `404` ([IntegrationsPage.test.tsx](../../../frontend/src/features/integrations/IntegrationsPage.test.tsx#L101)).
