# Kiểm thử công tắc tính năng

Danh mục ca kiểm thử tiêu biểu cho [Công tắc tính năng](README.md). Liên kết trỏ tới các assertion trong bộ test tự động của ứng dụng quản trị.

## Component test

### PS-CT-01

- **UC liên quan** — [UC-PS-01](README.md#uc-ps-01--xem-danh-sách-công-tắc-tính-năng-hiệu-lực).
- **Mục tiêu** — Xác nhận trang phân biệt rõ ba loại công tắc: công tắc đổi lúc chạy (hiển thị switch), công tắc chỉ cấu hình qua môi trường (chỉ đọc kèm ghi chú cần khởi động lại) và công tắc bị môi trường chặn (`VETOED`).
- **Điều kiện** — Tài khoản có `platform.setting.view` và `platform.setting.update`, tải thành công cả `/api/v1/admin/features` và `/api/v1/admin/settings`.
- **Dữ liệu** — `user.pw_reset.enabled` (`DEFAULT`, bật), `workflow.run_cancellation.enabled` (`VETOED`, tắt bởi cấu hình máy chủ), `emailConfirmation` và `schedules` (`settingKey: null`).
- **Các bước** — Mở `/features` và kiểm tra điều khiển cùng nhãn trạng thái trên từng dòng.
- **Kết quả mong đợi** — `Password reset` có switch đang bật; `Email confirmation` và `Schedules` không có switch và ghi `Changes need a server restart`; `Run cancellation` hiển thị tắt kèm ghi chú `Turned off by the server configuration`.
- **Liên kết kiểm thử** — [Phân biệt ba loại công tắc](../../../admin/src/features/featureSwitches/FeatureSwitchesPage.test.tsx#L62)

### PS-CT-02

- **UC liên quan** — [UC-PS-02](README.md#uc-ps-02--cập-nhật-giá-trị-công-tắc-lúc-chạy).
- **Mục tiêu** — Xác nhận quản trị viên tắt được công tắc runtime qua `PUT /api/v1/admin/settings/{key}` và giao diện cập nhật trạng thái `STORED`.
- **Điều kiện** — Tài khoản quản trị có `platform.setting.update`, khóa `user.pw_reset.enabled` đang bật.
- **Dữ liệu** — Payload `{ value: false }` gửi tới `PUT /api/v1/admin/settings/user.pw_reset.enabled`.
- **Các bước** — Mở `/features` và bấm tắt công tắc `Password reset`.
- **Kết quả mong đợi** — Gửi đúng `PUT` với `{ value: false }`, công tắc chuyển sang tắt và hiển thị nhãn `Set by an admin`.
- **Liên kết kiểm thử** — [Tắt qua API](../../../admin/src/features/featureSwitches/FeatureSwitchesPage.test.tsx#L89)

### PS-CT-03

- **UC liên quan** — [UC-PS-01](README.md#uc-ps-01--xem-danh-sách-công-tắc-tính-năng-hiệu-lực), [UC-PS-02](README.md#uc-ps-02--cập-nhật-giá-trị-công-tắc-lúc-chạy).
- **Mục tiêu** — Xác nhận tài khoản chỉ có quyền `platform.setting.view` bị khóa ở chế độ chỉ đọc và không có nút đặt lại cấu hình.
- **Điều kiện** — Tài khoản `CUSTOMER_SUPPORT` chỉ giữ `platform.setting.view`.
- **Dữ liệu** — Danh sách tính năng và cấu hình chuẩn.
- **Các bước** — Mở `/features`.
- **Kết quả mong đợi** — Hiện thông báo chỉ xem, công tắc `Password reset` bị vô hiệu hóa và không hiển thị nút `Reset to configured value`.
- **Liên kết kiểm thử** — [Thiếu quyền cập nhật](../../../admin/src/features/featureSwitches/FeatureSwitchesPage.test.tsx#L117)

### PS-CT-04

- **UC liên quan** — [UC-PS-01](README.md#uc-ps-01--xem-danh-sách-công-tắc-tính-năng-hiệu-lực).
- **Mục tiêu** — Xác nhận xử lý lỗi khi không tải được danh sách tính năng (`500`, cho phép thử lại) và khi chỉ danh sách cấu hình runtime lỗi (`500`, hạ công tắc runtime về hiển thị giá trị hiệu lực ở chế độ chỉ đọc thay vì hiểu nhầm là cờ môi trường).
- **Điều kiện** — Một trong hai API `/api/v1/admin/features` hoặc `/api/v1/admin/settings` trả `500`.
- **Dữ liệu** — Phản hồi lỗi `500`, sau đó phục hồi `200` khi nhấn **Retry**.
- **Các bước** — Mở `/features` với lỗi `/admin/features` rồi bấm **Retry**; mở lại với lỗi `/admin/settings`.
- **Kết quả mong đợi** — Lỗi `/admin/features` hiện thông báo lỗi và phục hồi sau khi bấm **Retry**; lỗi `/admin/settings` hiện cảnh báo làm mới, ẩn switch nhưng vẫn giữ trạng thái `On` của `Password reset` và không gắn nhãn `Changes need a server restart`.
- **Liên kết kiểm thử** — [Thử tải lại](../../../admin/src/features/featureSwitches/FeatureSwitchesPage.test.tsx#L130) · [Hạ chỉ đọc khi cấu hình runtime lỗi](../../../admin/src/features/featureSwitches/FeatureSwitchesPage.test.tsx#L148)

## Nghiệm thu thủ công

### PS-AC-01

- **UC liên quan** — [UC-PS-01](README.md#uc-ps-01--xem-danh-sách-công-tắc-tính-năng-hiệu-lực), [UC-PS-02](README.md#uc-ps-02--cập-nhật-giá-trị-công-tắc-lúc-chạy).
- **Trạng thái** — **Chưa tự động hóa (nghiệm thu thủ công cuối-đến-cuối).**
- **Mục tiêu** — Kiểm tra bật/tắt một công tắc runtime như `user.pw_reset.enabled` từ `/features`, xác nhận phản ánh trên ứng dụng thành viên (`/api/v1/features`) và xuất hiện bản ghi mới trong `GET /api/v1/admin/settings/{key}/history`.
- **Điều kiện** — Chạy đủ backend, admin và frontend với tài khoản quản trị có `platform.setting.update`.
- **Các bước** — Tắt `user.pw_reset.enabled` ở `/features`, mở `/login` phía thành viên kiểm tra liên kết khôi phục mật khẩu, kiểm tra lịch sử thay đổi rồi bật lại.
- **Kết quả mong đợi** — Trạng thái phản ánh đúng không cần khởi động lại máy chủ và lịch sử ghi đủ giá trị trước/sau.
