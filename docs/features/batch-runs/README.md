# Chạy hàng loạt (batch runs)

Thành viên chạy một workflow dạng văn bản một lần cho mỗi dòng: dán các dòng hoặc tải một tệp `csv`, `json`, `jsonl`, rồi theo dõi tiến độ, tạm dừng, tiếp tục, hủy và chạy lại các dòng thất bại. Tab **Chạy hàng loạt** trong thanh điều hướng **Lượt chạy & Vận hành** mở `/runs/batches`. Chọn một lô để mở chi tiết `/runs/batches/:batchId`.

Backend (các tuyến `/api/v1/workflows/{id}/batches` và `/api/v1/batches...`) đã có từ trước; slice này thêm hai bộ lọc `workflowId` và `status` cho `GET /api/v1/batches` và toàn bộ giao diện trong `frontend/src/features/batches/`. Thành phần `BatchSlot` (nút "Run a batch" và liên kết "View batches") đã xây xong và có test, và đã được gắn vào ô "sau biểu mẫu bắt đầu" của trang workflow bằng `WorkflowAfterStart`.

## Giới hạn

- Tối đa **500 dòng** mỗi lượt; mỗi dòng tối đa **10000 ký tự**; nội dung tệp tối đa **2.000.000 ký tự**; tên tối đa 200 ký tự.
- Số lượt chạy cùng lúc (`concurrency`) từ **1 đến 10**, mặc định 1.
- Mỗi thành viên có tối đa **5 lượt chạy hàng loạt chưa xong** cùng lúc (`409` `workflow.batch.tooManyActive` khi vượt).
- Mỗi lượt chỉ được **chạy lại một lần** (`409` `workflow.batch.alreadyRetried`); lượt chạy lại là một lượt mới có `parentBatchId` trỏ về lượt gốc.
- Chỉ workflow có `startInput` là `text` và không phải Product Video. Workflow bước đầu cần tệp trả `422` `workflow.batch.textInputOnly`.

Giao diện kiểm tra trước mọi giới hạn trên ([batchInputRules.ts](../../../frontend/src/features/batches/batchInputRules.ts)) để không gửi thân yêu cầu chắc chắn bị từ chối; máy chủ vẫn kiểm tra lại.

## UC-BATCH-01 — Bắt đầu một lượt chạy hàng loạt

- **Tác nhân** — Thành viên xem được workflow có `startInput` là `text`, trừ Product Video.
- **Luồng chính** — "Run a batch" mở hộp thoại `<dialog>` gốc với hai tab. "Paste rows": mỗi dòng một mục, dòng trống bị bỏ, thân gửi `rows`. "Upload file": một `input[type=file]` có nhãn hiển thị, đọc tệp thành văn bản, định dạng suy từ đuôi tệp, ô "Skip the first line" gửi `skipFirstLine: true`, thân gửi `content` và `format`, không bao giờ gửi `rows`. Thêm tên, ô chọn số lượt chạy cùng lúc và ô xác nhận chi phí. `201` mở `/runs/batches/{id}`.
- **Luồng thay thế** — 501 dòng, một dòng quá 10000 ký tự, tệp quá 2.000.000 ký tự hoặc số lượt chạy ngoài 1 đến 10: hộp thoại báo lỗi dưới ô tương ứng và không gửi yêu cầu. `402` dùng khối credit chung; "Run anyway" gửi lại cùng thân với `acknowledgeCost: true` (chỉ khi số dư dương). `409` `tooManyActive` nêu giới hạn 5 và liên kết tới `/runs/batches`. `422` `textInputOnly`, `400` Product Video và `404` giải thích trong hộp thoại rồi ẩn nút sau khi đóng. `503` báo "Starting runs is unavailable right now. Try again later." kèm "Retry".
- **Bàn phím** — Enter trên nút mở hộp thoại, Escape đóng và trả tiêu điểm về nút "Run a batch"; tab có `role="tab"` và phím mũi tên.

## UC-BATCH-02 — Xem danh sách các lượt chạy

- **Tác nhân** — Thành viên.
- **Luồng chính** — `GET /api/v1/batches?workflowId=&status=&page=&size=20`, mới nhất trước. Bộ lọc workflow lấy từ tham số `?workflowId` của URL trang; bộ lọc trạng thái gồm năm trạng thái của lượt chạy (`running`, `paused`, `completed`, `completed_with_errors`, `cancelled`), không bao giờ có `failed` (đó là trạng thái của dòng). Mỗi thẻ hiển thị tên, workflow, trạng thái, thời điểm tạo và thanh tiến độ theo `completedRows / totalRows`. Chọn thẻ để mở chi tiết.
- **Luồng thay thế** — Khung chờ, khối lỗi có "Retry", khối rỗng "You have not run a batch yet.". Với `?workflowId=W` mà trang rỗng, dù W chưa có lượt nào hay là workflow của người khác (backend trả trang rỗng, không bao giờ `403` hay `404`), khối rỗng đọc "No batches for this workflow." kèm liên kết "Show all batches" về `/runs/batches`.
- **Quy tắc backend** — `status` ngoài năm giá trị trả `400` với `errors.status` ("status must be running, paused, completed, completed_with_errors or cancelled", đủ tiếng Việt). `workflowId` của người khác chỉ cho trang rỗng.

