# Bảng điều khiển vận hành

Quản trị viên theo dõi thống kê lượt chạy, các mục cần xử lý ngay, bảng xếp hạng quy trình hoạt động trong 7 ngày và bộ bảng vận hành (`/workflows`, `/runs`, `/workflow-reports`, `/media-jobs`) trong ứng dụng quản trị.

## UC-WF-OPS-01 — Xem thống kê lượt chạy và mục cần xử lý

- **Tác nhân** — Quản trị viên có quyền `workflow.run.view` (và quyền xem yêu cầu hỗ trợ / báo cáo kiểm duyệt tương ứng).
- **Điều kiện trước** — Quản trị viên đăng nhập trang quản trị và mở `/dashboard`.
- **Luồng chính** — Chọn khoảng 7, 14 hoặc 30 ngày để xem biểu đồ lượt chạy hằng ngày qua `GET /api/v1/admin/runs/daily-stats` (nhóm theo ngày tại `Asia/Ho_Chi_Minh`, điền `0` cho ngày trống, hiển thị tổng lượt chạy cùng số lượt `error`). Thẻ **Tổng lượt chạy** và biểu đồ trạng thái dùng chung một phản hồi `GET /api/v1/admin/runs/status-summary` (tính tổng và từng nhóm trạng thái trong một truy vấn; `cancelling` và `cancelled` nằm trong nhóm **Trạng thái khác**). Mục **Cần xử lý ngay** cộng số yêu cầu hỗ trợ đang mở và báo cáo chờ duyệt theo quyền của người xem.
- **Luồng thay thế** — Khi thiếu một số đếm cần thiết (không có quyền hoặc lỗi tải một nguồn), ô **Cần xử lý ngay** hiển thị dấu gạch ngang thay vì số liệu sai lệch.
- **Ngoại lệ** — Khoảng ngày không hợp lệ trả `400`; thiếu quyền trả `403`.
- **Kết quả** — Quản trị viên nắm tổng quan chính xác tình hình chạy và khối lượng chờ xử lý.
- **Kiểm thử** — [WF-OPS-IT-01](testing.md#wf-ops-it-01) · [WF-OPS-IT-02](testing.md#wf-ops-it-02) · [WF-OPS-CT-01](testing.md#wf-ops-ct-01)

## UC-WF-OPS-02 — Xem bảng xếp hạng quy trình 7 ngày

- **Tác nhân** — Quản trị viên có quyền `workflow.workflow.view`.
- **Điều kiện trước** — Quản trị viên mở `/dashboard`.
- **Luồng chính** — Giao diện gọi `GET /api/v1/admin/workflows?sort=runsLast7Days&size=5`. Backend xếp hạng các quy trình chưa bị xóa có lượt chạy trong 7 ngày qua trước khi phân trang, trả tối đa năm quy trình; bảng dùng chính số lượt chạy 7 ngày để hiển thị và vẽ thanh tỷ lệ.
- **Luồng thay thế** — Không có quy trình nào chạy trong 7 ngày hiện trạng thái rỗng.
- **Ngoại lệ** — Nếu tải thất bại, dashboard hiển thị thông báo lỗi tải bảng xếp hạng mà không ảnh hưởng các khối khác.
- **Kết quả** — Quản trị viên nhận diện nhanh các quy trình hoạt động nhiều nhất trong tuần.
- **Kiểm thử** — [WF-OPS-IT-03](testing.md#wf-ops-it-03) · [WF-OPS-CT-01](testing.md#wf-ops-ct-01) · [WF-OPS-CT-02](testing.md#wf-ops-ct-02)

## UC-WF-OPS-03 — Lọc và theo dõi bảng vận hành

- **Tác nhân** — Quản trị viên.
- **Điều kiện trước** — Quản trị viên mở một trong các trang `/workflows`, `/runs`, `/workflow-reports` hoặc `/media-jobs`.
- **Luồng chính** — Bộ lọc đặt trực tiếp ngay trên bảng. Ở bảng quy trình, nhãn **Không công khai** dùng chung cho cả quy trình riêng tư và quy trình truy cập qua liên kết; mở biểu tượng đồng hồ cạnh tên quy trình để xem lần chạy cuối và thời điểm cập nhật. Ở bảng `/media-jobs`, ô **Hạn xử lý** hiển thị hạn hàng đợi trước khi worker nhận tác vụ, sau đó hiển thị mốc đến trước giữa lease và hạn chạy; mở ô để xem số lần giao và các mốc chi tiết.
- **Luồng thay thế** — Số tác vụ đang chạy và quá hạn lease trên thanh lọc chỉ tính trên các hàng của trang hiện tại.
- **Ngoại lệ** — Thiếu quyền tương ứng trả `403`.
- **Kết quả** — Quản trị viên lọc và chẩn đoán nhanh trạng thái quy trình, lượt chạy, báo cáo và tác vụ media.
- **Kiểm thử** — [WF-OPS-CT-03](testing.md#wf-ops-ct-03) · [WF-OPS-CT-04](testing.md#wf-ops-ct-04)

## Sơ đồ use case

![Use case bảng điều khiển vận hành](diagrams/images/use-case.svg)

[Nguồn PlantUML](diagrams/source/use-case.puml)

## Sơ đồ hoạt động

![Activity bảng điều khiển vận hành](diagrams/images/activity.svg)

[Nguồn PlantUML](diagrams/source/activity.puml)

## Sơ đồ tuần tự

![Sequence tải thống kê vận hành, bảng xếp hạng và bảng tác vụ media](diagrams/images/sequence.svg)

[Nguồn PlantUML](diagrams/source/sequence.puml)

## Sơ đồ lớp miền

Không áp dụng sơ đồ lớp miền riêng: bảng điều khiển vận hành chỉ thực hiện truy vấn tổng hợp chỉ đọc (`daily-stats`, `status-summary`, xếp hạng `runsLast7Days`, lọc bảng) trên các thực thể hiện có (`Workflow`, `WorkflowRun`, `WorkflowReport`, tác vụ media và hỗ trợ) mà không tạo thực thể miền hay bảng lưu trữ mới.

## Kiểm thử

Danh mục chi tiết các ca kiểm thử nằm tại [testing.md](testing.md).

**Ca tự động tiêu biểu** — [API đếm mỗi lượt chạy đúng một lần trong tổng và các nhóm trạng thái](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/AdminRunsEndpointsIT.java#L106) · [Dashboard dùng cùng phản hồi cho tổng và tỷ lệ theo trạng thái](../../../admin/src/features/dashboard/DashboardPage.test.tsx#L27).
