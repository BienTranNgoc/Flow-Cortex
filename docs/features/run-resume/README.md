# Thử lại và chạy tiếp lượt chạy

Thành viên chữa một lượt chạy lỗi mà không phải bắt đầu lại từ đầu. Giao diện dùng các tuyến `POST /api/v1/runs/{id}/steps/{stepId}/retry`, `.../reset`, `.../execute` và `POST /api/v1/runs/{id}/retry`; backend bổ sung kiểm tra tín dụng cho thử lại và thực thi một bước, và gắn một `code` máy đọc được vào mỗi từ chối `404` hoặc `409`.

## UC-RUN-RES-01 — Thử lại, đặt lại và thực thi một bước lỗi

- **Tác nhân** — Thành viên là chủ lượt chạy.
- **Điều kiện trước** — Bước ở trạng thái `error` và `failure.retryable` là `true` (**Thử lại** cần thêm `failure.recovery` là `retry`), hoặc bước đang ở `pending` ngay sau bước đã hoàn tất của một lượt chạy lỗi (**Thực thi**). Bước người duyệt và lượt chạy Ad Video không có các nút này.
- **Luồng chính** —
  1. **Thử lại** (`POST /api/v1/runs/{id}/steps/{stepId}/retry`) đưa bước lỗi trở lại hàng đợi với `attempt` tăng thêm 1 và mở lại lượt chạy sang `running`.
  2. **Đặt lại** (`POST /api/v1/runs/{id}/steps/{stepId}/reset`) đưa bước lỗi về `pending` trong khi lượt chạy vẫn giữ trạng thái `error`; sau đó bước đó hiển thị đúng một nút **Thực thi**.
  3. **Thực thi** (`POST /api/v1/runs/{id}/steps/{stepId}/execute`) chạy tiếp bước `pending` kế tiếp của lượt chạy lỗi.
  4. Phản hồi thành công thay thế trực tiếp dữ liệu lượt chạy trong bộ nhớ đệm `['runs', id]` và làm mới số dư tín dụng. Trong lúc đang gửi, cả ba nút bị khóa (`aria-busy="true"`) để không gửi yêu cầu thứ hai.
