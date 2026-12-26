# Thông báo và tùy chọn nhận tin

## UC-COM-01 — Xem danh sách và đọc thông báo

- **Tác nhân** — Thành viên.
- **Điều kiện trước** — Thành viên đã đăng nhập; mở chuông thông báo trên thanh điều hướng hoặc truy cập [`/notifications`](../../../frontend/src/App.tsx#L349).
- **Luồng chính** — Giao diện lấy số chưa đọc từ `GET /api/v1/notifications/unread-count` (hiển thị tối đa `99+`) và mở luồng SSE nhận cập nhật mới. Khi mở chuông hoặc hộp thư, giao diện gọi `GET /api/v1/notifications` theo phân trang (20 mục mỗi trang ở hộp thư). Khi thành viên bấm một thông báo chưa đọc, hệ thống gọi `POST /api/v1/notifications/{id}/read`, cập nhật số chưa đọc, đóng khung chuông và chuyển sang trang đích nếu tin có liên kết nội bộ.
- **Luồng thay thế** — Thành viên lọc giữa thẻ **All** và **Unread** (hỗ trợ điều hướng bằng phím mũi tên) và nhấn **Load more** để nạp các trang tiếp theo. Nếu thông báo không có đích nội bộ, thao tác bấm chỉ cập nhật trạng thái đọc và giữ nguyên trang hiện tại.
- **Ngoại lệ** — Khi tải danh sách từ chuông bị lỗi (`500`), giao diện hiện cảnh báo kèm nút **Try again**; nhấn `Escape` đóng bảng chuông và trả tiêu điểm về nút chuông.
- **Kết quả** — Trạng thái đọc và bộ đếm chưa đọc được cập nhật nhất quán giữa chuông và hộp thư.
- **Kiểm thử** — [COM-CT-01](testing.md#com-ct-01) · [COM-CT-02](testing.md#com-ct-02) · [COM-AC-01](testing.md#com-ac-01)

## UC-COM-02 — Cập nhật tùy chọn nhận tin

- **Tác nhân** — Thành viên.
- **Điều kiện trước** — Thành viên đã đăng nhập, mở panel tùy chọn nhanh tại `/notifications` hoặc trang `/notifications/preferences`.
- **Luồng chính** — Hộp thư và trang cài đặt dùng chung dữ liệu từ `GET /api/v1/notifications/preferences` (`inApp`, `careEmail`, `marketingEmail`). Khi thành viên bật hoặc tắt công tắc (bằng chuột hoặc phím `Space`), giao diện cập nhật lạc quan và gửi `PATCH /api/v1/notifications/preferences` chỉ gồm trường thay đổi.
- **Luồng thay thế** — Các lựa chọn cộng đồng (`newFollower`, `postReply`, `postLike`) chỉ hiển thị khi cờ tính năng `community` đang bật. Khi thành viên đổi liên tiếp nhiều lần, các yêu cầu `PATCH` được gửi tuần tự theo đúng thứ tự thao tác để giá trị cũ không ghi đè giá trị mới. Khi đổi giữa hộp thư và trang cài đặt trong lúc yêu cầu đang lưu, giá trị đang gửi được giữ nguyên mà không tải lại trùng.
- **Ngoại lệ** — Nếu `PATCH` thất bại (`500`), giao diện hiển thị cảnh báo lỗi và khôi phục giá trị đã lưu gần nhất, kể cả khi người dùng đã chuyển sang thẻ khác.
- **Kết quả** — Tùy chọn nhận tin của thành viên được lưu chính xác và đồng bộ trên mọi vị trí hiển thị.
- **Kiểm thử** — [COM-CT-03](testing.md#com-ct-03) · [COM-AC-01](testing.md#com-ac-01)

## Quy tắc nghiệp vụ và API liên quan

- Route hộp thư thành viên: [`/notifications`](../../../frontend/src/App.tsx#L349).
- API chính:
  - [`/api/v1/notifications`](../../openapi.yaml#L13512)
  - [`/api/v1/notifications/{id}/read`](../../openapi.yaml#L5679)
  - [`/api/v1/notifications/preferences`](../../openapi.yaml#L10917)

## Sơ đồ use case

![Use case thông báo và tùy chọn nhận tin](diagrams/images/use-case.svg)

Các thao tác đọc thông báo, đánh dấu đã đọc, mở liên kết đích và quản lý tùy chọn nhận tin của thành viên. [Nguồn PlantUML](diagrams/source/use-case.puml)

## Sơ đồ hoạt động

![Activity thông báo và tùy chọn nhận tin](diagrams/images/activity.svg)

Luồng xử lý đọc thông báo có/không có liên kết nội bộ và luồng lưu tuần tự, hoàn tác khi lỗi của tùy chọn nhận tin. [Nguồn PlantUML](diagrams/source/activity.puml)

## Sơ đồ tuần tự

![Sequence thông báo và tùy chọn nhận tin](diagrams/images/sequence.svg)

Tương tác giữa giao diện thành viên và backend gồm bộ đếm chưa đọc, SSE thời gian thực, đánh dấu đã đọc và hàng đợi `PATCH` tùy chọn nhận tin. [Nguồn PlantUML](diagrams/source/sequence.puml)

## Sơ đồ lớp miền

Không áp dụng sơ đồ lớp miền riêng: dữ liệu nhóm gồm danh sách bản ghi thông báo phẳng và một hàng tùy chọn `notification_preference` theo từng người dùng, không có đồ thị quan hệ đa thực thể cần minh họa riêng.

## Kiểm thử

Danh mục ca kiểm thử chi tiết nằm tại [testing.md](testing.md):

- [COM-CT-01](testing.md#com-ct-01) — Đọc thông báo, mở đích nội bộ, bỏ qua điều hướng khi không có đích và xử lý lỗi chuông ([NotificationBell.test.tsx](../../../frontend/src/features/notifications/NotificationBell.test.tsx#L63)).
- [COM-CT-02](testing.md#com-ct-02) — Phân trang hộp thư và điều hướng thẻ bằng bàn phím ([NotificationsPage.test.tsx](../../../frontend/src/features/notifications/NotificationsPage.test.tsx#L102)).
- [COM-CT-03](testing.md#com-ct-03) — Đồng bộ tùy chọn, hiển thị mục cộng đồng theo cờ, lưu tuần tự và hoàn tác khi lỗi ([NotificationPreferencesPage.test.tsx](../../../frontend/src/features/notifications/NotificationPreferencesPage.test.tsx#L57), [NotificationsPage.test.tsx](../../../frontend/src/features/notifications/NotificationsPage.test.tsx#L70)).
