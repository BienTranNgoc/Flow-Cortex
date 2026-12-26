# Danh mục và thẻ xu hướng

## UC-TREND-01 — Xem danh mục và thẻ xu hướng

- **Tác nhân** — Nhân viên nội dung chỉ xem (`content.trend_template.view`), Quản trị viên nội dung (có thêm quyền chỉnh sửa).
- **Điều kiện trước** — Đã đăng nhập ứng dụng quản trị và mở [`/content/trend-taxonomy`](../../../admin/src/app/shell/nav.ts#L286) (yêu cầu `content.trend_template.view`).
- **Luồng chính** — Giao diện gọi `GET /api/v1/admin/trend/taxonomy` và hiển thị hai thẻ độc lập: **Danh mục** (`trend_category`, khởi tạo sẵn 4 danh mục `nguoi`, `san-pham`, `thu-cung`, `nhay-chuyen-canh`) và **Thẻ từ khóa** (`trend_tag`), kèm trạng thái hiển thị và số mẫu đang dùng (`usageCount`).
- **Luồng thay thế** — Tài khoản chỉ có `content.trend_template.view` xem được cả hai thẻ ở chế độ chỉ đọc kèm thông báo không có quyền thay đổi và không hiển thị nút thao tác ghi.
- **Ngoại lệ** — Thiếu quyền `content.trend_template.view` không vào được đường dẫn quản trị.
- **Kết quả** — Người quản trị tra cứu đầy đủ danh mục, thẻ từ khóa và số lượng sử dụng hiện tại.
- **Kiểm thử** — [TREND-CT-01](testing.md#trend-ct-01)

## UC-TREND-02 — Tạo, ẩn, xóa và sắp xếp danh mục xu hướng

- **Tác nhân** — Quản trị viên nội dung (có quyền ghi trên `content.trend_template.*`).
- **Điều kiện trước** — Đang mở thẻ **Danh mục** tại `/content/trend-taxonomy` với quyền ghi.
- **Luồng chính** — Quản trị viên thêm danh mục với tên tiếng Việt và tiếng Anh (1–60 ký tự) qua `POST /api/v1/admin/trend/taxonomy/categories` (khóa `key` sinh từ tên tiếng Việt và cố định sau khi tạo); sau khi lưu thành công, hộp thoại đóng và tiêu điểm trở về nút **Add category**. Quản trị viên có thể ẩn/hiện (`PATCH .../categories/{key}`), xóa (`DELETE .../categories/{key}`) hoặc đổi thứ tự toàn danh sách qua `PUT /api/v1/admin/trend/taxonomy/categories/order` (giữ tiêu điểm trên nút và phát thông báo qua live region theo ngôn ngữ hiện hành).
- **Luồng thay thế** — Khi xóa một danh mục đang được mẫu sử dụng (`409 category-in-use`), giao diện thông báo số mẫu đang dùng và cung cấp nút **Hide instead** để ẩn danh mục thay vì xóa.
- **Ngoại lệ** — Độ dài tên không hợp lệ bị chặn trước khi gửi và đưa tiêu điểm về trường lỗi đầu tiên. Nếu mọi khóa sinh từ tên tiếng Việt đã bị chiếm (`422 category-key-exhausted`), hộp thoại giữ mở và báo lỗi tại ô tên tiếng Việt. Nếu thứ tự đã cũ (`409 taxonomy-order-stale`), giao diện thông báo, tự tải lại danh sách mới nhất và không thử lại lệnh `PUT`.
- **Kết quả** — Danh mục xu hướng và thứ tự hiển thị được lưu đồng bộ trong `trend_category`.
- **Kiểm thử** — [TREND-CT-02](testing.md#trend-ct-02) · [TREND-CT-03](testing.md#trend-ct-03) · [TREND-CT-04](testing.md#trend-ct-04) · [TREND-AC-01](testing.md#trend-ac-01)

## UC-TREND-03 — Tạo, xóa và sắp xếp thẻ xu hướng

- **Tác nhân** — Quản trị viên nội dung (có quyền ghi trên `content.trend_template.*`).
- **Điều kiện trước** — Đang mở thẻ **Thẻ từ khóa** tại `/content/trend-taxonomy` với quyền ghi.
- **Luồng chính** — Thẻ từ khóa cho phép tạo mục đầu tiên ngay từ trạng thái trống bằng `POST /api/v1/admin/trend/taxonomy/tags` (tên tiếng Việt và tiếng Anh 1–30 ký tự). Quản trị viên có thể xóa thẻ hoặc sắp xếp lại thứ tự qua API riêng `PUT /api/v1/admin/trend/taxonomy/tags/order`.
- **Luồng thay thế** — Trước khi gửi lệnh xóa một thẻ đang được mẫu sử dụng, hộp thoại xác nhận nêu rõ số mẫu sẽ mất thẻ đó.
- **Ngoại lệ** — Tên thẻ trống hoặc quá 30 ký tự bị chặn tại hộp thoại và không gọi API. API đổi thứ tự thẻ tách riêng với API đổi thứ tự danh mục và cũng xử lý xung đột thứ tự cũ `409`.
- **Kết quả** — Thẻ từ khóa và thứ tự hiển thị được lưu độc lập trong `trend_tag`.
- **Kiểm thử** — [TREND-CT-02](testing.md#trend-ct-02) · [TREND-CT-03](testing.md#trend-ct-03) · [TREND-AC-01](testing.md#trend-ac-01)

## Quy tắc nghiệp vụ và API liên quan

- Trong menu quản trị, [`/content/trend-taxonomy`](../../../admin/src/app/shell/nav.ts#L286) cần `content.trend_template.view`.
- API đổi thứ tự danh mục tách khỏi API đổi thứ tự thẻ, cần giữ đúng loại khi kiểm tra kết quả.
- API chính:
  - [`/api/v1/admin/trend/taxonomy`](../../openapi.yaml#L16093)
  - [`/api/v1/admin/trend/taxonomy/categories`](../../openapi.yaml#L9094)
  - [`/api/v1/admin/trend/taxonomy/tags`](../../openapi.yaml#L9064)
  - [`/api/v1/admin/trend/taxonomy/categories/order`](../../openapi.yaml#L1648)
  - [`/api/v1/admin/trend/taxonomy/tags/order`](../../openapi.yaml#L1616)

## Sơ đồ use case

![Use case danh mục và thẻ xu hướng](diagrams/images/use-case.svg)

Phân tách quyền chỉ xem và quản lý danh mục, thẻ từ khóa, sắp xếp thứ tự trên trang quản trị xu hướng. [Nguồn PlantUML](diagrams/source/use-case.puml)

## Sơ đồ hoạt động

![Activity danh mục và thẻ xu hướng](diagrams/images/activity.svg)

Luồng kiểm tra quyền, kiểm tra độ dài tên, gợi ý ẩn khi xóa danh mục đang dùng (`409`) và xử lý xung đột thứ tự (`409`). [Nguồn PlantUML](diagrams/source/activity.puml)

## Sơ đồ tuần tự

![Sequence danh mục và thẻ xu hướng](diagrams/images/sequence.svg)

Tương tác giữa giao diện quản trị, backend và PostgreSQL khi tải danh mục/thẻ, thêm mới, xóa chuyển sang ẩn và đổi thứ tự trên hai endpoint riêng biệt. [Nguồn PlantUML](diagrams/source/sequence.puml)

## Sơ đồ lớp miền

Không áp dụng sơ đồ lớp miền riêng: theo [ERD](../../ERD.md#trend-taxonomy-v20261115260), hai bảng `trend_category` và `trend_tag` hiện độc lập và chưa có quan hệ với nhau hay với bảng mẫu xu hướng, nên không có đồ thị quan hệ đa thực thể miền cần sơ đồ lớp.

## Kiểm thử

Danh mục ca kiểm thử chi tiết nằm tại [testing.md](testing.md):

- [TREND-CT-01](testing.md#trend-ct-01) — Chế độ chỉ đọc cả hai thẻ và giữ live region trong cây trợ năng ([TrendTaxonomyPage.test.tsx](../../../admin/src/features/trend/TrendTaxonomyPage.test.tsx#L69)).
- [TREND-CT-02](testing.md#trend-ct-02) — Trả tiêu điểm sau khi thêm danh mục, thêm thẻ đầu tiên và xử lý lỗi `422` ([Trả tiêu điểm](../../../admin/src/features/trend/TrendTaxonomyPage.test.tsx#L92), [Thêm thẻ đầu tiên](../../../admin/src/features/trend/TrendTaxonomyPage.test.tsx#L117)).
- [TREND-CT-03](testing.md#trend-ct-03) — Gợi ý ẩn khi xóa danh mục đang dùng (`409`) và cảnh báo số mẫu mất thẻ ([TrendTaxonomyPage.test.tsx](../../../admin/src/features/trend/TrendTaxonomyPage.test.tsx#L184)).
- [TREND-CT-04](testing.md#trend-ct-04) — Đổi thứ tự gửi toàn danh sách, live region đa ngôn ngữ và tải lại khi `409` ([TrendTaxonomyPage.test.tsx](../../../admin/src/features/trend/TrendTaxonomyPage.test.tsx#L227)).
