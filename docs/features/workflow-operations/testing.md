# Kiểm thử bảng điều khiển vận hành

Danh mục ca tiêu biểu cho [UC-WF-OPS-01](README.md#uc-wf-ops-01--xem-thống-kê-lượt-chạy-và-mục-cần-xử-lý), [UC-WF-OPS-02](README.md#uc-wf-ops-02--xem-bảng-xếp-hạng-quy-trình-7-ngày) và [UC-WF-OPS-03](README.md#uc-wf-ops-03--lọc-và-theo-dõi-bảng-vận-hành). Ghi kết quả thực tế theo [hướng dẫn kiểm thử](../../TESTING.md).

## Integration test

### WF-OPS-IT-01

- **UC** — UC-WF-OPS-01
- **Mục tiêu** — Xác minh `GET /api/v1/admin/runs/status-summary` đếm mỗi lượt chạy đúng một lần trong tổng và từng nhóm trạng thái (`cancelling` và `cancelled` nằm trong `other`).
- **Điều kiện & Dữ liệu** — `AdminRunsEndpointsIT` với các lượt chạy ở đủ 5 trạng thái (`completed`, `error`, `waiting_approval`, `cancelling`, `cancelled`).
- **Bước** — Ghi dữ liệu lượt chạy và gọi `GET /api/v1/admin/runs/status-summary`.
- **Kết quả mong đợi** — Tổng tăng đúng 5, mỗi nhóm trạng thái tăng khớp (`other` tăng 2).
- **Bằng chứng** — [statusSummaryCountsEveryRunOnce](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/AdminRunsEndpointsIT.java#L106)

### WF-OPS-IT-02

- **UC** — UC-WF-OPS-01
- **Mục tiêu** — Xác minh `GET /api/v1/admin/runs/daily-stats` đếm lượt chạy gộp từ nhiều quy trình, kiểm tra khoảng ngày hợp lệ (7, 14, 30) và điền `0` cho ngày trống theo `Asia/Ho_Chi_Minh`.
- **Điều kiện & Dữ liệu** — Nhiều quy trình có lượt chạy rải theo ngày trong `AdminRunsEndpointsIT`.
- **Bước** — Gọi `daily-stats` với các khoảng ngày hợp lệ và không hợp lệ.
- **Kết quả mong đợi** — Đủ số ngày trong cửa sổ với ngày không có lượt chạy bằng 0.
- **Bằng chứng** — [dailyStatsCountsRunsAcrossWorkflowsAndFillsTheRequestedWindow](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/AdminRunsEndpointsIT.java#L127)

### WF-OPS-IT-03

- **UC** — UC-WF-OPS-02
- **Mục tiêu** — Xác minh `GET /api/v1/admin/workflows?sort=runsLast7Days&size=5` xếp hạng quy trình chưa xóa theo số lượt chạy 7 ngày trước khi phân trang.
- **Điều kiện & Dữ liệu** — `AdminWorkflowReportsIT` với nhiều quy trình có mức hoạt động khác nhau trong 7 ngày.
- **Bước** — Gọi danh sách sắp theo `runsLast7Days`.
- **Kết quả mong đợi** — Trả đúng thứ tự hoạt động cao nhất trước trên toàn tập, không chỉ trong trang đầu.
- **Bằng chứng** — [AdminWorkflowReportsIT](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/AdminWorkflowReportsIT.java#L121)

## Component test

### WF-OPS-CT-01

- **UC** — UC-WF-OPS-01
- **Mục tiêu** — `DashboardPage` dùng chung một phản hồi `status-summary` cho thẻ **Tổng lượt chạy** và biểu đồ trạng thái, đồng thời hiển thị dấu gạch ngang ở **Cần xử lý ngay** khi thiếu số đếm.
- **Điều kiện & Dữ liệu** — `DashboardPage.test.tsx`.
- **Bước** — Render bảng điều khiển với dữ liệu đầy đủ và thiếu một số đếm.
- **Kết quả mong đợi** — Số liệu đồng nhất giữa thẻ và biểu đồ; ô thiếu dữ liệu hiển thị dấu gạch ngang.
- **Bằng chứng** — [Dashboard dùng cùng phản hồi](../../../admin/src/features/dashboard/DashboardPage.test.tsx#L27) · [Thứ hạng và tổng cần xử lý](../../../admin/src/features/dashboard/DashboardPage.test.tsx#L92)

### WF-OPS-CT-02

- **UC** — UC-WF-OPS-02
- **Mục tiêu** — `DashboardPage` hiển thị thông báo lỗi tải bảng xếp hạng khi API `runsLast7Days` thất bại mà không làm vỡ các khối khác.
- **Điều kiện & Dữ liệu** — `DashboardPage.test.tsx` với phản hồi lỗi cho bảng xếp hạng.
- **Bước** — Render dashboard khi yêu cầu xếp hạng thất bại.
- **Kết quả mong đợi** — Hiển thị thông báo lỗi trong vùng bảng xếp hạng.
- **Bằng chứng** — [Lỗi tải bảng xếp hạng](../../../admin/src/features/dashboard/DashboardPage.test.tsx#L80)

### WF-OPS-CT-03

- **UC** — UC-WF-OPS-03
- **Mục tiêu** — Bảng `/workflows` phía quản trị hiển thị nhãn **Không công khai** cho cả quy trình riêng tư và quy trình truy cập qua liên kết.
- **Điều kiện & Dữ liệu** — `WorkflowsPage.test.tsx` trong ứng dụng admin.
- **Bước** — Render bảng quy trình với các chế độ hiển thị khác nhau.
- **Kết quả mong đợi** — Hiển thị đúng nhãn **Không công khai**.
- **Bằng chứng** — [WorkflowsPage.test.tsx](../../../admin/src/features/workflows/WorkflowsPage.test.tsx#L39)

### WF-OPS-CT-04

- **UC** — UC-WF-OPS-03
- **Mục tiêu** — Bảng `/media-jobs` hiển thị số lần giao, các mốc chi tiết khi mở ô **Hạn xử lý**, và chọn đúng hạn đến trước giữa lease và hạn chạy (hoặc hạn hàng đợi trước khi worker nhận).
- **Điều kiện & Dữ liệu** — `MediaJobsPage.test.tsx`.
- **Bước** — Render tác vụ chưa nhận và đang chạy, mở chi tiết ô hạn xử lý.
- **Kết quả mong đợi** — Hiển thị chính xác mốc hạn ưu tiên và thông tin chi tiết khi mở ô.
- **Bằng chứng** — [Số lần giao và mốc xử lý](../../../admin/src/features/mediaJobs/MediaJobsPage.test.tsx#L125) · [Hạn đến trước giữa lease và hạn chạy](../../../admin/src/features/mediaJobs/MediaJobsPage.test.tsx#L170)
