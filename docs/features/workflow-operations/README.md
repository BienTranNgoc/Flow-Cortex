# Bảng điều khiển vận hành

Tại `/dashboard`, quản trị viên có quyền `workflow.run.view` xem lượt chạy hằng ngày trong 7, 14 hoặc 30 ngày. API `GET /api/v1/admin/runs/daily-stats` nhóm theo ngày tại `Asia/Ho_Chi_Minh` và điền số 0 cho ngày không có lượt chạy. Biểu đồ thể hiện tổng lượt chạy và số lượt có trạng thái `error` trong tổng đó.

Biểu đồ trạng thái và thẻ **Tổng lượt chạy** dùng chung phản hồi `GET /api/v1/admin/runs/status-summary`. API tính tổng và số lượt theo từng trạng thái từ một truy vấn. Lượt đang hủy và đã hủy nằm trong nhóm **Trạng thái khác**. Mục **Cần xử lý ngay** cộng yêu cầu hỗ trợ đang mở và báo cáo chờ duyệt theo quyền của người xem. Ô hiển thị dấu gạch ngang khi thiếu một số đếm cần thiết.

Với quyền `workflow.workflow.view`, quản trị viên xem tối đa năm quy trình chưa bị xóa có lượt chạy trong bảy ngày qua. API `GET /api/v1/admin/workflows?sort=runsLast7Days&size=5` xếp hạng trước khi phân trang. Bảng dùng chính số lượt chạy trong bảy ngày để hiển thị và vẽ thanh. Nếu tải thất bại, dashboard hiển thị lỗi tải bảng xếp hạng.

Các trang `/workflows`, `/runs`, `/workflow-reports` và `/media-jobs` đặt bộ lọc ngay trên bảng. Bảng quy trình dùng nhãn **Không công khai** cho cả quy trình riêng tư và quy trình truy cập qua liên kết. Mở biểu tượng đồng hồ cạnh tên quy trình để xem lần chạy cuối và thời điểm cập nhật. Ô **Hạn xử lý** hiển thị hạn hàng đợi trước khi worker nhận tác vụ, sau đó hiển thị mốc đến trước giữa lease và hạn chạy. Mở ô để xem số lần giao và các mốc chi tiết. Số tác vụ đang chạy và quá hạn lease trên thanh lọc chỉ tính các hàng của trang hiện tại.

## Kiểm thử

- [API đếm mỗi lượt chạy đúng một lần trong tổng và các nhóm trạng thái](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/AdminRunsEndpointsIT.java#L106).
- [API đếm lượt chạy từ nhiều quy trình và kiểm tra khoảng ngày](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/AdminRunsEndpointsIT.java#L127).
- [API xếp hạng theo hoạt động trong bảy ngày trước khi phân trang](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/AdminWorkflowReportsIT.java#L121).
- [Dashboard dùng cùng phản hồi cho tổng và tỷ lệ theo trạng thái](../../../admin/src/features/dashboard/DashboardPage.test.tsx#L27).
- [Dashboard hiển thị lỗi tải bảng xếp hạng](../../../admin/src/features/dashboard/DashboardPage.test.tsx#L80).
- [Dashboard sử dụng thứ hạng từ API và biểu thị tổng cần xử lý khi thiếu dữ liệu](../../../admin/src/features/dashboard/DashboardPage.test.tsx#L92).
- [Bảng quy trình dùng nhãn Không công khai](../../../admin/src/features/workflows/WorkflowsPage.test.tsx#L39).
- [Bảng tác vụ media hiển thị số lần giao và các mốc xử lý](../../../admin/src/features/mediaJobs/MediaJobsPage.test.tsx#L125).
- [Bảng tác vụ media hiển thị hạn đến trước giữa lease và hạn chạy](../../../admin/src/features/mediaJobs/MediaJobsPage.test.tsx#L170).
