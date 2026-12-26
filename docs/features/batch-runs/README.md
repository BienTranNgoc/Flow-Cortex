# Chạy hàng loạt (batch runs)

Thành viên chạy một workflow dạng văn bản (hoặc biểu mẫu không có tệp) một lần cho mỗi dòng: dán các dòng hoặc tải tệp `csv`, `json`, `jsonl`, rồi theo dõi tiến độ, tạm dừng, tiếp tục, hủy và chạy lại các dòng thất bại. Tab **Chạy hàng loạt** trong thanh điều hướng **Lượt chạy & Vận hành** mở `/runs/batches`; chọn một lô để mở chi tiết `/runs/batches/:batchId`.

Giao diện nằm trong `frontend/src/features/batches/`. Thành phần `BatchSlot` (nút **Run a batch** và liên kết **View batches**) được gắn vào trang chi tiết workflow sau biểu mẫu bắt đầu qua `WorkflowAfterStart`.

## UC-BATCH-01 — Bắt đầu một lượt chạy hàng loạt

- **Tác nhân** — Thành viên xem được workflow có `startInput` là `text` (trừ Ad Video).
- **Điều kiện trước** — Thành viên đã đăng nhập, xem được workflow hợp lệ và đang có ít hơn 5 lượt chạy hàng loạt chưa hoàn thành.
- **Luồng chính** — Bấm **Run a batch** mở hộp thoại `<dialog>` gốc có hai tab (`role="tab"`, điều hướng phím mũi tên; Enter mở, Escape đóng trả tiêu điểm về nút gốc): **Paste rows** (bỏ dòng trống, gửi `rows`) và **Upload file** (đọc tệp `csv`/`json`/`jsonl` thành văn bản, tùy chọn **Skip the first line** gửi `skipFirstLine: true`, gửi `content` và `format`, không gửi `rows`). Thành viên đặt tên (≤ 200 ký tự), chọn `concurrency` (1–10, mặc định 1) và tùy chọn xác nhận chi phí rồi gửi `POST /api/v1/workflows/{id}/batches`. Khi nhận `201`, giao diện mở `/runs/batches/{id}`.
- **Luồng thay thế** — Khi `402` với số dư credit dương, khối credit chung cho phép chọn **Run anyway** gửi lại cùng thân với `acknowledgeCost: true`.
- **Ngoại lệ** — Vượt 500 dòng, dòng > 10.000 ký tự, tệp > 2.000.000 ký tự hoặc `concurrency` ngoài 1–10 bị chặn phía client ([batchInputRules.ts](../../../frontend/src/features/batches/batchInputRules.ts)). `409 workflow.batch.tooManyActive` nêu giới hạn 5 và liên kết `/runs/batches`; `422 workflow.batch.textInputOnly`, `400` Ad Video và `404` giải thích trong hộp thoại rồi ẩn nút sau khi đóng; `503` báo tạm chưa bắt đầu được kèm **Retry**.
- **Kết quả** — Tạo mới `BatchRun` (`running`) kèm tối đa 500 bản ghi `BatchRunRow` (`pending`) và mở trang chi tiết.
- **Kiểm thử** — [BATCH-IT-03](testing.md#batch-it-03) · [BATCH-CT-01](testing.md#batch-ct-01) · [BATCH-CT-02](testing.md#batch-ct-02) · [BATCH-CT-06](testing.md#batch-ct-06) · [BATCH-CT-07](testing.md#batch-ct-07)

## UC-BATCH-02 — Xem danh sách các lượt chạy

- **Tác nhân** — Thành viên.
- **Điều kiện trước** — Thành viên đã đăng nhập và mở `/runs/batches`.
- **Luồng chính** — Gọi `GET /api/v1/batches?workflowId=&status=&page=&size=20` (mới nhất trước, chỉ gồm lô của người gọi). Bộ lọc `workflowId` đọc từ URL; bộ lọc `status` gồm năm trạng thái batch (`running`, `paused`, `completed`, `completed_with_errors`, `cancelled`, không bao giờ có `failed`). Mỗi thẻ hiển thị tên, workflow, trạng thái, thời điểm tạo và thanh tiến độ `completedRows / totalRows`.
- **Luồng thay thế** — Khung chờ, khối lỗi có **Retry**, trạng thái rỗng `"You have not run a batch yet."`. Khi lọc `?workflowId=W` mà trống (kể cả workflow của người khác, vì backend luôn trả trang rỗng thay vì `403`/`404`), hiện `"No batches for this workflow."` kèm liên kết `"Show all batches"`.
- **Ngoại lệ** — `status` ngoài 5 giá trị hợp lệ trả `400 errors.status` (tiếng Anh và tiếng Việt).
- **Kết quả** — Thành viên tra cứu và mở nhanh chi tiết các lô của mình.
- **Kiểm thử** — [BATCH-IT-01](testing.md#batch-it-01) · [BATCH-IT-02](testing.md#batch-it-02) · [BATCH-IT-05](testing.md#batch-it-05) · [BATCH-CT-03](testing.md#batch-ct-03)

## UC-BATCH-03 — Theo dõi chi tiết và polling

- **Tác nhân** — Thành viên sở hữu lượt chạy hàng loạt.
- **Điều kiện trước** — Mở `/runs/batches/:batchId` của lô thuộc sở hữu.
- **Luồng chính** — Hiển thị trạng thái, thanh tiến độ `role="progressbar"` (`aria-valuemin="0"`, `aria-valuemax = totalRows`, `aria-valuenow = completed + failed + cancelled`) kèm năm bộ đếm, lý do tự tạm dừng (`member`, `insufficientCredits` kèm liên kết nạp credit, `unavailable`) hoặc hủy (`member`, `workflowUnavailable`, `ownerInactive`), và bảng dòng có lọc theo trạng thái (50 dòng/trang) kèm đầu vào, trạng thái, lỗi và liên kết tới lượt chạy con. Khi trạng thái là `running` hoặc `paused`, trang tự polling lại lượt chạy và bảng dòng mỗi **5.000 ms** (không gọi ở 4.999 ms), dừng khi kết thúc và tạm ngừng khi tab ẩn; thay đổi tiến độ được đọc trong vùng `aria-live="polite"` (ví dụ `"4 of 10 rows completed"`, theo [ARCHITECTURE.md](../../ARCHITECTURE.md)).
- **Luồng thay thế** — Lô đã kết thúc không còn polling tự động.
- **Ngoại lệ** — `404 workflow.batch.notFound` hiện khối lỗi có liên kết về `/runs/batches` và không có **Retry**.
- **Kết quả** — Tiến độ từng dòng được cập nhật kịp thời, dễ truy cập và tiết kiệm tài nguyên.
- **Kiểm thử** — [BATCH-CT-04](testing.md#batch-ct-04) · [BATCH-CT-05](testing.md#batch-ct-05) · [BATCH-CT-07](testing.md#batch-ct-07)

## UC-BATCH-04 — Tạm dừng, tiếp tục, hủy, chạy lại dòng thất bại

- **Tác nhân** — Thành viên sở hữu lượt chạy hàng loạt.
- **Điều kiện trước** — Mở trang chi tiết của lô thuộc sở hữu ở trạng thái cho phép thao tác tương ứng.
- **Luồng chính** — **Pause** (chỉ khi `running`); **Resume** (chỉ khi `paused`); **Cancel batch** (khi `running`/`paused`, qua hộp thoại xác nhận gốc có tiêu điểm mặc định ở **Keep running**, Escape giữ lượt chạy); **Retry failed rows** (chỉ khi đã kết thúc, có ít nhất một dòng thất bại và chưa từng chạy lại). Mỗi thao tác ghi ngay kết quả vào bộ nhớ đệm; `201` của **Retry failed rows** mở trang chi tiết của lô con mới có `parentBatchId`.
- **Luồng thay thế** — Khi nhận `422 DELIVERY_REPEAT_UNCONFIRMED` (có dòng lỗi đã gửi hoặc có thể đã gửi kết quả), trang hỏi xác nhận và nút **Send them again** gửi lại với `acknowledgeRepeat: true`.
- **Ngoại lệ** — Bảng ánh xạ S4-1 đến S4-20 nằm tại [errorMap.ts](../../../frontend/src/features/batches/errorMap.ts): `409` của pause/resume/cancel tải lại lô và nêu trạng thái hiện tại; `409 alreadyRetried` vô hiệu nút chạy lại; `422 workflow.batch.noFailedRows` gỡ nút Retry; `402` khi chạy lại chỉ hiện liên kết nạp credit (không có "Run anyway"). Các `404`/`409`/`503` không mang `code` được phân biệt theo tuyến, `finishedAt` và lô con theo `parentBatchId` (không dựa trên chuỗi `detail`; `404` của Retry luôn hiểu là lô không tồn tại S4-10).
- **Kết quả** — Thành viên kiểm soát trọn vòng đời lô và chỉ chạy lại đúng một lần các dòng thất bại.
- **Kiểm thử** — [BATCH-IT-04](testing.md#batch-it-04) · [BATCH-CT-04](testing.md#batch-ct-04) · [BATCH-CT-06](testing.md#batch-ct-06) · [BATCH-MT-01](testing.md#batch-mt-01)

## Giới hạn và hiệu năng cơ sở dữ liệu

- **Giới hạn**: Tối đa **500 dòng** mỗi lô; mỗi dòng tối đa **10.000 ký tự**; nội dung tệp tối đa **2.000.000 ký tự**; tên tối đa **200 ký tự**; `concurrency` từ **1 đến 10** (mặc định 1); tối đa **5 lô chưa xong** mỗi thành viên; mỗi lô chỉ **chạy lại một lần**; chỉ áp dụng cho workflow có `startInput` là `text` và không phải Ad Video.
- **Cơ sở dữ liệu**: Bộ lọc `workflowId` và `status` không cần migration mới. Với 5.000 lô của một chủ sở hữu, một trang lọc 20 dòng tốn đúng 2 câu lệnh SQL (trang và đếm) và `EXPLAIN (FORMAT JSON)` dùng chỉ mục `idx_batch_run_owner_created` không có nút `Sort` ([BatchRunRepositoryIT](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/BatchRunRepositoryIT.java#L554)).

## Sơ đồ use case

![Use case chạy hàng loạt](diagrams/images/use-case.svg)

[Nguồn PlantUML](diagrams/source/use-case.puml)

## Sơ đồ hoạt động

![Activity chạy hàng loạt](diagrams/images/activity.svg)

[Nguồn PlantUML](diagrams/source/activity.puml)

## Sơ đồ tuần tự

![Sequence tạo lô, polling 5 giây và chạy lại dòng thất bại](diagrams/images/sequence.svg)

[Nguồn PlantUML](diagrams/source/sequence.puml)

## Sơ đồ lớp miền

![Các lớp miền chạy hàng loạt](diagrams/images/domain-class.svg)

Sơ đồ mô tả thực thể `BatchRun` (liên kết chạy lại `parentBatchId` 0..1), tối đa 500 dòng `BatchRunRow` (`sourceRowIndex`, `retryOfRunId`) và lượt chạy thực thi `WorkflowRun`. [Nguồn PlantUML](diagrams/source/domain-class.puml)

## Kiểm thử

Danh mục chi tiết các ca kiểm thử nằm tại [testing.md](testing.md).

**Ca tự động tiêu biểu** — [Trang lọc 5.000 lô chỉ tốn 2 câu lệnh SQL và không sinh Sort](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/BatchRunRepositoryIT.java#L554) · [Chạy lại tạo đúng một lô con rồi trả 409 alreadyRetried](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/BatchRunsEndpointsIT.java#L559).
