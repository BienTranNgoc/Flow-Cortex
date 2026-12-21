# Dữ liệu, tài nguyên và trò chuyện AI

Thành viên dùng Thư viện để xem media, dùng Thực thể và Drive để lưu dữ liệu tái sử dụng, và dùng Trò chuyện để mô tả yêu cầu hoặc xác nhận một quy trình do Nodi gợi ý. Drive và Trò chuyện hiển thị theo cờ tính năng hiện có. Các mẫu desktop nằm trong [Figma 04-Data-AI](https://www.figma.com/design/KUYFs1mIACGwzKSpspH9BN?node-id=4022-2).

- **Thư viện** (`/assets`, `/assets/:assetId`). Có tìm kiếm, bộ lọc media, xem theo nhóm, chọn hàng loạt và menu thao tác. Trang chi tiết đặt trình xem cạnh metadata và liên kết đến lượt chạy hoặc quy trình nếu dữ liệu có ID tương ứng.
- **Thực thể** (`/entities/*`). Danh sách có bốn loại, lọc theo thẻ và danh mục, cùng menu sửa/xóa trên từng thẻ. Chi tiết giữ Tổng quan, Phiên bản và Lượt chạy. Form tạo/sửa giữ thanh Lưu/Hủy trong tầm nhìn khi cuộn.
- **Drive** (`/drive`). Mục đã lưu hiển thị danh sách theo loại nội dung và mở xem trước qua nút của từng hàng. Bộ nhớ mở bằng `?tab=memory`. Gợi ý từ các lượt chạy tiếp tục cho lưu vào Drive.
- **Trò chuyện** (`/chat/*`). Sidebar mở hội thoại mới, thư mục, phiên đã ghim, lịch sử và bộ nhớ. Khi mở hội thoại, `GET /api/v1/chat/conversations/{id}` lấy tiêu đề, trạng thái ghim và thư mục theo ID, kể cả khi hội thoại nằm ngoài các danh sách đã tải. Khung soạn giữ quy tắc gửi và xác nhận hiện tại, đồng thời hiển thị tên ảnh đã gửi khi tin nhắn trả về dữ liệu đính kèm. Lịch sử và Bộ nhớ có điều hướng chung.

## Kiểm thử đại diện

- Tải thêm tài nguyên, chọn hàng loạt bằng bàn phím và giữ focus khi bỏ chọn. [Tải thêm](../../../frontend/src/features/assets/AssetsPage.test.tsx#L177) · [Chọn hàng loạt](../../../frontend/src/features/assets/AssetsPage.test.tsx#L447) · [Focus sau khi bỏ chọn](../../../frontend/src/features/assets/AssetsPage.test.tsx#L490)
- Xem thông tin, thẻ và liên kết nguồn của tệp. [Chi tiết tài nguyên](../../../frontend/src/features/assets/AssetDetailPage.test.tsx#L106)
- Mở menu thẻ thực thể bằng bàn phím, hủy rồi xác nhận chuyển vào thùng rác. [Menu thực thể](../../../frontend/src/features/entities/EntitiesPage.test.tsx#L193)
- Đổi tab Drive và giữ trạng thái của gợi ý đã lưu. [Gợi ý trong Drive](../../../frontend/src/features/drive/DrivePage.test.tsx#L55)
- Mở hội thoại trong thư mục từ URL, cập nhật tiêu đề và thông tin thư mục sau thao tác, và giới hạn đọc theo chủ sở hữu. [Mở bằng URL](../../../frontend/src/features/chat/ChatPage.test.tsx#L65) · [Làm mới thông tin](../../../frontend/src/features/chat/useConversations.test.tsx#L59) · [Kiểm tra quyền sở hữu](../../../backend/boot/app/src/test/java/com/flowcortex/app/chat/ChatFolderIT.java#L147)
