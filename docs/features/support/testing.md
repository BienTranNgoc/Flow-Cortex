# Kiểm thử hỗ trợ phía quản trị

Danh mục ca kiểm thử tiêu biểu cho [Hỗ trợ phía quản trị](README.md). Giữ nguyên mã ca `SUPPORT-KB-01` đến `SUPPORT-KB-03` đã ban hành và bổ sung các ca quản lý bài hướng dẫn và nghiệm thu giao diện.

## Unit test

### SUPPORT-KB-03

- **UC liên quan** — [UC-SUP-02](README.md#uc-sup-02--tạo-sửa-và-đổi-trạng-thái-bài-hướng-dẫn).
- **Mục tiêu** — `DevSupportKbSeeder` tạo và xuất bản đúng 4 bài hướng dẫn khởi đầu (gán vị trí Bắt đầu `1, 2, 3, null`) trên cơ sở dữ liệu trống, khớp từ khóa cả tiếng Việt và tiếng Anh, và bỏ qua idempotent khi slug đã tồn tại.
- **Điều kiện** — Mock `KnowledgeBaseService`, `TopicGroupRepository`, `ArticleRepository` ở hai trạng thái trống và đã có slug.
- **Dữ liệu** — 4 bài hướng dẫn khởi đầu của profile `dev`.
- **Các bước** — Gọi `seeder.seed()` khi `existsBySlug` trả `false`, sau đó gọi lại khi `existsBySlug` trả `true`.
- **Kết quả mong đợi** — Lần đầu tạo 2 nhóm chủ đề, tạo và xuất bản 4 bài với từ khóa tiếng Việt/Anh chuẩn hóa; lần hai trả về `0` và không tạo thêm nhóm hay bài nào.
- **Liên kết kiểm thử** — [Khởi tạo 4 bài trên DB trống](../../../backend/modules/support/src/test/java/com/flowcortex/support/kb/DevSupportKbSeederTest.java#L24) · [Bỏ qua idempotent khi slug tồn tại](../../../backend/modules/support/src/test/java/com/flowcortex/support/kb/DevSupportKbSeederTest.java#L58)

## Component test

### SUPPORT-KB-01

- **UC liên quan** — [UC-SUP-01](README.md#uc-sup-01--đọc-bài-hướng-dẫn).
- **Mục tiêu** — Mở bài có sẵn với tài khoản chỉ có `content.help_article.view`: bài hiển thị ở chế độ chỉ đọc, ẩn nút Lưu/Công bố và trang không gọi API danh sách chủ đề; truy cập thẳng `/support/articles/new` bị chặn.
- **Điều kiện** — Tài khoản `VIEWER` chỉ giữ quyền `content.help_article.view`.
- **Dữ liệu** — Bài viết `a1` (`Đổi mật khẩu`).
- **Các bước** — Mở `/support/articles/a1` và `/support/articles/new`.
- **Kết quả mong đợi** — Tại `/a1`, hiển thị nội dung chỉ đọc, không có nút **Save**/**Publish** và 0 lần gọi `/api/v1/admin/support/kb/groups`; tại `/new`, hiện thông báo không có quyền tạo bài.
- **Liên kết kiểm thử** — [Đọc bài chỉ với quyền xem bài](../../../admin/src/features/support/kb/ArticleEditorPage.test.tsx#L386) · [Chặn truy cập /new khi thiếu quyền quản lý](../../../admin/src/features/support/kb/ArticleEditorPage.test.tsx#L374)

### SUPPORT-KB-02

- **UC liên quan** — [UC-SUP-01](README.md#uc-sup-01--đọc-bài-hướng-dẫn).
- **Mục tiêu** — Mở bài chỉ đọc khi API danh sách chủ đề trả `403`: nội dung bài vẫn hiển thị ở chế độ chỉ đọc và không bật cảnh báo lỗi.
- **Điều kiện** — Tài khoản có `content.help_article.view` và `content.help_topic.view`, nhưng `GET /api/v1/admin/support/kb/groups` trả `403`.
- **Dữ liệu** — Bài viết `a1` (`200`), API nhóm chủ đề (`403`).
- **Các bước** — Mở `/support/articles/a1` và chờ truy vấn hoàn tất.
- **Kết quả mong đợi** — Ô tiêu đề ở trạng thái `readonly` với giá trị `"Đổi mật khẩu"`, không có thông báo `role="alert"`.
- **Liên kết kiểm thử** — [Giữ bài chỉ đọc khi API chủ đề trả 403](../../../admin/src/features/support/kb/ArticleEditorPage.test.tsx#L401)

### SUPPORT-KB-04

- **UC liên quan** — [UC-SUP-02](README.md#uc-sup-02--tạo-sửa-và-đổi-trạng-thái-bài-hướng-dẫn).
- **Mục tiêu** — Xác nhận tạo bài báo lỗi tại trường khi trùng slug (`409 slug-taken`), hiển thị đúng tập nút hành động theo trạng thái (`draft`, `published`, `archived`), công bố bài nháp thành công và chặn vượt quá 3 bài vị trí Bắt đầu (`409 featured-full`).
- **Điều kiện** — Tài khoản quản trị có `content.help_article.manage`.
- **Dữ liệu** — Phản hồi `409 slug-taken`, `409 featured-full`, `POST .../publish` trả `published`.
- **Các bước** — Tạo bài trùng slug, kiểm tra các nút hành động của 3 trạng thái, bấm **Publish** trên bài nháp và chọn vị trí `Get started 1` khi máy chủ trả `featured-full`.
- **Kết quả mong đợi** — Báo lỗi tại trường `Slug` và `Get started position` khi nhận `409`; công bố cập nhật nhãn thành `Status: Published` và ẩn nút **Publish**.
- **Liên kết kiểm thử** — [Trùng slug 409](../../../admin/src/features/support/kb/ArticleEditorPage.test.tsx#L61) · [Hành động theo trạng thái](../../../admin/src/features/support/kb/ArticleEditorPage.test.tsx#L86) · [Công bố bài nháp](../../../admin/src/features/support/kb/ArticleEditorPage.test.tsx#L106) · [Giới hạn 3 bài Bắt đầu](../../../admin/src/features/support/kb/ArticleEditorPage.test.tsx#L126)

## Nghiệm thu thủ công

### SUPPORT-AC-01

- **UC liên quan** — [UC-SUP-03](README.md#uc-sup-03--xem-chi-tiết-yêu-cầu-hỗ-trợ).
- **Trạng thái** — **Chưa tự động hóa (nghiệm thu giao diện theo điểm ngắt 1024 px).**
- **Mục tiêu** — Xác nhận bố cục trang chi tiết yêu cầu hỗ trợ đặt phần tóm tắt lên trên nội dung ở độ rộng dưới 1024 px và chia hai cột (phần tóm tắt bên phải) từ 1024 px trở lên.
- **Điều kiện** — Môi trường chạy ứng dụng quản trị có ít nhất một yêu cầu hỗ trợ.
- **Các bước** — Mở chi tiết yêu cầu hỗ trợ ở độ rộng cửa sổ 768 px và 1280 px.
- **Kết quả mong đợi** — Dưới 1024 px tóm tắt xếp trên nội dung; từ 1024 px trở lên chia hai cột với phần tóm tắt nằm bên phải, không tràn ngang.
