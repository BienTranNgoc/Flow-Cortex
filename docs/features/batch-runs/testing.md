# Kiểm thử chạy hàng loạt

Danh mục ca tiêu biểu cho [UC-BATCH-01](README.md#uc-batch-01--bắt-đầu-một-lượt-chạy-hàng-loạt) đến [UC-BATCH-04](README.md#uc-batch-04--tạm-dừng-tiếp-tục-hủy-chạy-lại-dòng-thất-bại). Ghi kết quả thực tế theo [hướng dẫn kiểm thử](../../TESTING.md).

## Integration test

### BATCH-IT-01

- **UC** — UC-BATCH-02
- **Mục tiêu** — Danh sách `/api/v1/batches` sắp mới nhất trước, chỉ gồm lô của người gọi, lọc đúng theo `workflowId`, theo `status` và kết hợp cả hai.
- **Điều kiện & Dữ liệu** — `BatchRunsEndpointsIT` với nhiều lô của nhiều thành viên ở nhiều trạng thái.
- **Bước** — Gọi `GET /api/v1/batches` không lọc và có từng bộ lọc.
- **Kết quả mong đợi** — Chỉ trả lô của người gọi đúng thứ tự và khớp tiêu chí lọc.
- **Bằng chứng** — [listIsNewestFirstAndOwnOnly](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/BatchRunsEndpointsIT.java#L226) · [listFiltersByWorkflowAlone](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/BatchRunsEndpointsIT.java#L250) · [listFiltersByStatusAlone](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/BatchRunsEndpointsIT.java#L264) · [listFiltersByWorkflowAndStatusTogether](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/BatchRunsEndpointsIT.java#L279)

### BATCH-IT-02

- **UC** — UC-BATCH-02
- **Mục tiêu** — Lọc `workflowId` của người khác trả trang rỗng (không bao giờ `403`/`404`); `status` ngoài 5 trạng thái batch (như `failed`) trả `400` nêu `status` bằng tiếng Anh và tiếng Việt.
- **Điều kiện & Dữ liệu** — `BatchRunsEndpointsIT` với `Accept-Language: en` và `vi`.
- **Bước** — Gửi yêu cầu lọc `workflowId` người khác và `status=failed`.
- **Kết quả mong đợi** — Trang rỗng cho `workflowId` người khác; `400 errors.status` đúng ngôn ngữ.
- **Bằng chứng** — [anotherMembersWorkflowIdGivesAnEmptyPageNeverA403Or404](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/BatchRunsEndpointsIT.java#L295) · [listStatusOutsideTheFiveBatchStatusesIs400NamingStatusInEnglishAndVietnamese](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/BatchRunsEndpointsIT.java#L316)

### BATCH-IT-03

- **UC** — UC-BATCH-01
- **Mục tiêu** — Workflow có bước đầu nhận tệp/media (`fetch_video`, v.v.) bị `422 workflow.batch.textInputOnly` và không lưu gì; lô thứ 6 chưa hoàn thành của một thành viên trả `409`.
- **Điều kiện & Dữ liệu** — `BatchRunsEndpointsIT`.
- **Bước** — Tạo lô trên workflow nhận media và tạo lô thứ 6 khi đã có 5 lô đang chạy/tạm dừng.
- **Kết quả mong đợi** — Từ chối `422` và `409` đúng mã, không ghi dữ liệu rác.
- **Bằng chứng** — [firstStepFetchVideoWorkflowRecordsItsRealBatchAnswer](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/BatchRunsEndpointsIT.java#L342) · [mediaFirstWorkflowIs422TextInputOnly](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/BatchRunsEndpointsIT.java#L114) · [sixthUnfinishedBatchIs409](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/BatchRunsEndpointsIT.java#L155)

### BATCH-IT-04

- **UC** — UC-BATCH-04
- **Mục tiêu** — Chạy lại dòng thất bại tạo đúng một lô con gắn `parentBatchId` rồi lần chạy lại thứ hai trả `409 alreadyRetried`; chạy lại lô đang chạy trả `409`; không có dòng thất bại trả `422`.
- **Điều kiện & Dữ liệu** — `BatchRunsEndpointsIT`.
- **Bước** — Gọi `POST /retry` trên các lô hoàn tất có lỗi, đã chạy lại, đang chạy và không có lỗi.
- **Kết quả mong đợi** — Chỉ tạo đúng một lô con liên kết và từ chối mọi trường hợp không hợp lệ.
- **Bằng chứng** — [retryCreatesOneLinkedChildThen409AlreadyRetried](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/BatchRunsEndpointsIT.java#L559) · [retryOfARunningBatchIs409AndWithoutFailuresIs422](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/BatchRunsEndpointsIT.java#L589)

### BATCH-IT-05

- **UC** — UC-BATCH-02
- **Mục tiêu** — Truy vấn phân trang lọc theo workflow/trạng thái không bao giờ vượt chủ sở hữu; với 5.000 lô của một chủ sở hữu, một trang 20 dòng tốn đúng 2 câu lệnh SQL và dùng chỉ mục `idx_batch_run_owner_created` không có nút `Sort`.
- **Điều kiện & Dữ liệu** — `BatchRunRepositoryIT` với 5.000 bản ghi và kiểm tra `EXPLAIN (FORMAT JSON)`.
- **Bước** — Đo số câu lệnh SQL và kế hoạch thực thi truy vấn.
- **Kết quả mong đợi** — Đúng 2 câu lệnh, quét chỉ mục không sinh `Sort`.
- **Bằng chứng** — [aBatchPageFiltersByWorkflowAloneAndWithStatusAndNeverCrossesOwners](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/BatchRunRepositoryIT.java#L525) · [aFilteredPageOfAFiveThousandBatchOwnerCostsTwoStatementsAndWalksTheOwnerIndexWithoutASort](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/BatchRunRepositoryIT.java#L554)

## Component test

Các tệp kiểm thử nằm dưới `frontend/src/features/batches/`.

### BATCH-CT-01

- **UC** — UC-BATCH-01
- **Mục tiêu** — Quy tắc đầu vào phía client: bỏ dòng trống, ranh giới 500/501 dòng, 10000/10001 ký tự mỗi dòng, 2.000.000/2.000.001 ký tự tệp, concurrency 1..10, chỉ gửi một trong `rows`/`content`, định dạng `csv`/`json`/`jsonl` và `skipFirstLine`.
- **Điều kiện & Dữ liệu** — `batchInputRules.test.ts`.
- **Bước** — Kiểm tra từng hàm xác thực và tạo payload.
- **Kết quả mong đợi** — Chặn chính xác các ngưỡng vượt giới hạn và sinh payload sạch.
- **Bằng chứng** — [batchInputRules.test.ts](../../../frontend/src/features/batches/batchInputRules.test.ts)

### BATCH-CT-02

- **UC** — UC-BATCH-01
- **Mục tiêu** — `BatchStartDialog` hỗ trợ dán dòng, tải tệp có `skipFirstLine`, chặn vượt giới hạn, bàn phím Enter/Escape trả tiêu điểm, `402` "Run anyway" gửi `acknowledgeCost: true`, `409` liên kết `/runs/batches`, `422 textInputOnly` ẩn nút và chỉ hiện với workflow `text`.
- **Điều kiện & Dữ liệu** — `BatchStartDialog.test.tsx`.
- **Bước** — Thao tác hai tab và mô phỏng các mã lỗi phản hồi.
- **Kết quả mong đợi** — Đúng điều khiển, truy cập bàn phím và xử lý lỗi.
- **Bằng chứng** — [BatchStartDialog.test.tsx](../../../frontend/src/features/batches/BatchStartDialog.test.tsx)

### BATCH-CT-03

- **UC** — UC-BATCH-02
- **Mục tiêu** — `BatchesPage` lọc theo `workflowId` và 5 trạng thái batch, hiện thanh tiến độ HTML đúng số dòng, xử lý tải/lỗi/rỗng/phân trang, ưu tiên tuyến tĩnh trước `runs/:runId` và hiển thị tab Chạy hàng loạt.
- **Điều kiện & Dữ liệu** — `BatchesPage.test.tsx`, `BatchRoutes.test.tsx`, `RunHistoryBatchesLink.test.tsx`.
- **Bước** — Render trang danh sách và kiểm tra tuyến điều hướng.
- **Kết quả mong đợi** — Đúng bộ lọc, tiến độ và định tuyến.
- **Bằng chứng** — [BatchesPage.test.tsx](../../../frontend/src/features/batches/BatchesPage.test.tsx#L21) · [BatchRoutes.test.tsx](../../../frontend/src/features/batches/BatchRoutes.test.tsx) · [RunHistoryBatchesLink.test.tsx](../../../frontend/src/features/batches/RunHistoryBatchesLink.test.tsx)

### BATCH-CT-04

- **UC** — UC-BATCH-03, UC-BATCH-04
- **Mục tiêu** — `BatchDetailPage` hiển thị đúng nút theo 5 trạng thái, dừng polling khi kết thúc, thông báo `aria-live`, lý do tự tạm dừng kèm nạp credit, vô hiệu nút khi `alreadyRetried`, xử lý `409`/`402`/`422`/`404`, xác nhận gửi lại tin và hộp thoại hủy.
- **Điều kiện & Dữ liệu** — `BatchDetailPage.test.tsx`.
- **Bước** — Kiểm tra ma trận 5 trạng thái và các tương tác điều khiển.
- **Kết quả mong đợi** — Mọi trạng thái và nhánh lỗi khớp đặc tả.
- **Bằng chứng** — [BatchDetailPage.test.tsx](../../../frontend/src/features/batches/BatchDetailPage.test.tsx)

### BATCH-CT-05

- **UC** — UC-BATCH-03
- **Mục tiêu** — Hook `useBatches` polling đúng mốc 5000 ms (không ở 4999 ms), dừng sau `completed`, tiếp tục khi `paused`, ghi kết quả thao tác vào cache và tìm lô con qua `parentBatchId`.
- **Điều kiện & Dữ liệu** — `useBatches.test.ts` với đồng hồ giả.
- **Bước** — Kiểm tra chu kỳ polling và cập nhật cache.
- **Kết quả mong đợi** — Đúng nhịp 5 giây và đồng bộ cache.
- **Bằng chứng** — [useBatches.test.ts](../../../frontend/src/features/batches/useBatches.test.ts)

### BATCH-CT-06

- **UC** — UC-BATCH-01 đến UC-BATCH-04
- **Mục tiêu** — Kiểm tra bảng ánh xạ lỗi S4-1 đến S4-20 bằng tiếng Anh và tiếng Việt.
- **Điều kiện & Dữ liệu** — `errorMap.test.ts`.
- **Bước** — Ánh xạ toàn bộ 20 trường hợp lỗi.
- **Kết quả mong đợi** — Đủ bản dịch hai ngôn ngữ và hành động hồi phục đúng.
- **Bằng chứng** — [errorMap.test.ts](../../../frontend/src/features/batches/errorMap.test.ts)

### BATCH-CT-07

- **UC** — UC-BATCH-01, UC-BATCH-03
- **Mục tiêu** — Kiểm tra trợ năng: `progressbar` có đủ `aria-valuemin`/`valuemax`/`valuenow`/tên, ô tệp gắn nhãn và Tab tới được, mục tiêu chạm chuẩn, bảng dòng cuộn ngang có `tabindex="0"` và hàng nút tự xuống dòng.
- **Điều kiện & Dữ liệu** — `batchesA11y.test.tsx`.
- **Bước** — Kiểm tra ARIA, bàn phím và CSS.
- **Kết quả mong đợi** — Đạt đầy đủ yêu cầu trợ năng.
- **Bằng chứng** — [batchesA11y.test.tsx](../../../frontend/src/features/batches/batchesA11y.test.tsx)

## Nghiệm thu thủ công

### BATCH-MT-01

- **UC** — UC-BATCH-01 đến UC-BATCH-04
- **Trạng thái** — Chưa tự động hóa (nghiệm thu thủ công trên trình duyệt).
- **Mục tiêu** — Kiểm tra `BatchStartDialog`, `/runs/batches` và `/runs/batches/:batchId` ở độ rộng 375 px và 1920 px, bao gồm dán 500 dòng.
- **Điều kiện** — Trang chi tiết workflow đã gắn `BatchSlot` (`WorkflowAfterStart`).
- **Bước** — Mở hộp thoại, danh sách và chi tiết ở hai độ rộng màn hình.
- **Kết quả mong đợi** — Không cuộn ngang toàn trang, nút cao tối thiểu 44 px, bảng dòng cuộn gọn trong vùng của nó.
