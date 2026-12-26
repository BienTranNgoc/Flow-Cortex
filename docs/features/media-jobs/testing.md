# Kiểm thử theo dõi tác vụ media

Danh mục ca tiêu biểu cho [UC-MEDIAJOB-01](README.md#uc-mediajob-01--lọc-và-theo-dõi-danh-sách-tác-vụ-media) và [UC-MEDIAJOB-02](README.md#uc-mediajob-02--kiểm-tra-hạn-xử-lý-dấu-hiệu-trễ-hạn-và-chi-tiết-lỗi-của-tác-vụ).

## Component test

### MJ-CT-01

- **Use case:** UC-MEDIAJOB-02
- **Mục tiêu:** Suy diễn chính xác nhãn chi tiết và dấu cảnh báo trễ hạn khớp luật reaper cho toàn bộ 14 tổ hợp trạng thái (chưa nhận trước/sau `queueDeadline`, đã nhận trước/sau `leaseUntil` và `runDeadline`, quá cả hai lấy mốc sớm hơn, lỗi có/không mã lỗi, hoàn tất, chờ, dữ liệu cũ thiếu hạn).
- **Điều kiện & dữ liệu:** Bảng 14 trường hợp `MARKER_CASES` trên `MediaJobsPage`.
- **Bước:** Render `MediaJobsPage` lần lượt với từng cấu hình `MediaJobResponse`.
- **Kết quả mong đợi:** Cột `job-detail` hiển thị đúng nhãn và chỉ gắn class `.cortex-admin-table-job-marker` cho các trạng thái chờ reaper đóng.
- **Bằng chứng:** [Suy diễn chi tiết và dấu hiệu trễ hạn](../../../admin/src/features/mediaJobs/MediaJobsPage.test.tsx#L118).

### MJ-CT-02

- **Use case:** UC-MEDIAJOB-02
- **Mục tiêu:** Hiển thị thông báo chi tiết từ engine (`errorMessage`) ngay dưới mã lỗi (`errorCode`), hiển thị đầy đủ `jobId` dạng `<code>` không bọc nút/link, hiển thị `attempt`, mở mục chi tiết đọc `deliveryCount` và tóm tắt đúng mốc hạn sớm hơn (`lease` hoặc `run`).
- **Điều kiện & dữ liệu:** Tác vụ lỗi `lease_expired` / `no heartbeat`, tác vụ có `jobId` UUID đầy đủ (`attempt: 1`, `deliveryCount: 2`), và hai tác vụ có `leaseUntil` hoặc `runDeadline` đến trước.
- **Bước:** Render `MediaJobsPage`, kiểm tra thẻ `<code>`, mở `<details>` và đối chiếu thuộc tính `datetime` của mốc hạn tóm tắt.
- **Kết quả mong đợi:** Đủ mã lỗi và thông báo engine, mã đầy đủ chọn được văn bản, số lần phát và mốc hạn sớm hơn khớp dữ liệu API.
- **Bằng chứng:** [Thông báo engine](../../../admin/src/features/mediaJobs/MediaJobsPage.test.tsx#L134) · [Mã đầy đủ và số lần thử/phát](../../../admin/src/features/mediaJobs/MediaJobsPage.test.tsx#L152) · [Tóm tắt mốc hạn sớm hơn](../../../admin/src/features/mediaJobs/MediaJobsPage.test.tsx#L170).

### MJ-CT-03

- **Use case:** UC-MEDIAJOB-02
- **Mục tiêu:** Dữ liệu cũ thiếu thời điểm (`pickedUpAt`, `queueDeadline`, `leaseUntil`, `runDeadline`) và `deliveryCount` hiển thị bằng dấu gạch ngang `—`, không suy ra `0`.
- **Điều kiện & dữ liệu:** Bản ghi `MediaJobResponse` trả `null` ở cả bốn trường thời điểm và `deliveryCount`.
- **Bước:** Render `MediaJobsPage` và kiểm tra từng trường trong hàng chi tiết.
- **Kết quả mong đợi:** Cả bốn trường thời điểm và `job-deliveries` đều hiển thị `—`.
- **Bằng chứng:** [Hiển thị dấu gạch ngang cho dữ liệu cũ](../../../admin/src/features/mediaJobs/MediaJobsPage.test.tsx#L190).

### MJ-CT-04

- **Use case:** UC-MEDIAJOB-01, UC-MEDIAJOB-02
- **Mục tiêu:** Bấm **Refresh** xóa dấu cảnh báo trễ hạn khi reaper đã chuyển tác vụ sang `error` (`queue_timeout`); lọc theo trạng thái gửi đúng tham số `status` và cho phép bấm **Clear filter** khi không có kết quả khớp.
- **Điều kiện & dữ liệu:** Phản hồi thay đổi từ quá hạn sang `queue_timeout` khi làm mới; bộ lọc `pending` trả danh sách rỗng.
- **Bước:** Bấm **Refresh**; chọn lọc `pending`, xác nhận trạng thái rỗng rồi bấm **Clear filter**.
- **Kết quả mong đợi:** Dấu `queue timeout pending` biến mất sau khi làm mới; xóa bộ lọc nạp lại bảng đầy đủ.
- **Bằng chứng:** [Gỡ cảnh báo sau khi reaper đóng](../../../admin/src/features/mediaJobs/MediaJobsPage.test.tsx#L210) · [Lọc và xóa bộ lọc trống](../../../admin/src/features/mediaJobs/MediaJobsPage.test.tsx#L235).

### MJ-CT-05

- **Use case:** UC-MEDIAJOB-01
- **Mục tiêu:** Phân biệt rõ ràng ba trạng thái: đang tải (`<output>`), lỗi đọc `500` (có `role="alert"` và nút **Retry**), và bảng điều khiển tắt `503` (không hiển thị alert lỗi hay bảng).
- **Điều kiện & dữ liệu:** Promise treo, phản hồi `500` và phản hồi `503` từ `GET /api/v1/admin/media/jobs`.
- **Bước:** Render `MediaJobsPage` lần lượt cho từng trạng thái.
- **Kết quả mong đợi:** Mỗi trạng thái hiển thị đúng vai trò ngữ nghĩa và nút hành động tương ứng.
- **Bằng chứng:** [Phân biệt tải, lỗi và tính năng tắt](../../../admin/src/features/mediaJobs/MediaJobsPage.test.tsx#L250).

### MJ-CT-06

- **Use case:** UC-MEDIAJOB-01
- **Mục tiêu:** Bản địa hóa đúng nhãn trạng thái và lựa chọn bộ lọc theo tiếng Anh và tiếng Việt, giữ nguyên giá trị `status`, giữ nguyên chuỗi trạng thái lạ và giữ nguyên mã `capability`.
- **Điều kiện & dữ liệu:** Chuyển ngôn ngữ `en` và `vi`, gồm tác vụ `pending` và trạng thái lạ `paused`.
- **Bước:** Render `MediaJobsPage` ở hai ngôn ngữ và kiểm tra nhãn bảng cùng tùy chọn bộ lọc.
- **Kết quả mong đợi:** Nhãn dịch đúng theo locale, `video.transcode` và `paused` giữ nguyên nguyên bản, giá trị `<option>` giữ đúng 4 mã API.
- **Bằng chứng:** [Nhãn tiếng Anh và capability nguyên bản](../../../admin/src/features/mediaJobs/MediaJobsPage.test.tsx#L270) · [Nhãn tiếng Việt và trạng thái lạ](../../../admin/src/features/mediaJobs/MediaJobsPage.test.tsx#L286) · [Bộ lọc tiếng Việt](../../../admin/src/features/mediaJobs/MediaJobsPage.test.tsx#L303).

## Nghiệm thu thủ công

### MJ-AC-01

- **Use case:** UC-MEDIAJOB-01, UC-MEDIAJOB-02
- **Trạng thái:** Chưa tự động hóa (nghiệm thu tích hợp với worker media và reaper thật trên môi trường chạy đủ dịch vụ).
- **Mục tiêu:** Xác nhận khi một tác vụ media bị treo hoặc lỗi trong RabbitMQ/worker, `/media-jobs` hiển thị đúng `jobId`, mốc hạn, chuyển sang cảnh báo quá hạn và cập nhật mã lỗi cuối cùng sau khi reaper quét.
- **Điều kiện & dữ liệu:** Tài khoản quản trị có `workflow.run.view`, một lượt chạy có bước media đang thực thi.
- **Bước:** Mở `/media-jobs`, lọc trạng thái `running` và `error`, mở phần chi tiết mốc hạn, sau đó bấm làm mới khi tác vụ kết thúc.
- **Kết quả mong đợi:** Dữ liệu hiển thị khớp với bảng `run_step` trong cơ sở dữ liệu và cho phép sao chép mã tác vụ để tra cứu log.