## UC-BATCH-03 — Theo dõi chi tiết và polling

- **Tác nhân** — Thành viên sở hữu lượt chạy.
- **Luồng chính** — Trang hiện trạng thái, thanh tiến độ `role="progressbar"` (`aria-valuemin="0"`, `aria-valuemax` bằng tổng số dòng, `aria-valuenow` bằng số dòng đã xong gồm hoàn tất, thất bại và hủy) kèm chữ và năm bộ đếm, lý do tạm dừng hoặc hủy bằng lời, rồi bảng dòng có bộ lọc trạng thái dòng, 50 dòng mỗi trang, mỗi dòng có đầu vào, trạng thái, thông báo lỗi và liên kết tới lần chạy.
- **Polling 5 giây** — Khi trạng thái là `running` hoặc `paused`, trang đọc lại lượt chạy và trang dòng đang hiện mỗi **5000 ms** (không đọc ở 4999 ms), dừng khi sang trạng thái kết thúc và không đọc khi tab bị ẩn. Thay đổi được thông báo trong vùng `aria-live="polite"`: số dòng hoàn tất đổi từ 3 sang 4 đọc "4 of 10 rows completed". Quy tắc này nằm ở mục polling của [ARCHITECTURE.md](../../ARCHITECTURE.md).
- **Lý do tự động** — Tạm dừng: `member`, `insufficientCredits` (kèm liên kết nạp credit), `unavailable`. Hủy: `member`, `workflowUnavailable`, `ownerInactive`.
- **Luồng thay thế** — `404` `workflow.batch.notFound` hiện khối lỗi có liên kết về `/runs/batches` và không có "Retry".

## UC-BATCH-04 — Tạm dừng, tiếp tục, hủy, chạy lại dòng thất bại

- **Tác nhân** — Thành viên sở hữu lượt chạy.
- **Luồng chính** — "Pause" chỉ khi `running`; "Resume" chỉ khi `paused`; "Cancel batch" khi `running` hoặc `paused`, qua hộp thoại xác nhận gốc (tiêu điểm khởi đầu ở "Keep running", Escape giữ lượt chạy); "Retry failed rows" chỉ khi lượt chạy đã kết thúc, có ít nhất một dòng thất bại và chưa có lượt chạy lại. Mỗi thao tác ghi câu trả lời vào bộ nhớ đệm của trang. Sau `201` của "Retry failed rows", giao diện mở lượt chạy mới.
- **Từ chối** — Bảng ánh xạ S4-1 đến S4-20 nằm trong [errorMap.ts](../../../frontend/src/features/batches/errorMap.ts). `409` của pause, resume, cancel làm trang đọc lại lượt chạy và nêu trạng thái hiện tại. `422` `workflow.batch.noFailedRows` gỡ nút Retry. `402` khi chạy lại chỉ hiện liên kết nạp credit, không có "Run anyway" vì chạy lại không nhận xác nhận chi phí. `422` `DELIVERY_REPEAT_UNCONFIRMED` khi một dòng thất bại đã gửi hoặc có thể đã gửi tin: trang hỏi, nút "Send them again" gửi lại với `acknowledgeRepeat: true`.
- **Lưu ý ánh xạ** — Các `404`, `409` và `503` của backend không có `code`, nên giao diện phân biệt theo tuyến và theo trạng thái của lượt chạy, không bao giờ theo chữ của `detail`. Ba lỗi `409` của chạy lại (chưa kết thúc, đã chạy lại, đã đủ 5 lượt chưa xong) được tách bằng `finishedAt` của lượt chạy trong bộ nhớ đệm và bằng việc tìm lượt chạy con theo `parentBatchId` trong danh sách cùng workflow. `404` của "Retry failed rows" luôn được hiểu là lượt chạy không tồn tại (S4-10), vì không thể tách với "workflow không còn" (S4-5) khi không có `code`.

## Cơ sở dữ liệu

Bộ lọc `workflowId` và `status` không cần migration. Với 5000 lượt chạy của một chủ sở hữu, một trang lọc 20 dòng tốn đúng 2 câu lệnh (trang và đếm), và `EXPLAIN (FORMAT JSON)` của truy vấn tương đương gọi `idx_batch_run_owner_created` và không có nút `Sort` (quy tắc quyết định D-9 của spec). Test: [aFilteredPageOfAFiveThousandBatchOwnerCostsTwoStatementsAndWalksTheOwnerIndexWithoutASort](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/BatchRunRepositoryIT.java#L554).

## Sơ đồ use case

![Use case chạy hàng loạt](diagrams/images/use-case.svg)

[Nguồn PlantUML](diagrams/source/use-case.puml)

## Sơ đồ hoạt động

![Activity chạy hàng loạt](diagrams/images/activity.svg)

[Nguồn PlantUML](diagrams/source/activity.puml) · [Kiểm thử](testing.md)
