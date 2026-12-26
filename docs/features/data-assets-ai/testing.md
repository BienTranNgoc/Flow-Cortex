# Kiểm thử dữ liệu, tài nguyên và trò chuyện AI

Danh mục ca tiêu biểu cho [UC-DAA-01](README.md#uc-daa-01--duyệt-lọc-và-quản-lý-tài-nguyên-trong-kho) đến [UC-DAA-04](README.md#uc-daa-04--khởi-tạo-và-điều-hướng-hội-thoại-trò-chuyện-ai). Ghi kết quả theo [hướng dẫn kiểm thử](../../TESTING.md).

## Unit test

### DAA-UT-01

- **Use case:** UC-DAA-02
- **Mục tiêu:** Quy trình `AssetUploads` ghi dòng tài nguyên cùng sự kiện giữ tệp trong một giao dịch và không để lại tài nguyên hỏng khi bất kỳ bước nào lỗi.
- **Điều kiện & dữ liệu:** Mock `MediaJobs`, `SpaceAssetStore`, `ApplicationEventPublisher` trong `AssetUploadsTest`.
- **Bước:** Chạy các kịch bản thành công, lỗi kho media, vượt hạn mức và trùng `uploadId`.
- **Kết quả mong đợi:** Bảo toàn thứ tự thao tác và tính nhất quán dữ liệu khi lỗi.
- **Bằng chứng:** [`AssetUploadsTest`](../../../backend/modules/asset/src/test/java/com/flowcortex/asset/application/AssetUploadsTest.java#L75).

### DAA-UT-02

- **Use case:** UC-DAA-02
- **Mục tiêu:** Bộ lắng nghe `LibraryFileKeptListener` xác nhận giữ tệp cho dòng đang tồn tại, bỏ qua dòng đã xóa hẳn, để lỗi kho lưu trữ thoát ra để thử lại, và chính sách thử lại khớp khoảng 1 ngày (giữ tệp) / 1 tuần (hết hạn tệp đã xóa).
- **Điều kiện & dữ liệu:** `LibraryFileKeptListenerTest` và `AssetRetryPoliciesTest`.
- **Bước:** Chạy các trường hợp tồn tại, đã xóa hẳn, lỗi `MediaStoreUnavailableException` và chính sách retry.
- **Kết quả mong đợi:** Gọi `media.confirmDriveFile` đúng điều kiện và giữ nguyên thời hạn thử lại theo thiết kế.
- **Bằng chứng:** [`LibraryFileKeptListenerTest`](../../../backend/modules/asset/src/test/java/com/flowcortex/asset/application/LibraryFileKeptListenerTest.java#L27) · [`AssetRetryPoliciesTest`](../../../backend/modules/asset/src/test/java/com/flowcortex/asset/application/AssetRetryPoliciesTest.java).

## Component test

### DAA-CT-01

- **Use case:** UC-DAA-01
- **Mục tiêu:** Trên trang Kho (`/assets`), tải thêm tài nguyên phân trang, chọn hàng loạt bằng bàn phím và giữ đúng tiêu điểm khi bỏ chọn.
- **Điều kiện & dữ liệu:** Thành phần `AssetsPage`.
- **Bước:** Thao tác tải thêm, chọn nhiều mục và bỏ chọn bằng bàn phím trong `AssetsPage.test.tsx`.
- **Kết quả mong đợi:** Nạp nối tiếp tài nguyên, chọn hàng loạt chuẩn xác và không làm mất focus.
- **Bằng chứng:** [Tải thêm](../../../frontend/src/features/assets/AssetsPage.test.tsx#L181) · [Chọn hàng loạt](../../../frontend/src/features/assets/AssetsPage.test.tsx#L451) · [Focus sau khi bỏ chọn](../../../frontend/src/features/assets/AssetsPage.test.tsx#L494).

### DAA-CT-02

- **Use case:** UC-DAA-01
- **Mục tiêu:** Trang chi tiết tài nguyên (`/assets/:assetId`) hiển thị đầy đủ thông tin, thẻ và liên kết nguồn tới lượt chạy hoặc quy trình khi có ID.
- **Điều kiện & dữ liệu:** Thành phần `AssetDetailPage`.
- **Bước:** Render chi tiết tài nguyên có metadata và ID nguồn trong `AssetDetailPage.test.tsx`.
- **Kết quả mong đợi:** Hiển thị đủ thẻ và liên kết nguồn chính xác.
- **Bằng chứng:** [`AssetDetailPage.test.tsx`](../../../frontend/src/features/assets/AssetDetailPage.test.tsx#L129).

### DAA-CT-03

- **Use case:** UC-DAA-02
- **Mục tiêu:** Luồng tải tệp lên Kho: chọn/thả nhiều tệp, báo lý do từ chối trước khi gửi, xếp hàng gửi lần lượt có tiến độ, thử lại, dừng khi đăng xuất và hiển thị thanh dung lượng space.
- **Điều kiện & dữ liệu:** `UploadDialog`, `uploadQueue`, `uploadRules` và `UsageMeter`.
- **Bước:** Chạy bốn bộ kiểm thử tải lên phía frontend.
- **Kết quả mong đợi:** Lọc đúng tệp hợp lệ, chạy hàng đợi tuần tự và hiển thị dung lượng chính xác.
- **Bằng chứng:** [`UploadDialog.test.tsx`](../../../frontend/src/features/assets/components/UploadDialog.test.tsx) · [`uploadQueue.test.ts`](../../../frontend/src/features/assets/uploadQueue.test.ts) · [`uploadRules.test.ts`](../../../frontend/src/features/assets/uploadRules.test.ts) · [`UsageMeter.test.tsx`](../../../frontend/src/features/assets/components/UsageMeter.test.tsx).

### DAA-CT-04

- **Use case:** UC-DAA-01
- **Mục tiêu:** Hai thẻ Kho (**Tệp** và **Lịch sử kết quả**) hỗ trợ mở từ URL, giữ bộ lọc, điều hướng bàn phím, ẩn thanh thẻ khi cờ tắt, và chuyển hướng đúng địa chỉ cũ `/drive` cùng nút Quay lại.
- **Điều kiện & dữ liệu:** `libraryTabs.test.tsx` và `DriveRedirect.test.tsx`.
- **Bước:** Chuyển tab, kiểm tra URL `/drive` và `/drive?tab=memory`, kiểm tra trạng thái cờ tắt.
- **Kết quả mong đợi:** Điều hướng và bảo toàn trạng thái bộ lọc chính xác.
- **Bằng chứng:** [`libraryTabs.test.tsx`](../../../frontend/src/features/assets/libraryTabs.test.tsx) · [`DriveRedirect.test.tsx`](../../../frontend/src/features/assets/DriveRedirect.test.tsx).

### DAA-CT-05

- **Use case:** UC-DAA-03
- **Mục tiêu:** Trên `/entities`, mở menu thao tác của thẻ thực thể bằng bàn phím, hủy rồi xác nhận chuyển vào thùng rác.
- **Điều kiện & dữ liệu:** Thành phần `EntitiesPage`.
- **Bước:** Mở menu thẻ bằng bàn phím, chọn xóa, bấm hủy rồi thực hiện xác nhận lại.
- **Kết quả mong đợi:** Chỉ gửi yêu cầu xóa vào thùng rác khi người dùng xác nhận.
- **Bằng chứng:** [`EntitiesPage.test.tsx`](../../../frontend/src/features/entities/EntitiesPage.test.tsx#L193).

### DAA-CT-06

- **Use case:** UC-DAA-04
- **Mục tiêu:** Mở hội thoại nằm trong thư mục trực tiếp từ URL (`/chat/:conversationId`) và làm mới tiêu đề cùng thông tin thư mục sau thao tác cập nhật.
- **Điều kiện & dữ liệu:** `ChatPage.test.tsx` và `useConversations.test.tsx`.
- **Bước:** Truy cập hội thoại qua URL và thực hiện thao tác đổi tiêu đề/thư mục.
- **Kết quả mong đợi:** Hiển thị đúng tiêu đề, trạng thái ghim, thư mục và đồng bộ danh sách sau sửa.
- **Bằng chứng:** [Mở bằng URL](../../../frontend/src/features/chat/ChatPage.test.tsx#L65) · [Làm mới thông tin](../../../frontend/src/features/chat/useConversations.test.tsx#L59).

## Integration test

### DAA-IT-01

- **Use case:** UC-DAA-02
- **Mục tiêu:** Luồng HTTP tải thẳng ảnh, PDF, DOCX, PPTX lên Kho (cấp URL, PUT lên kho đối tượng thật, lưu tài nguyên), tìm kiếm không dấu, tải về đúng tên, từ chối tệp giả đuôi/mật khẩu, từ chối vượt trần dung lượng và thiếu quyền.
- **Điều kiện & dữ liệu:** Ứng dụng Spring Boot đầy đủ với MinIO/S3 và PostgreSQL trong `AssetUploadsIT`.
- **Bước:** Chạy toàn bộ bộ kiểm thử `AssetUploadsIT`.
- **Kết quả mong đợi:** Lưu, tìm, tải về và các nhánh từ chối hoạt động đúng đặc tả.
- **Bằng chứng:** [`AssetUploadsIT`](../../../backend/boot/app/src/test/java/com/flowcortex/app/asset/AssetUploadsIT.java).

### DAA-IT-02

- **Use case:** UC-DAA-02
- **Mục tiêu:** Kiểm tra ràng buộc lược đồ bảng `space_asset` và trần dung lượng 5 GB khi nhiều yêu cầu lưu chạy song song.
- **Điều kiện & dữ liệu:** PostgreSQL thật trong `AssetLibrarySchemaIT`.
- **Bước:** Thực hiện lưu song song sát ngưỡng dung lượng và các ghi vi phạm ràng buộc.
- **Kết quả mong đợi:** Không vượt trần dung lượng khi chạy đồng thời và mọi ràng buộc DB được giữ vững.
- **Bằng chứng:** [`AssetLibrarySchemaIT`](../../../backend/boot/app/src/test/java/com/flowcortex/app/asset/AssetLibrarySchemaIT.java).

### DAA-IT-03

- **Use case:** UC-DAA-02
- **Mục tiêu:** Xóa vĩnh viễn tệp tải thẳng khỏi thùng rác trả tệp về diện hết hạn để dọn dẹp kho lưu trữ.
- **Điều kiện & dữ liệu:** Tệp `source = library` đã chuyển vào thùng rác trong `AssetTrashProviderIT`.
- **Bước:** Thực hiện xóa vĩnh viễn qua provider thùng rác.
- **Kết quả mong đợi:** Tệp được gỡ nhãn giữ và đưa về chính sách hết hạn.
- **Bằng chứng:** [`AssetTrashProviderIT`](../../../backend/boot/app/src/test/java/com/flowcortex/app/asset/AssetTrashProviderIT.java).

### DAA-IT-04

- **Use case:** UC-DAA-01
- **Mục tiêu:** Các tuyến API Drive đã loại bỏ trả `404`, trong khi API Lịch sử kết quả vẫn phục vụ bình thường.
- **Điều kiện & dữ liệu:** Ứng dụng Spring Boot trong `DriveRetiredRoutesIT`.
- **Bước:** Gọi các địa chỉ Drive cũ và tuyến Lịch sử kết quả.
- **Kết quả mong đợi:** Tuyến cũ trả `404`; Lịch sử kết quả trả `200`.
- **Bằng chứng:** [`DriveRetiredRoutesIT`](../../../backend/boot/app/src/test/java/com/flowcortex/app/drive/DriveRetiredRoutesIT.java).

### DAA-IT-05

- **Use case:** UC-DAA-04
- **Mục tiêu:** Giới hạn đọc hội thoại và thư mục trò chuyện theo đúng chủ sở hữu.
- **Điều kiện & dữ liệu:** Hai thành viên khác nhau trong `ChatFolderIT`.
- **Bước:** Thành viên thứ hai cố đọc hội thoại thuộc thư mục của thành viên thứ nhất.
- **Kết quả mong đợi:** Bị từ chối đúng theo phạm vi sở hữu.
- **Bằng chứng:** [`ChatFolderIT`](../../../backend/boot/app/src/test/java/com/flowcortex/app/chat/ChatFolderIT.java#L147).

## Nghiệm thu thủ công

### DAA-AC-01

- **Use case:** UC-DAA-01, UC-DAA-02, UC-DAA-03, UC-DAA-04
- **Trạng thái:** Chưa tự động hóa (kiểm tra đối chiếu giao diện desktop theo Figma 04-Data-AI và luồng kéo thả thực tế trên trình duyệt).
- **Mục tiêu:** Xác nhận kéo thả nhiều tệp hỗn hợp (ảnh, PDF, DOCX) vào Kho, gắn ảnh vừa tải vào Thực thể, và mở hội thoại trong thư mục từ liên kết chia sẻ nội bộ.
- **Điều kiện & dữ liệu:** Tài khoản thành viên trên môi trường bật đầy đủ Kho, Thực thể, Trò chuyện và MinIO.
- **Bước:** Kéo thả tệp lên `/assets`, kiểm tra thanh dung lượng và tải về; tạo thực thể mới trên `/entities` gắn ảnh vừa tải và cuộn trang kiểm tra thanh Lưu/Hủy; mở `/chat/:id` từ URL trực tiếp.
- **Kết quả mong đợi:** Toàn bộ bố cục, tiến độ tải lên, gắn ảnh thực thể và điều hướng hội thoại hoạt động mượt mà.
