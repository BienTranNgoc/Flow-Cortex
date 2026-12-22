# Hỗ trợ phía quản trị

## Bài hướng dẫn

Tại `/support/articles`, người có quyền `content.help_article.view` có thể mở bài để đọc. Khi chỉ có quyền này, trang không gọi API danh sách chủ đề. Nếu API chủ đề trả lỗi, người đọc vẫn thấy nội dung bài và trang ẩn trường chủ đề khi không có dữ liệu để hiển thị. Quyền `content.help_article.manage` kiểm soát các thao tác tạo, sửa và đổi trạng thái bài.

## Chi tiết yêu cầu hỗ trợ

Dưới 1024 px, phần tóm tắt nằm trên nội dung yêu cầu. Từ 1024 px, nội dung và phần tóm tắt nằm ở hai cột, với phần tóm tắt bên phải.

## Kiểm thử

- `SUPPORT-KB-01` · Component · Mở bài có sẵn với tài khoản chỉ có `content.help_article.view`. Bài hiển thị ở chế độ chỉ đọc và trang không tải danh sách chủ đề. [Kiểm thử](../../../admin/src/features/support/kb/ArticleEditorPage.test.tsx#L386)
- `SUPPORT-KB-02` · Component · Mở bài chỉ đọc khi API chủ đề trả 403. Nội dung vẫn hiển thị và trang giữ chế độ chỉ đọc. [Kiểm thử](../../../admin/src/features/support/kb/ArticleEditorPage.test.tsx#L401)
