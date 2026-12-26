# Theo dõi tác vụ media

Màn hình quản trị tại [`/media-jobs`](../../../admin/src/app/shell/nav.ts#L205) giúp nhân sự vận hành theo dõi các tác vụ media đang chờ, đang chạy, hoàn tất hoặc lỗi, đối chiếu mã tác vụ, mốc quá hạn theo luật reaper và thông báo lỗi từ engine.

## UC-MEDIAJOB-01 — Lọc và theo dõi danh sách tác vụ media

- **Tác nhân** — Quản trị viên có quyền `workflow.run.view`.
- **Điều kiện trước** — Quản trị viên đã đăng nhập vào trang quản trị, có quyền `workflow.run.view` và bảng điều khiển quản trị đang được bật.
- **Luồng chính** — Quản trị viên mở `/media-jobs`. Giao diện gọi [`GET /api/v1/admin/media/jobs`](../../openapi.yaml#L16781) (mặc định `page=0`, `size=20`), hiển thị bảng tác vụ với mã tác vụ đầy đủ (`jobId` dạng `<code>` có thể bôi đen sao chép), mã năng lực nguyên bản (`capability`), trạng thái (`pending`, `running`, `completed`, `error` được nhãn hóa theo ngôn ngữ hiện tại), lần thử (`attempt`) và tóm tắt chi tiết. Quản trị viên có thể lọc theo trạng thái (`status`) hoặc bấm **Làm mới** để đọc trạng thái mới nhất sau khi reaper xử lý.
- **Luồng thay thế** — Khi bộ lọc không có dòng nào khớp, màn hình hiển thị trạng thái rỗng kèm nút **Xóa bộ lọc** để quay về danh sách đầy đủ. Các giá trị trạng thái lạ chưa có bản dịch được hiển thị nguyên văn từ API.
- **Ngoại lệ** — Đang tải hiển thị `<output>` riêng biệt; lỗi máy chủ `500` hiển thị thông báo lỗi kèm nút **Thử lại**; phản hồi `503` hiển thị trạng thái bảng điều khiển quản trị đang tắt (không render bảng hoặc thông báo lỗi chung).
- **Kết quả** — Quản trị viên nắm nhanh hàng chờ và tình trạng xử lý hiện thời của các tác vụ media.
- **Kiểm thử liên quan** — [MJ-CT-04](testing.md#mj-ct-04), [MJ-CT-05](testing.md#mj-ct-05), [MJ-CT-06](testing.md#mj-ct-06), [MJ-AC-01](testing.md#mj-ac-01).

## UC-MEDIAJOB-02 — Kiểm tra hạn xử lý, dấu hiệu trễ hạn và chi tiết lỗi của tác vụ

- **Tác nhân** — Quản trị viên có quyền `workflow.run.view`.
- **Điều kiện trước** — Danh sách tác vụ media đã được tải thành công và có ít nhất một dòng.
- **Luồng chính** — Với mỗi tác vụ, giao diện tự suy diễn nhãn chi tiết khớp luật reaper:
  - Chưa được worker nhận (`pickedUpAt` trống): trước `queueDeadline` là `waiting`; quá `queueDeadline` gắn dấu cảnh báo `queue timeout pending`.
  - Đã được nhận: còn hạn là `running`; quá `leaseUntil` gắn `lease expired`; quá `runDeadline` gắn `run timeout pending`; khi quá cả hai mốc thì lấy mốc sớm hơn.
  - Khi mở mục chi tiết (`<details>`) trên hàng, quản trị viên xem được mốc hạn sớm nhất, `pickedUpAt`, `queueDeadline`, `leaseUntil`, `runDeadline` và số lần phát `deliveryCount`.
  - Với tác vụ ở trạng thái `error`, hiển thị mã lỗi `errorCode` và thông báo chi tiết từ engine (`errorMessage`) ngay bên dưới.
- **Luồng thay thế** — Với dữ liệu cũ thiếu các mốc thời gian hoặc thiếu `deliveryCount`, giao diện hiển thị dấu gạch ngang (`—`), tuyệt đối không suy diễn thành `0`. Khi bấm **Làm mới** sau khi reaper đã đóng tác vụ lỗi `queue_timeout`, dấu cảnh báo trễ hạn tự biến mất và thay bằng mã lỗi cuối cùng.
- **Ngoại lệ** — Tác vụ `error` không có `errorCode` sẽ hiển thị trực tiếp `errorMessage`; không có cả hai hiển thị `—`.
- **Kết quả** — Quản trị viên xác định chính xác tác vụ bị kẹt hàng đợi, mất lease hay quá hạn chạy và có mã đầy đủ để tra cứu log.
- **Kiểm thử liên quan** — [MJ-CT-01](testing.md#mj-ct-01), [MJ-CT-02](testing.md#mj-ct-02), [MJ-CT-03](testing.md#mj-ct-03), [MJ-CT-04](testing.md#mj-ct-04).

## Quy tắc hiển thị và vận hành

- Toàn bộ màn hình `/media-jobs` là chế độ chỉ đọc phục vụ giám sát; không cung cấp thao tác hủy, thử lại hay chỉnh sửa trực tiếp bản ghi tác vụ.
- Mã `jobId` luôn hiển thị đầy đủ trong phần tử `<code>` độc lập (không bọc trong liên kết hay nút) để dễ bôi đen đối chiếu log.
- Năng lực (`capability`, ví dụ `video.transcode`) luôn giữ nguyên định danh kỹ thuật ở cả tiếng Anh và tiếng Việt.
- API phân trang nhận `page` (`0..21474836`), `size` (`1..100`, mặc định `20`) và `status` (`pending | running | completed | error`).

## Sơ đồ use case

![Use case theo dõi tác vụ media](diagrams/images/use-case.svg)

[Nguồn PlantUML](diagrams/source/use-case.puml)

## Sơ đồ hoạt động

![Hoạt động lọc và kiểm tra tác vụ media](diagrams/images/activity.svg)

[Nguồn PlantUML](diagrams/source/activity.puml)

## Sơ đồ tuần tự

![Tuần tự đọc danh sách và làm mới tác vụ media](diagrams/images/sequence.svg)

[Nguồn PlantUML](diagrams/source/sequence.puml)

## Sơ đồ lớp miền

Không áp dụng sơ đồ lớp miền riêng cho nhóm `media-jobs`. Chức năng này là màn hình giám sát chỉ đọc phía quản trị, chiếu trực tiếp DTO `MediaJobResponse` từ bảng `run_step` thuộc miền thực thi workflow ([ERD](../../ERD.md)), không sở hữu thực thể hay quan hệ lớp miền độc lập.

## Kiểm thử

Danh mục chi tiết từng ca kiểm thử Component và Nghiệm thu thủ công nằm tại [testing.md](testing.md):

- **Component test (admin):** [MJ-CT-01](testing.md#mj-ct-01) đến [MJ-CT-06](testing.md#mj-ct-06) trong [`MediaJobsPage.test.tsx`](../../../admin/src/features/mediaJobs/MediaJobsPage.test.tsx).
- **Nghiệm thu thủ công:** [MJ-AC-01](testing.md#mj-ac-01).
