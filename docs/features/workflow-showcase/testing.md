# Kiểm thử ảnh bìa và kết quả mẫu của quy trình

Danh mục ca tiêu biểu cho [UC-WF-SC-01](README.md#uc-wf-sc-01--chọn-ảnh-bìa), [UC-WF-SC-02](README.md#uc-wf-sc-02--ghim-kết-quả-mẫu) và [UC-WF-SC-03](README.md#uc-wf-sc-03--xem-ảnh-bìa-và-kết-quả-mẫu). Ghi kết quả thực tế theo [hướng dẫn kiểm thử](../../TESTING.md).

## Unit test

### WF-SC-UT-01

- **UC** — UC-WF-SC-02
- **Mục tiêu** — Kiểm tra `WorkflowShowcases` và `SampleInputGuard`: từ chối khi kết quả đổi sau bản xem trước, từ chối tệp có nội dung trùng tệp tải lên, từ chối kết quả lặp lại đầu vào (kể cả sau chuẩn hóa Unicode/JSON) hoặc lặp lại một câu trả lời/tệp của biểu mẫu.
- **Điều kiện & Dữ liệu** — `WorkflowShowcasesTest` với `SampleInputGuard` và `PrivateEntryGuard`.
- **Bước** — Chạy các ca kiểm tra mã băm, tệp và văn bản trong `WorkflowShowcasesTest`.
- **Kết quả mong đợi** — Mọi trường hợp vi phạm bị từ chối đúng `409`/`422`; người xem thường không nhận `coverAssetId` và `sampleRunId`.
- **Bằng chứng** — [WorkflowShowcasesTest](../../../backend/modules/workflow/src/test/java/com/flowcortex/workflow/application/WorkflowShowcasesTest.java#L96)

## Component test

### WF-SC-CT-01

- **UC** — UC-WF-SC-01, UC-WF-SC-02, UC-WF-SC-03
- **Mục tiêu** — Kiểm tra giao diện chọn/gỡ ảnh bìa, xem trước và ghim kết quả mẫu, xử lý `409` khi kết quả đã đổi, hiển thị trên thẻ và xử lý liên kết hỏng.
- **Điều kiện & Dữ liệu** — Các component showcase trong `frontend/src/features/workflow/showcase/`.
- **Bước** — Chọn ảnh bìa, gỡ ảnh bìa, xem trước, ghim thành công và ghim gặp xung đột `409`.
- **Kết quả mong đợi** — Cập nhật ảnh bìa/mẫu đúng vai trò và hiển thị bản xem trước mới khi `409`.
- **Bằng chứng** — [showcase.test.tsx](../../../frontend/src/features/workflow/showcase/showcase.test.tsx)

## Integration test

### WF-SC-IT-01

- **UC** — UC-WF-SC-01, UC-WF-SC-03
- **Mục tiêu** — Ảnh bìa hiển thị với người xem (không lộ `coverAssetId`), tự biến mất khi ảnh gốc vào Thùng rác.
- **Điều kiện & Dữ liệu** — Workflow công khai và tài sản ảnh thuộc chủ sở hữu trong `space_asset`.
- **Bước** — Đặt ảnh bìa, đọc showcase bằng tài khoản người xem, sau đó đánh dấu `deleted_at` cho tài sản ảnh và đọc lại.
- **Kết quả mong đợi** — Người xem nhận `coverUrl`, không nhận `coverAssetId`; sau khi xóa tài sản, `coverUrl` về `null`.
- **Bằng chứng** — [theCoverShowsToReadersAndDisappearsWithTheAsset](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/WorkflowShowcaseIT.java#L56)

### WF-SC-IT-02

- **UC** — UC-WF-SC-02, UC-WF-SC-03
- **Mục tiêu** — Kết quả mẫu chỉ hiển thị kết quả mà không lộ đầu vào hay `runId`, tự ẩn khi lượt chạy bị xóa hoặc khi mục kho dữ liệu mà lượt chạy đã đọc bị tắt chia sẻ.
- **Điều kiện & Dữ liệu** — Lượt chạy hoàn tất có đầu vào bí mật và lượt chạy đọc mục `workflow_data_store`.
- **Bước** — Ghim kết quả mẫu, đọc bằng người xem, xóa lượt chạy; lặp lại kịch bản bật/tắt `readable_by_runners` của kho dữ liệu.
- **Kết quả mong đợi** — Phản hồi không chứa đầu vào hay `runId`; xóa lượt chạy hoặc tắt chia sẻ kho dữ liệu làm ẩn kết quả mẫu ngay.
- **Bằng chứng** — [theSampleShowsTheResultWithoutTheInputAndDisappearsWithTheRun](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/WorkflowShowcaseIT.java#L72) · [aSampleOfARunThatReadADataStoreEntryShowsOnlyWhileTheEntryIsMarked](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/WorkflowShowcaseIT.java#L89)

### WF-SC-IT-03

- **UC** — UC-WF-SC-01, UC-WF-SC-02
- **Mục tiêu** — Chỉ chủ sở hữu được đổi ảnh bìa/kết quả mẫu; workflow riêng tư không hiện cho người ngoài; từ chối lượt chạy không thuộc chủ sở hữu hoặc chưa hoàn tất; bản sao (`fork`) không mang theo ảnh bìa và kết quả mẫu.
- **Điều kiện & Dữ liệu** — Workflow công khai, riêng tư, lượt chạy chưa xong và thao tác fork.
- **Bước** — Gọi API đặt ảnh bìa/mẫu bằng nhiều vai trò và kiểm tra kết quả sau khi fork.
- **Kết quả mong đợi** — Trả đúng `403`/`404`/`409`; bản sao không kế thừa ảnh bìa hay mẫu.
- **Bằng chứng** — [WorkflowShowcaseIT](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/WorkflowShowcaseIT.java)

### WF-SC-IT-04

- **UC** — UC-WF-SC-02
- **Mục tiêu** — Chỉ ghim và hiển thị đúng bản đã xem trước khớp `contentHash`; kết quả sửa sau khi xem trước bị từ chối `409`; từ chối ghim thiếu mã băm hoặc ghim tệp tải lên.
- **Điều kiện & Dữ liệu** — Lượt chạy hoàn tất bị thay đổi nội dung giữa lúc xem trước và lúc ghim.
- **Bước** — Gọi xem trước lấy `contentHash`, sửa kết quả lượt chạy, gọi ghim với mã băm cũ rồi xem trước và ghim lại.
- **Kết quả mong đợi** — Ghim bằng mã băm cũ trả `409 Conflict`; ghim bằng mã băm mới thành công `200 OK`.
- **Bằng chứng** — [onlyThePreviewedResultIsPinnedAndShown](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/WorkflowShowcaseIT.java#L105)