- **Luồng thay thế** — Nếu công tắc tín dụng đang tắt, thân tùy chọn `{"acknowledgeCost": true}` vẫn được chấp nhận và hoạt động như không truyền thân.
- **Ngoại lệ** — Mỗi từ chối mang một `code` máy đọc được (bảng lỗi S5-1 đến S5-19, song ngữ Việt/Anh): bước không còn lỗi hoặc lượt chạy đã đổi trạng thái (`workflow.run.notFailed`, `workflow.run.notResumable`, `workflow.runStep.notPending`, `workflow.runStep.notNext`) thì giao diện đọc lại lượt chạy; bước không thể thử lại (`workflow.runStep.notRetryable`) ẩn nút Thử lại và giữ Đặt lại; hết lượt thử ẩn cả hai; tệp đầu vào hết hạn mời bắt đầu lượt chạy mới; lượt chạy hoặc bước không tồn tại/của người khác (`404` `workflow.run.notFound`, `workflow.runStep.notFound`) hiển thị khối lỗi.
- **Kết quả** — Bước lỗi được thử lại (`attempt + 1`) hoặc đặt lại về `pending` rồi thực thi tiếp cho tới khi hoàn tất.
- **Kiểm thử liên quan** — [RUN-RES-IT-02](testing.md#run-res-it-02), [RUN-RES-IT-03](testing.md#run-res-it-03), [RUN-RES-CT-01](testing.md#run-res-ct-01), [RUN-RES-CT-03](testing.md#run-res-ct-03), [RUN-RES-CT-04](testing.md#run-res-ct-04), [RUN-RES-CT-05](testing.md#run-res-ct-05).

## UC-RUN-RES-02 — Kiểm tra tín dụng trước khi thử lại hoặc thực thi

- **Tác nhân** — Thành viên là chủ lượt chạy.
- **Điều kiện trước** — Thành viên bấm **Thử lại** hoặc **Thực thi** trên một bước hợp lệ và tính năng tín dụng đang bật.
- **Luồng chính** — Sau khi kiểm tra hợp lệ trạng thái (từ chối trạng thái luôn ưu tiên trước kiểm tra tín dụng) và trước khi xếp bước lại hàng đợi, máy chủ gọi `RunStartGuards.checkDefs` cho đúng định nghĩa bước đó. Nếu đủ số dư (hoặc số dư dương kèm `{"acknowledgeCost": true}`), bước được xếp hàng đợi ngay. Thao tác **Đặt lại** không kiểm tra tín dụng.
- **Luồng thay thế** — Khi số dư dương nhưng nhỏ hơn giá bước, API trả `402` kèm số credit thiếu; giao diện hiển thị nút **Run anyway**, và chỉ khi thành viên bấm nút đó mới gửi lại yêu cầu kèm `{"acknowledgeCost": true}` để xếp bước chạy tiếp. Khi tín dụng tắt, bỏ qua kiểm tra số dư.
- **Ngoại lệ** — Khi số dư bằng `0` (không dương), API luôn từ chối `402` (`INSUFFICIENT_CREDITS`) ngay cả khi gửi `acknowledgeCost: true`, giữ nguyên bước ở trạng thái `error` và giao diện hiện liên kết nạp tín dụng tới `/profile`. Lượt chạy của thành viên khác trả `404`.
- **Kết quả** — Thành viên biết rõ thiếu bao nhiêu credit trước khi chạy lại bước và không thể khởi chạy bước khi ví không còn số dư dương.
- **Kiểm thử liên quan** — [RUN-RES-UT-01](testing.md#run-res-ut-01), [RUN-RES-IT-01](testing.md#run-res-it-01), [RUN-RES-CT-01](testing.md#run-res-ct-01), [RUN-RES-CT-03](testing.md#run-res-ct-03).

## UC-RUN-RES-03 — Thử lại cả lượt chạy từ một bước

- **Tác nhân** — Thành viên là chủ lượt chạy.
- **Điều kiện trước** — Lượt chạy đã kết thúc (`completed`, `error` hoặc `cancelled`) và không phải lượt Ad Video.
- **Luồng chính** — Thành viên bấm nút **Retry run** (cạnh nút dừng trên trang chi tiết lượt chạy), chọn bước bắt đầu từ danh sách **From step** (chỉ liệt kê các bước mà mọi bước đứng trước đều đã hoàn tất) và gửi `POST /api/v1/runs/{id}/retry` với `{"fromStepOrder": N}` (tùy chọn). Backend tạo một lượt chạy mới sao chép/tái sử dụng đầu ra của các bước đã hoàn tất trước `fromStepOrder` (giữ nguyên lượt chạy cũ không đổi) và giao diện mở trang lượt mới tại `/workflows/{workflowId}/runs/{newRunId}`.
- **Luồng thay thế** — Khi không gửi `fromStepOrder`, backend tự chọn bước phù hợp để tái sử dụng các bước đã hoàn tất trước đó.
- **Ngoại lệ** — Lượt chạy chưa kết thúc trả `409` (`workflow.run.notFinished`); `fromStepOrder` ngoài phạm vi hoặc có bước trước chưa hoàn tất trả `422` (`WORKFLOW_RETRY_FROM_INVALID` trên trường `fromStepOrder`, hiển thị ngay dưới danh sách chọn); thiếu tín dụng trả `402`; lượt của người khác trả `404` (`workflow.run.notFound`).
- **Kết quả** — Một lượt chạy mới được tạo và hoàn tất nhanh hơn nhờ tái sử dụng đầu ra của các bước đã thành công.
- **Kiểm thử liên quan** — [RUN-RES-IT-03](testing.md#run-res-it-03), [RUN-RES-CT-02](testing.md#run-res-ct-02), [RUN-RES-MT-01](testing.md#run-res-mt-01).

## Mã máy đọc được của các từ chối

Quyết định ngày 2026-12-04: giao diện không suy luận nguyên nhân `409` từ trạng thái bộ nhớ đệm. `ConflictException` và `NotFoundException` mang trường `code` tùy chọn theo khóa thông báo, bao gồm:

- `workflow.run.notFailed`, `workflow.run.notResumable`, `workflow.run.notFinished`, `workflow.run.notFound`
- `workflow.runStep.notFound`, `workflow.runStep.notPending`, `workflow.runStep.notRetryable`, `workflow.runStep.notNext`
- `WORKFLOW_RETRY_FROM_INVALID` (`422`), `INSUFFICIENT_CREDITS` (`402`)

Bảng lỗi ở giao diện (`errorMap`) ánh xạ trực tiếp theo `code` (song ngữ Việt/Anh), dùng trạng thái HTTP và tuyến làm dự phòng, và dùng `problemDetailOf` cho mã lạ.

## Sơ đồ use case

![Use case thử lại và chạy tiếp lượt chạy](diagrams/images/use-case.svg)

[Nguồn PlantUML](diagrams/source/use-case.puml)

## Sơ đồ hoạt động

![Hoạt động thử lại bước lỗi, đặt lại, thực thi và thử lại lượt chạy](diagrams/images/activity.svg)

[Nguồn PlantUML](diagrams/source/activity.puml)

## Sơ đồ tuần tự

![Tuần tự kiểm tra tín dụng và phục hồi bước hoặc lượt chạy](diagrams/images/sequence.svg)

[Nguồn PlantUML](diagrams/source/sequence.puml)

## Sơ đồ lớp miền

Không áp dụng sơ đồ lớp miền riêng cho nhóm `run-resume`. Chức năng này là tập thao tác chuyển trạng thái và kiểm tra điều kiện phục hồi trên các thực thể cốt lõi sẵn có của engine workflow (`WorkflowRun`, `RunStep` với `attempt` và `reused_from_step_id` trong [ERD](../../ERD.md)), kết hợp bộ kiểm tra dùng chung `RunStartGuards` và trường `code` trên `ConflictException` / `NotFoundException`, không tạo ra thực thể miền hay quan hệ lớp miền độc lập mới.

## Kiểm thử

Danh mục chi tiết từng ca kiểm thử Unit, Component, Integration và Thủ công nằm tại [testing.md](testing.md):

- **Unit test (backend):** [RUN-RES-UT-01](testing.md#run-res-ut-01).
- **Component test (frontend):** [RUN-RES-CT-01](testing.md#run-res-ct-01) đến [RUN-RES-CT-05](testing.md#run-res-ct-05).
- **Integration test (backend):** [RUN-RES-IT-01](testing.md#run-res-it-01) đến [RUN-RES-IT-03](testing.md#run-res-it-03).
- **Nghiệm thu thủ công:** [RUN-RES-MT-01](testing.md#run-res-mt-01).
