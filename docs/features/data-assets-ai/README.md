# Dữ liệu, tài nguyên và trò chuyện AI

Thành viên dùng **Kho** (`/assets`) để lưu và xem tệp cùng lịch sử kết quả, dùng **Thực thể** (`/entities/*`) để quản lý dữ liệu thương hiệu/sản phẩm/nhân vật/giọng nói tái sử dụng, và dùng **Trò chuyện** (`/chat/*`) để mô tả yêu cầu hoặc xác nhận quy trình do Nodi gợi ý. Lịch sử kết quả trong Kho và Trò chuyện hiển thị theo các công tắc tính năng hiện có. Các mẫu desktop nằm trong [Figma 04-Data-AI](https://www.figma.com/design/KUYFs1mIACGwzKSpspH9BN?node-id=4022-2).

## UC-DAA-01 — Duyệt, lọc và quản lý tài nguyên trong Kho

- **Tác nhân** — Thành viên đã đăng nhập (thuộc space sở hữu tài nguyên).
- **Điều kiện trước** — Thành viên mở `/assets` (hoặc `/assets/:assetId`).
- **Luồng chính** —
  1. Trang Kho gồm hai thẻ: **Tệp** và **Lịch sử kết quả** (`/assets?tab=history`).
  2. Ở thẻ **Tệp**, thành viên tìm kiếm theo tên không cần dấu, lọc theo loại media, xem theo nhóm, tải thêm trang, chọn hàng loạt (hỗ trợ bàn phím và giữ tiêu điểm khi bỏ chọn), mở menu thao tác (tải về đúng tên, chuyển vào thùng rác) hoặc mở chi tiết `/assets/:assetId` để xem trình xem cạnh metadata và liên kết đến lượt chạy hoặc quy trình gốc (nếu có ID tương ứng).
  3. Ở thẻ **Lịch sử kết quả**, thành viên xem kết quả bước cuối có đầu ra của mỗi lượt chạy đã hoàn thành (gồm cả văn bản), hỗ trợ tìm kiếm, lọc, sắp xếp, ghim và ẩn kết quả.
- **Luồng thay thế** — Khi công tắc tính năng lịch sử kết quả tắt, trang chỉ hiện danh sách tệp và không hiện thanh thẻ. Các địa chỉ cũ `/drive` tự chuyển sang `/assets` (thẻ Tệp) và `/drive?tab=memory` chuyển sang `/assets?tab=history`. Việc ẩn một mục ở Lịch sử kết quả không làm thay đổi lượt chạy hay tệp trong Kho.
- **Ngoại lệ** — Các tuyến API Drive cũ đã loại bỏ trả `404` (trong khi Lịch sử kết quả vẫn hoạt động). Tài liệu (`PDF`, `DOCX`, `PPTX`) chỉ hiển thị tên và liên kết tải về, không có xem trước và không chọn làm thành phần của thực thể.
- **Kết quả** — Thành viên quản lý tập trung toàn bộ tệp đầu ra, tệp tải lên và lịch sử kết quả trong cùng một không gian.
- **Kiểm thử liên quan** — [DAA-CT-01](testing.md#daa-ct-01), [DAA-CT-02](testing.md#daa-ct-02), [DAA-CT-04](testing.md#daa-ct-04), [DAA-IT-04](testing.md#daa-it-04).

## UC-DAA-02 — Tải tệp thẳng vào Kho

- **Tác nhân** — Thành viên có quyền ghi tài nguyên trong space.
- **Điều kiện trước** — Space bật lưu trữ tài nguyên, dịch vụ media đang hoạt động và dung lượng tệp tải thẳng của space chưa vượt `FLOWCORTEX_ASSETS_UPLOAD_MAX_BYTES_PER_SPACE` (mặc định 5 GB, tính cả tệp trong thùng rác).
- **Luồng chính** —
  1. Thành viên mở hộp **Tải lên** tại thẻ Tệp, chọn hoặc kéo thả một hay nhiều tệp (`PNG`, `JPG`, `JPEG`, `WebP`, `MP4`, `MOV`, `MP3`, `WAV`, `M4A`, `PDF`, `DOCX`, `PPTX`).
  2. Với từng tệp lần lượt trong hàng đợi, giao diện gọi `POST /api/v1/assets/uploads` nhận URL `PUT` đã ký và `uploadId`, tải tệp trực tiếp lên kho lưu trữ đối tượng (`PUT` có tiến độ), rồi gọi `POST /api/v1/assets` với `uploadId` và `fileName`.
  3. Backend kiểm tra nội dung khớp đuôi tệp và hạn mức dung lượng space trong giao dịch, ghi bản ghi `space_asset` (`source = library`) rồi phát sự kiện nền `LibraryFileKept` để xác nhận giữ tệp (`MediaJobs.confirmDriveFile`).
- **Luồng thay thế** — Gửi lại `POST /api/v1/assets` với cùng `uploadId` đã lưu trả về `200` cùng đúng tài nguyên đã tạo mà không tạo trùng. Nếu kho tệp tạm gián đoạn, việc đánh dấu giữ tệp được thử lại tự động trong khoảng 1 ngày (bỏ qua nếu dòng đã bị xóa hẳn); khi xóa hẳn tệp tải thẳng khỏi thùng rác, việc trả tệp về diện hết hạn được thử lại trong 1 tuần.
- **Ngoại lệ** — Tệp sai định dạng, vượt trần dung lượng theo loại, nội dung không khớp đuôi, hoặc tệp Office có mật khẩu/định dạng cũ bị từ chối trước hoặc tại bước lưu. Tổng dung lượng space vượt trần (kể cả khi nhiều yêu cầu lưu song song) trả `409` (`asset.uploadQuotaExceeded`). Thiếu quyền ghi space bị từ chối; đăng xuất dừng hàng đợi tải lên; lỗi từng bước không để lại bản ghi tài nguyên hỏng.
- **Kết quả** — Tệp được lưu vào Kho độc lập với mọi lượt chạy, tìm kiếm được không dấu và cập nhật thanh dung lượng đã dùng.
- **Kiểm thử liên quan** — [DAA-UT-01](testing.md#daa-ut-01), [DAA-UT-02](testing.md#daa-ut-02), [DAA-IT-01](testing.md#daa-it-01), [DAA-IT-02](testing.md#daa-it-02), [DAA-IT-03](testing.md#daa-it-03), [DAA-CT-03](testing.md#daa-ct-03).

## UC-DAA-03 — Quản lý Thực thể tái sử dụng

- **Tác nhân** — Thành viên đã đăng nhập.
- **Điều kiện trước** — Thành viên mở `/entities/*`.
- **Luồng chính** — Thành viên xem danh sách 4 loại thực thể (`brand`, `product`, `character`, `voice`), lọc theo thẻ và danh mục, tạo hoặc sửa thực thể (biểu mẫu luôn giữ thanh Lưu/Hủy trong tầm nhìn khi cuộn), xem chi tiết gồm 3 vùng **Tổng quan**, **Phiên bản** và **Lượt chạy**, hoặc mở menu trên từng thẻ (hỗ trợ bàn phím) để sửa hay chuyển vào thùng rác sau bước xác nhận.
- **Luồng thay thế** — Bấm hủy ở hộp thoại xác nhận chuyển thùng rác giữ nguyên thực thể.
- **Ngoại lệ** — Tài liệu (`document`) trong Kho không thể gắn làm thành phần (`part`) của thực thể; trùng `handle` trên thực thể đang sống trong cùng space bị từ chối.
- **Kết quả** — Dữ liệu thực thể, phiên bản lịch sử và thành phần media liên kết sẵn sàng để tái sử dụng cho nhiều quy trình.
- **Kiểm thử liên quan** — [DAA-CT-05](testing.md#daa-ct-05), [DAA-AC-01](testing.md#daa-ac-01).

## UC-DAA-04 — Khởi tạo và điều hướng hội thoại Trò chuyện AI

- **Tác nhân** — Thành viên đã đăng nhập.
- **Điều kiện trước** — Công tắc trò chuyện đang bật và thành viên mở `/chat/*`.
- **Luồng chính** — Thành viên dùng sidebar để mở hội thoại mới, quản lý thư mục, xem phiên đã ghim, điều hướng chung sang Lịch sử và Bộ nhớ. Khi mở một hội thoại trực tiếp từ URL (kể cả khi hội thoại nằm trong thư mục hoặc ngoài danh sách đã tải), giao diện gọi `GET /api/v1/chat/conversations/{id}` để đọc tiêu đề, trạng thái ghim và thông tin thư mục. Trong khung soạn, thành viên gửi tin nhắn, xem tên ảnh đính kèm đã gửi và xác nhận quy trình do Nodi gợi ý (xem chi tiết các luồng trong [Trò chuyện](../member-chat/README.md)).
- **Luồng thay thế** — Sau khi đổi tiêu đề hoặc di chuyển thư mục, thông tin hội thoại ở sidebar và đầu trang được làm mới đồng bộ.
- **Ngoại lệ** — Mở hội thoại thuộc sở hữu thành viên khác bị từ chối theo phạm vi chủ sở hữu (`404`).
- **Kết quả** — Thành viên điều hướng trơn tru giữa các hội thoại, thư mục, lịch sử và quy trình được gợi ý.
- **Kiểm thử liên quan** — [DAA-CT-06](testing.md#daa-ct-06), [DAA-IT-05](testing.md#daa-it-05).

## Giới hạn tải tệp thẳng vào Kho

- Định dạng hỗ trợ: `PNG`, `JPG`, `JPEG`, `WebP`, `MP4`, `MOV`, `MP3`, `WAV`, `M4A`, `PDF`, `DOCX`, `PPTX`. Trần dung lượng từng tệp áp dụng theo loại như đầu vào lượt chạy.
- Nội dung tệp luôn được kiểm tra khớp đuôi tên; tệp Office đặt mật khẩu hoặc định dạng cũ bị từ chối.
- Hạn mức tổng tệp tải thẳng của một space: `FLOWCORTEX_ASSETS_UPLOAD_MAX_BYTES_PER_SPACE` (mặc định 5 GB), tính cả tệp trong thùng rác; vượt trần trả `409` `asset.uploadQuotaExceeded`.
- Tài liệu chỉ có tên và liên kết tải về, không xem trước và không dùng làm thành phần của thực thể.
- Lưu lại cùng một `uploadId` trả về `200` với đúng tài nguyên đã tạo.

## Sơ đồ use case

![Use case dữ liệu, tài nguyên và trò chuyện AI](diagrams/images/use-case.svg)

[Nguồn PlantUML](diagrams/source/use-case.puml)

## Sơ đồ hoạt động

![Hoạt động tải tệp vào Kho, quản lý thực thể và trò chuyện AI](diagrams/images/activity.svg)

[Nguồn PlantUML](diagrams/source/activity.puml)

## Sơ đồ tuần tự

![Tuần tự tải tệp thẳng vào Kho và mở hội thoại theo URL](diagrams/images/sequence.svg)

[Nguồn PlantUML](diagrams/source/sequence.puml)

## Sơ đồ lớp miền

![Các lớp miền của tính năng tải tệp và quản lý Kho tài nguyên](diagrams/images/domain-class.svg)

Sơ đồ mô tả các lớp miền trong module `asset` và `media` phục vụ lưu trữ và vòng đời tệp Kho: `AssetUploads`, `NewSpaceAsset`, `StoredDriveFile`, `LibraryFileKept`, `SpaceAssetStore` và `MediaJobs`. [Nguồn PlantUML](diagrams/source/domain-class.puml) · [ERD](../../ERD.md#space-entities-v20261126501)

## Kiểm thử

Danh mục chi tiết từng ca kiểm thử Unit, Component, Integration và Thủ công nằm tại [testing.md](testing.md):

- **Unit test (backend):** [DAA-UT-01](testing.md#daa-ut-01), [DAA-UT-02](testing.md#daa-ut-02).
- **Component test (frontend):** [DAA-CT-01](testing.md#daa-ct-01) đến [DAA-CT-06](testing.md#daa-ct-06) (tiêu biểu: [Tải thêm](../../../frontend/src/features/assets/AssetsPage.test.tsx#L181)).
- **Integration test (backend):** [DAA-IT-01](testing.md#daa-it-01) đến [DAA-IT-05](testing.md#daa-it-05).
- **Nghiệm thu thủ công:** [DAA-AC-01](testing.md#daa-ac-01).
