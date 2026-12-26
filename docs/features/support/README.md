# Hỗ trợ phía quản trị

## UC-SUP-01 — Đọc bài hướng dẫn

- **Tác nhân** — Nhân viên hỗ trợ có quyền `content.help_article.view`.
- **Điều kiện trước** — Đã đăng nhập ứng dụng quản trị và mở một bài tại `/support/articles/{articleId}`.
- **Luồng chính** — Giao diện tải nội dung bài từ `GET /api/v1/admin/support/kb/articles/{id}`. Khi người gọi chỉ có `content.help_article.view`, bài hiển thị ở chế độ chỉ đọc (ẩn nút Lưu và Công bố) và trang không gọi API danh sách chủ đề (`GET /api/v1/admin/support/kb/groups`).
- **Luồng thay thế** — Nếu người đọc có thêm quyền xem chủ đề nhưng API `/kb/groups` trả lỗi (`403`), nội dung bài vẫn hiển thị bình thường ở chế độ chỉ đọc và trang ẩn trường chủ đề khi không có dữ liệu.
- **Ngoại lệ** — Truy cập trực tiếp `/support/articles/new` khi thiếu quyền `content.help_article.manage` bị chặn bằng thông báo lỗi và ẩn nút tạo bài.
- **Kết quả** — Nhân viên hỗ trợ đọc được nội dung bài hướng dẫn đúng giới hạn quyền mà không bị lỗi dây chuyền từ API phụ.
- **Kiểm thử** — [SUPPORT-KB-01](testing.md#support-kb-01) · [SUPPORT-KB-02](testing.md#support-kb-02)

## UC-SUP-02 — Tạo, sửa và đổi trạng thái bài hướng dẫn

- **Tác nhân** — Quản trị viên hỗ trợ có quyền `content.help_article.manage`, Hệ thống ở profile `dev` (`DevSupportKbSeeder`).
- **Điều kiện trước** — Đã đăng nhập ứng dụng quản trị với quyền `content.help_article.manage`.
- **Luồng chính** — Quản trị viên tạo bài mới (`POST /api/v1/admin/support/kb/articles`), chỉnh sửa nội dung Markdown, chọn chủ đề và vị trí **Bắt đầu** (`PUT /api/v1/admin/support/kb/articles/{id}`), hoặc đổi trạng thái bài: bài `draft` có **Publish** và **Archive**; bài `published` có **Archive**; bài `archived` có **Republish**. Khi lưu trữ (`archive`), hệ thống tự giải phóng vị trí Bắt đầu (`featuredPosition = null`).
- **Luồng thay thế** — Ở profile `dev`, `DevSupportKbSeeder` tự động tạo và xuất bản sẵn 4 bài hướng dẫn khởi đầu (tín dụng/credit, chạy workflow đầu tiên, xử lý lượt chạy bị lỗi và CV Checker) nếu chưa tồn tại (idempotent theo slug) để mục Hướng dẫn và Trợ lý Help Center hoạt động ngay trên môi trường cục bộ.
- **Ngoại lệ** — Slug đã tồn tại trả `409 slug-taken` báo lỗi ngay tại ô Slug; vượt quá tối đa 3 bài vị trí Bắt đầu trả `409 featured-full` báo lỗi ngay tại ô vị trí. Tiêu đề trống hoặc ngoài độ dài `1–150` ký tự bị chặn phía giao diện.
- **Kết quả** — Bài hướng dẫn và văn bản tìm kiếm chuẩn hóa (`searchText`) được cập nhật đồng bộ; chỉ bài ở trạng thái `published` hiển thị ra ngoài giao diện quản trị.
- **Kiểm thử** — [SUPPORT-KB-03](testing.md#support-kb-03) · [SUPPORT-KB-04](testing.md#support-kb-04)

## UC-SUP-03 — Xem chi tiết yêu cầu hỗ trợ

- **Tác nhân** — Nhân viên hỗ trợ.
- **Điều kiện trước** — Đã đăng nhập ứng dụng quản trị với quyền xem yêu cầu hỗ trợ và mở một yêu cầu cụ thể.
- **Luồng chính** — Giao diện hiển thị nội dung trao đổi và phần tóm tắt trạng thái/thông tin yêu cầu theo bố cục đáp ứng: dưới `1024 px`, phần tóm tắt nằm phía trên nội dung yêu cầu; từ `1024 px` trở lên, nội dung và phần tóm tắt nằm ở hai cột với phần tóm tắt bên phải.
- **Luồng thay thế** — Khi thay đổi kích thước khung nhìn qua mốc `1024 px`, bố cục tự chuyển giữa một cột và hai cột mà không mất dữ liệu đang đọc.
- **Ngoại lệ** — Thiếu quyền xem không truy cập được chi tiết yêu cầu.
- **Kết quả** — Nhân viên hỗ trợ theo dõi rõ cả thông tin tóm tắt lẫn nội dung yêu cầu trên mọi kích cỡ màn hình.
- **Kiểm thử** — [SUPPORT-AC-01](testing.md#support-ac-01)

## Sơ đồ use case

![Use case hỗ trợ phía quản trị](diagrams/images/use-case.svg)

Phân tách quyền đọc bài hướng dẫn, quản lý bài hướng dẫn, xem chi tiết yêu cầu hỗ trợ và khởi tạo dữ liệu mẫu ở profile `dev`. [Nguồn PlantUML](diagrams/source/use-case.puml)

## Sơ đồ hoạt động

![Activity hỗ trợ phía quản trị](diagrams/images/activity.svg)

Luồng kiểm tra quyền đọc/quản lý bài hướng dẫn, tránh gọi API chủ đề khi chỉ đọc, xử lý `403` từ API chủ đề và kiểm tra xung đột `409` khi lưu. [Nguồn PlantUML](diagrams/source/activity.puml)

## Sơ đồ tuần tự

![Sequence hỗ trợ phía quản trị](diagrams/images/sequence.svg)

Tương tác giữa giao diện quản trị, backend và PostgreSQL khi tải bài hướng dẫn theo quyền, lưu thay đổi và công bố bài. [Nguồn PlantUML](diagrams/source/sequence.puml)

## Sơ đồ lớp miền

![Các lớp miền của cơ sở tri thức hỗ trợ](diagrams/images/domain-class.svg)

Quan hệ `TopicGroup` (1) — `Article` (0..*) cùng thuộc tính và phương thức vòng đời từ mã nguồn `com.flowcortex.support.kb`. [Nguồn PlantUML](diagrams/source/domain-class.puml) · [TopicGroup.java](../../../backend/modules/support/src/main/java/com/flowcortex/support/kb/TopicGroup.java) · [Article.java](../../../backend/modules/support/src/main/java/com/flowcortex/support/kb/Article.java)

## Kiểm thử

Danh mục ca kiểm thử chi tiết nằm tại [testing.md](testing.md):

- [SUPPORT-KB-01](testing.md#support-kb-01) — Mở bài chỉ đọc với `content.help_article.view`, không gọi API chủ đề ([ArticleEditorPage.test.tsx](../../../admin/src/features/support/kb/ArticleEditorPage.test.tsx#L386)).
- [SUPPORT-KB-02](testing.md#support-kb-02) — Giữ bài chỉ đọc khi API chủ đề trả `403` ([ArticleEditorPage.test.tsx](../../../admin/src/features/support/kb/ArticleEditorPage.test.tsx#L401)).
- [SUPPORT-KB-03](testing.md#support-kb-03) — `DevSupportKbSeeder` tạo và xuất bản 4 bài khởi đầu idempotent ([DevSupportKbSeederTest.java](../../../backend/modules/support/src/test/java/com/flowcortex/support/kb/DevSupportKbSeederTest.java#L24)).
- [SUPPORT-KB-04](testing.md#support-kb-04) — Kiểm tra trùng slug `409`, giới hạn 3 bài Bắt đầu và chuyển trạng thái bài ([ArticleEditorPage.test.tsx](../../../admin/src/features/support/kb/ArticleEditorPage.test.tsx#L61)).
- [SUPPORT-AC-01](testing.md#support-ac-01) — Nghiệm thu bố cục chi tiết yêu cầu hỗ trợ theo mốc `1024 px`.
