# Dữ liệu, tài nguyên và trò chuyện AI

Thành viên dùng Kho để giữ và xem tệp, dùng Thực thể để lưu dữ liệu tái sử dụng, và dùng Trò chuyện để mô tả yêu cầu hoặc xác nhận một quy trình do Nodi gợi ý. Lịch sử kết quả trong Kho và Trò chuyện hiển thị theo cờ tính năng hiện có. Các mẫu desktop nằm trong [Figma 04-Data-AI](https://www.figma.com/design/KUYFs1mIACGwzKSpspH9BN?node-id=4022-2).

- **Kho** (`/assets`, `/assets/:assetId`). Trang có hai thẻ: **Tệp** và **Lịch sử kết quả** (`/assets?tab=history`). Thẻ Lịch sử kết quả liệt kê kết quả của bước cuối có đầu ra trong mỗi lượt chạy đã hoàn thành, gồm cả văn bản, với tìm kiếm, bộ lọc, sắp xếp, ghim và ẩn; ẩn không đổi lượt chạy hay tệp trong Kho. Khi cờ tính năng kết quả tắt, trang chỉ hiện tệp, không có thẻ. Địa chỉ cũ `/drive` chuyển sang thẻ Tệp và `/drive?tab=memory` sang Lịch sử kết quả. Thẻ Tệp có tìm kiếm, bộ lọc media, xem theo nhóm, chọn hàng loạt và menu thao tác. Trang chi tiết đặt trình xem cạnh metadata và liên kết đến lượt chạy hoặc quy trình nếu dữ liệu có ID tương ứng.
- **Thực thể** (`/entities/*`). Danh sách có bốn loại, lọc theo thẻ và danh mục, cùng menu sửa/xóa trên từng thẻ. Chi tiết giữ Tổng quan, Phiên bản và Lượt chạy. Form tạo/sửa giữ thanh Lưu/Hủy trong tầm nhìn khi cuộn.
- **Trò chuyện** (`/chat/*`). Sidebar mở hội thoại mới, thư mục, phiên đã ghim, lịch sử và bộ nhớ. Khi mở hội thoại, `GET /api/v1/chat/conversations/{id}` lấy tiêu đề, trạng thái ghim và thư mục theo ID, kể cả khi hội thoại nằm ngoài các danh sách đã tải. Khung soạn giữ quy tắc gửi và xác nhận hiện tại, đồng thời hiển thị tên ảnh đã gửi khi tin nhắn trả về dữ liệu đính kèm. Lịch sử và Bộ nhớ có điều hướng chung.

## Tải tệp thẳng vào Kho

Thành viên có quyền ghi tài nguyên của space tải tệp lên bằng `POST /api/v1/assets/uploads` (nhận URL PUT đã ký), gửi tệp tới URL đó, rồi `POST /api/v1/assets` với `uploadId` và `fileName` để lưu. Thẻ Tệp của Kho có nút **Tải lên** làm các bước này: chọn hoặc thả nhiều tệp, gửi lần lượt, xem tiến độ, thử lại hoặc bỏ, và thanh dung lượng đã dùng.

Dòng tài nguyên được ghi trước, tệp được đánh dấu giữ ngay sau đó ở nền. Kho tệp không trả lời thì việc đánh dấu được thử lại trong khoảng một ngày; trả tệp của tài nguyên đã xóa hẳn về diện hết hạn được thử lại trong một tuần.

Ca sử dụng: lưu ảnh, video, âm thanh, tài liệu để dùng lại mà không phải chạy quy trình; tìm theo tên không cần dấu; tải về đúng tên; chuyển vào thùng rác, khôi phục hoặc xóa hẳn.

Giới hạn:

- Nhận PNG, JPG, JPEG, WebP, MP4, MOV, MP3, WAV, M4A, PDF, DOCX, PPTX. Trần dung lượng từng tệp theo loại như đầu vào lượt chạy.
- Nội dung tệp luôn được kiểm tra khớp với đuôi tên. Tệp Office có mật khẩu hoặc định dạng cũ bị từ chối.
- Tổng tệp tải thẳng của một space tối đa `FLOWCORTEX_ASSETS_UPLOAD_MAX_BYTES_PER_SPACE` (mặc định 5 GB), tính cả tệp trong thùng rác. Vượt trần trả 409 `asset.uploadQuotaExceeded`.
- Tài liệu chỉ có tên và liên kết tải về, không xem trước và không dùng làm thành phần của thực thể.
- Lưu lại cùng một `uploadId` trả về đúng tài nguyên đã tạo (200).

## Kiểm thử đại diện

- Tải ảnh, PDF, DOCX, PPTX lên, tìm không dấu, tải về đúng tên; các trường hợp từ chối, vượt trần và thiếu quyền. [API tải lên](../../../backend/boot/app/src/test/java/com/flowcortex/app/asset/AssetUploadsIT.java)
- Trần dung lượng khi lưu song song và ràng buộc của bảng. [Lược đồ](../../../backend/boot/app/src/test/java/com/flowcortex/app/asset/AssetLibrarySchemaIT.java)
- Lỗi ở từng bước lưu không để lại tài nguyên hỏng. [Dịch vụ tải lên](../../../backend/modules/asset/src/test/java/com/flowcortex/asset/application/AssetUploadsTest.java)
- Đánh dấu giữ tệp sau khi ghi dòng, bỏ qua dòng đã xóa hẳn, thời gian thử lại. [Đánh dấu giữ](../../../backend/modules/asset/src/test/java/com/flowcortex/asset/application/LibraryFileKeptListenerTest.java) · [Thử lại](../../../backend/modules/asset/src/test/java/com/flowcortex/asset/application/AssetRetryPoliciesTest.java)
- Xóa hẳn tệp tải thẳng trả tệp về diện hết hạn. [Thùng rác](../../../backend/boot/app/src/test/java/com/flowcortex/app/asset/AssetTrashProviderIT.java)

- Tải thêm tài nguyên, chọn hàng loạt bằng bàn phím và giữ focus khi bỏ chọn. [Tải thêm](../../../frontend/src/features/assets/AssetsPage.test.tsx#L181) · [Chọn hàng loạt](../../../frontend/src/features/assets/AssetsPage.test.tsx#L451) · [Focus sau khi bỏ chọn](../../../frontend/src/features/assets/AssetsPage.test.tsx#L494)
- Xem thông tin, thẻ và liên kết nguồn của tệp. [Chi tiết tài nguyên](../../../frontend/src/features/assets/AssetDetailPage.test.tsx#L129)
- Tải tệp lên Kho: chọn và thả tệp, lý do từ chối trước khi gửi, hàng đợi, tiến độ, thử lại, đăng xuất và thanh dung lượng. [Hộp tải lên](../../../frontend/src/features/assets/components/UploadDialog.test.tsx) · [Hàng đợi](../../../frontend/src/features/assets/uploadQueue.test.ts) · [Quy tắc tệp](../../../frontend/src/features/assets/uploadRules.test.ts) · [Thanh dung lượng](../../../frontend/src/features/assets/components/UsageMeter.test.tsx)
- Mở menu thẻ thực thể bằng bàn phím, hủy rồi xác nhận chuyển vào thùng rác. [Menu thực thể](../../../frontend/src/features/entities/EntitiesPage.test.tsx#L193)
- Hai thẻ của Kho: mở bằng địa chỉ, giữ bộ lọc, bàn phím và cờ tắt. [Thẻ Kho](../../../frontend/src/features/assets/libraryTabs.test.tsx)
- Địa chỉ Drive cũ và nút Quay lại. [Chuyển hướng](../../../frontend/src/features/assets/DriveRedirect.test.tsx)
- Các địa chỉ Drive đã bỏ trả 404; Lịch sử kết quả vẫn trả lời. [Địa chỉ đã bỏ](../../../backend/boot/app/src/test/java/com/flowcortex/app/drive/DriveRetiredRoutesIT.java)
- Mở hội thoại trong thư mục từ URL, cập nhật tiêu đề và thông tin thư mục sau thao tác, và giới hạn đọc theo chủ sở hữu. [Mở bằng URL](../../../frontend/src/features/chat/ChatPage.test.tsx#L65) · [Làm mới thông tin](../../../frontend/src/features/chat/useConversations.test.tsx#L59) · [Kiểm tra quyền sở hữu](../../../backend/boot/app/src/test/java/com/flowcortex/app/chat/ChatFolderIT.java#L147)
