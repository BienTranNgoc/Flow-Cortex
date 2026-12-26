# Lịch sử chạy và mục chờ duyệt

Tại [`/runs`](../../../frontend/src/App.tsx#L253), thành viên theo dõi toàn bộ lượt chạy của mình, lọc theo quy trình và trạng thái, xem số liệu tổng hợp, quản lý từng lượt chạy (đổi tên, gắn sao, xóa mềm, xuất CSV) và xử lý các tác vụ đang chờ phê duyệt.

## UC-RUNHIST-01 — Xem, lọc lịch sử lượt chạy và tóm tắt kết quả

- **Tác nhân** — Thành viên đã đăng nhập.
- **Điều kiện trước** — Thành viên đăng nhập hợp lệ và mở `/runs`.
- **Luồng chính** —
  1. Giao diện gọi [`GET /api/v1/runs`](../../openapi.yaml#L12978), `GET /api/v1/runs/workflows` (giữ cả tên quy trình đã xóa để lọc lịch sử cũ) và `GET /api/v1/runs/usage-summary` (mặc định 30 ngày, giới hạn `1..365`).
  2. Tỉ lệ thành công được tính trực tiếp bằng `completed / runs` từ cùng một phản hồi `usage-summary` (tính cả lượt đã xóa mềm trong khoảng ngày); nếu phản hồi cũ thiếu `completed`, hiển thị dấu gạch ngang (`—`).
  3. Tab **Cần duyệt** lọc theo `status=waiting_approval` và tự làm mới số lượt chờ mỗi **15 giây** khi số đếm lớn hơn 0, và mỗi **60 giây** khi bằng 0 hoặc chưa có số đếm.
  4. Giao diện gọi `GET /api/v1/assets/run-results` để hiển thị số tệp và ảnh thu nhỏ của từng lượt đã hoàn tất. Khi tệp đang được đăng ký (`registration = pending`), hàng hiển thị «Đang lưu tệp…» và tự hỏi lại mỗi **5 giây** riêng cho các lượt `pending` (giữ nguyên URL ảnh đã ký của lượt `done`).
- **Luồng thay thế** — Khi một lượt đang chạy chuyển sang hoàn tất, tóm tắt tệp được đọc lại tự động. Lượt chạy Check CV hiển thị liên kết chi tiết và chuẩn hóa tên quy trình trong cùng bảng lịch sử.
- **Ngoại lệ** — Khi `GET /api/v1/assets/run-results` gặp lỗi (ví dụ `503`), bảng lịch sử vẫn giữ nguyên toàn bộ các dòng lượt chạy mà không hiện cảnh báo lỗi phá vỡ trang. Tham số truy vấn sai trả `400 Bad Request` kèm trường lỗi.
- **Kết quả** — Thành viên nắm được tiến độ, tỉ lệ thành công, tệp đầu ra và danh sách mục cần duyệt theo thời gian thực.
- **Kiểm thử liên quan** — [RH-CT-01](testing.md#rh-ct-01), [RH-CT-02](testing.md#rh-ct-02), [RH-CT-03](testing.md#rh-ct-03), [RH-IT-01](testing.md#rh-it-01), [RH-IT-05](testing.md#rh-it-05).

## UC-RUNHIST-02 — Đổi tên, gắn sao, xóa mềm và xuất CSV lịch sử chạy

- **Tác nhân** — Thành viên là chủ lượt chạy.
- **Điều kiện trước** — Thành viên đang xem danh sách lượt chạy thuộc sở hữu của mình tại `/runs`.
- **Luồng chính** —
  1. Thành viên mở menu thao tác của một lượt chạy (hỗ trợ điều hướng phím mũi tên lên/xuống và đóng bằng `Escape` trả focus về nút mở) để đổi tên hoặc gắn/bỏ sao qua `PATCH /api/v1/runs/{id}` (cắt khoảng trắng tiêu đề, cho phép xóa tiêu đề bằng `""` hoặc `null`, giữ nguyên trường không gửi).
  2. Thành viên xóa mềm lượt chạy đã kết thúc qua `DELETE /api/v1/runs/{id}` (`204 No Content`): bản ghi được đánh dấu `deleted_at` (vẫn giữ trong DB cho engine, quản trị và thống kê `usage-summary`) và biến mất khỏi danh sách, trang chi tiết cũng như liên kết tệp đầu ra (`404`).
  3. Thành viên xuất lịch sử ra tệp CSV (`GET /api/v1/runs/export`, giữ nguyên bộ lọc đang chọn): tối đa **1.000 lượt mới nhất**, mã hóa UTF-8 có BOM, kèm header `X-Total-Count` và chống formula injection (thêm nháy đơn trước giá trị bắt đầu bằng `=`).
- **Luồng thay thế** — Xuất CSV với bộ lọc trạng thái chỉ xuất các lượt khớp bộ lọc và trả `X-Total-Count` theo tập đã lọc.
- **Ngoại lệ** — Tiêu đề dài quá 120 ký tự, chứa ký tự xuống dòng, thân rỗng `{}` hoặc `favorite: null` trả `400`. Xóa lượt đang hoạt động (`running`, `waiting_approval`, `cancelling`) bị từ chối `409 Conflict`. Thao tác lên lượt chạy của thành viên khác trả `404`; chưa đăng nhập trả `401`.
- **Kết quả** — Thành viên sắp xếp, đánh dấu, dọn dẹp và xuất dữ liệu lịch sử chạy an toàn theo phạm vi sở hữu.
- **Kiểm thử liên quan** — [RH-CT-04](testing.md#rh-ct-04), [RH-IT-02](testing.md#rh-it-02), [RH-IT-03](testing.md#rh-it-03), [RH-IT-04](testing.md#rh-it-04).

## UC-RUNHIST-03 — Duyệt hoặc từ chối tác vụ đang chờ duyệt

- **Tác nhân** — Thành viên có quyền quyết định trên lượt chạy.
- **Điều kiện trước** — Lượt chạy đang ở trạng thái `waiting_approval` và thành viên mở bảng duyệt (`ApprovalPanel`) của tác vụ có mã `taskId` (khác với `runId`).
- **Luồng chính** — Thành viên giữ nguyên nội dung gốc hoặc chỉnh sửa rồi gửi phê duyệt tới [`POST /api/v1/review-tasks/{taskId}/approve`](../../openapi.yaml#L5161), hoặc từ chối tới [`POST /api/v1/review-tasks/{taskId}/reject`](../../openapi.yaml#L5075). Sau khi quyết định hợp lệ được chấp nhận, bước duyệt hoàn tất và lượt chạy tiếp tục hoặc dừng theo quyết định.
- **Luồng thay thế** — Khi người dùng nhập nội dung sửa mới sau khi bị báo lỗi rỗng, thông báo lỗi và trạng thái `aria-invalid` tự xóa ngay.
- **Ngoại lệ** —
  - Bản sửa chỉ gồm khoảng trắng bị chặn ngay trên giao diện và không gửi yêu cầu duyệt.
  - Máy chủ từ chối nội dung (`422` kèm `errors.reviewedPayload`) hiển thị lỗi ngay tại ô soạn thảo.
  - Thiếu quyền quyết định (`403`), lượt đang dừng (`422` `RUN_STOPPING`) và tác vụ đã có quyết định khác thắng trước (`409`) đều hiển thị thông báo phân biệt rõ ràng.
- **Kết quả** — Tác vụ duyệt chuyển sang trạng thái quyết định cuối cùng và không bị gửi nội dung rỗng hay xung đột âm thầm.
- **Kiểm thử liên quan** — [RH-CT-05](testing.md#rh-ct-05), [RH-AC-01](testing.md#rh-ac-01).

## Quy tắc nghiệp vụ và API chính

- **Nhịp làm mới Cần duyệt:** 15 giây khi số mục chờ > 0; 60 giây khi bằng 0 hoặc chưa có số đếm.
- **Thống kê sử dụng:** `completed / runs` đọc từ cùng phản hồi `GET /api/v1/runs/usage-summary` và tính cả lượt đã xóa mềm trong khoảng ngày được chọn (`1..365`, mặc định 30).
- **Tách định danh duyệt:** thao tác duyệt/từ chối luôn dùng `taskId` của tác vụ duyệt, không dùng `runId`.
- **Xóa mềm và CSV:** chỉ xóa được lượt đã kết thúc; CSV xuất tối đa 1.000 dòng, có UTF-8 BOM và chống formula injection.

## Sơ đồ use case

![Use case lịch sử chạy và mục chờ duyệt](diagrams/images/use-case.svg)

[Nguồn PlantUML](diagrams/source/use-case.puml)

## Sơ đồ hoạt động

![Hoạt động theo dõi lịch sử, làm mới mục chờ và duyệt tác vụ](diagrams/images/activity.svg)

[Nguồn PlantUML](diagrams/source/activity.puml)

## Sơ đồ tuần tự

![Tuần tự tải lịch sử chạy, polling tệp đầu ra và phê duyệt tác vụ](diagrams/images/sequence.svg)

[Nguồn PlantUML](diagrams/source/sequence.puml)

## Sơ đồ lớp miền

Không áp dụng sơ đồ lớp miền riêng cho nhóm `run-history`. Tính năng này khai thác trực tiếp các thực thể cốt lõi đã có của miền thực thi workflow (`WorkflowRun`, `RunStep`, `ReviewTask`, `ScriptRevision` trong [ERD](../../ERD.md) và sơ đồ lớp miền dùng chung của workflow) để hiển thị danh sách, lọc, xuất CSV và gửi quyết định duyệt, không định nghĩa thêm thực thể miền độc lập mới.

## Kiểm thử

Danh mục chi tiết từng ca kiểm thử Component, Integration và Thủ công nằm tại [testing.md](testing.md):

- **Component test (frontend):** [RH-CT-01](testing.md#rh-ct-01) đến [RH-CT-05](testing.md#rh-ct-05) trong [`RunHistoryPage.test.tsx`](../../../frontend/src/features/runHistory/RunHistoryPage.test.tsx) và [`ApprovalPanel.test.tsx`](../../../frontend/src/features/workflow/ApprovalPanel.test.tsx).
- **Integration test (backend):** [RH-IT-01](testing.md#rh-it-01) đến [RH-IT-05](testing.md#rh-it-05) trong [`RunHistoryEndpointsIT.java`](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/RunHistoryEndpointsIT.java).
- **Nghiệm thu thủ công:** [RH-AC-01](testing.md#rh-ac-01).
