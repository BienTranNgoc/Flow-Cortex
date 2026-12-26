# Chia sẻ, đánh giá và chuyển workflow

Chủ sở hữu gửi workflow bằng đường dẫn, thành viên đánh giá hoặc báo cáo workflow, quản trị viên chuyển workflow giữa các môi trường bằng tệp. Giao diện dùng các API hiện có; backend cung cấp thêm `GET /api/v1/workflows/{id}/report` để biết thành viên đã báo cáo hay chưa. Tính năng không có cờ riêng; ảnh đánh giá cần dịch vụ media đang bật.

## UC-WF-SR-01 — Quản lý đường dẫn chia sẻ

- **Tác nhân** — Chủ sở hữu workflow.
- **Điều kiện trước** — Chủ sở hữu đã đăng nhập và mở trang chi tiết hoặc trình soạn của workflow mình sở hữu.
- **Luồng chính** — Nhấn **Chia sẻ**, chọn **Không công khai**, đặt hạn sử dụng nếu cần rồi sao chép đường dẫn `/w/{khóa}`. Hộp thoại liệt kê người đã vào bằng đường dẫn và nhật ký truy cập.
- **Luồng thay thế** —
  - **Bỏ hạn** — Xóa hạn rồi lưu giữ nguyên khóa và không hết hạn nữa; API phân biệt `expiresAt: null` (bỏ hạn) với không gửi trường này (giữ hạn cũ).
  - **Đổi đường dẫn** — Khóa cũ ngừng hoạt động ngay, người đã có quyền vẫn giữ quyền.
  - **Gỡ người** — Người bị gỡ vẫn vào lại được bằng khóa còn hiệu lực; muốn chặn hẳn, chủ sở hữu đổi đường dẫn trước rồi gỡ.
- **Ngoại lệ** — Bản nháp có khóa nhưng đường dẫn chỉ mở được sau khi xuất bản; khóa hết hạn không đổi được (chủ sở hữu phải đặt lại hạn để có khóa mới).
- **Kết quả** — Đường dẫn chia sẻ hoạt động đúng thời hạn và danh sách quyền truy cập được quản lý chặt chẽ.
- **Kiểm thử** — [WF-SR-IT-04](testing.md#wf-sr-it-04) · [WF-SR-CT-01](testing.md#wf-sr-ct-01)

## UC-WF-SR-02 — Mở workflow từ đường dẫn

- **Tác nhân** — Người có đường dẫn (`/w/{khóa}`), Thành viên.
- **Điều kiện trước** — Có đường dẫn chia sẻ hợp lệ của workflow đã xuất bản ở chế độ Không công khai.
- **Luồng chính** — Trang `/w/{khóa}` hiển thị tên, tác giả (tên người dùng hoặc *Một thành viên*, không bao giờ lộ email) và danh sách bước. Thành viên nhấn **Mở quy trình** để nhận quyền truy cập và chuyển sang trang chi tiết workflow không cần khóa.
- **Luồng thay thế** — Người chưa đăng nhập được đưa qua trang đăng nhập rồi quay lại đường dẫn; thành viên chưa xác minh số điện thoại được đưa qua bước xác minh rồi quay lại đường dẫn.
- **Ngoại lệ** — `410`: đường dẫn hết hạn. `404`: khóa đã đổi, ngừng chia sẻ hoặc không tồn tại (máy chủ cố ý không phân biệt ba trường hợp). `429`: thử quá nhiều lần.
- **Kết quả** — Thành viên được cấp quyền truy cập workflow và mở được trực tiếp trang chi tiết.
- **Kiểm thử** — [WF-SR-IT-01](testing.md#wf-sr-it-01) · [WF-SR-IT-05](testing.md#wf-sr-it-05) · [WF-SR-CT-02](testing.md#wf-sr-ct-02)

## UC-WF-SR-03 — Báo cáo workflow

- **Tác nhân** — Thành viên không sở hữu workflow.
- **Điều kiện trước** — Thành viên đã đăng nhập và nhìn thấy workflow trên trang Khám phá hoặc trang chi tiết.
- **Luồng chính** — Nhấn biểu tượng lá cờ, chọn lý do, ghi chi tiết nếu cần rồi gửi. Báo cáo đi vào hàng đợi kiểm duyệt của quản trị viên.
- **Luồng thay thế** — Nếu đã báo cáo từ trước (`GET /api/v1/workflows/{id}/report`), hộp thoại hiện trạng thái đã báo cáo thay cho biểu mẫu.
- **Ngoại lệ** — Chưa đăng nhập trả `401`; workflow không thấy trả `404`; gửi quá năm báo cáo trong một giờ trả `429`.
- **Kết quả** — Ghi nhận tối đa một báo cáo mỗi thành viên trên mỗi workflow vào `workflow_report`.
- **Kiểm thử** — [WF-SR-IT-02](testing.md#wf-sr-it-02) · [WF-SR-CT-03](testing.md#wf-sr-ct-03)

## UC-WF-SR-04 — Viết và đọc đánh giá

- **Tác nhân** — Thành viên thấy được workflow (chủ sở hữu chỉ đọc).
- **Điều kiện trước** — Workflow không ở chế độ riêng tư; để viết đánh giá, thành viên cần không phải chủ sở hữu và đã có ít nhất một lượt chạy hoàn tất (`canReview = !owner && hasCompletedRun`).
- **Luồng chính** — Trang chi tiết hiển thị thanh tóm tắt gọn (điểm trung bình, tổng số đánh giá, nút mở hộp thoại); riêng Ad Video chỉ hiện ở bước chọn dạng video (ẩn ở bước nhập thông tin sản phẩm) và xuất hiện lại dưới kết quả sau khi chạy hoàn tất (`COMPLETED`) với nút **Viết đánh giá** nổi bật kèm tự động làm mới `canReview`. Hộp thoại đánh giá 2 cột gồm cột trái (tổng quan điểm, 5 thanh phân bổ lọc theo sao, khối **Đánh giá của bạn** chọn 1–5 sao, nhận xét tối đa 5.000 ký tự, tối đa 5 ảnh ≤ 5 MB/ảnh) và cột phải (bộ lọc `Tất cả`, `Có bình luận`, `Có hình ảnh`, sắp xếp mới nhất/hữu ích nhất, Lightbox phóng to ảnh, nút **Hữu ích** và báo cáo).
- **Luồng thay thế** — Thành viên chưa có lượt chạy hoàn tất thấy nút viết đánh giá bị khóa kèm gợi ý chạy thử; lỗi tải khối đánh giá không chặn biểu mẫu khởi chạy workflow.
- **Ngoại lệ** — Gọi trực tiếp API viết đánh giá khi `canReview = false` trả `403`; workflow riêng tư không hiện mục đánh giá; tên người viết không bao giờ lộ email.
- **Kết quả** — Đánh giá và tối đa 5 ảnh đính kèm được lưu và phản ánh ngay trong thống kê điểm trung bình.
- **Kiểm thử** — [WF-SR-IT-05](testing.md#wf-sr-it-05) · [WF-SR-CT-04](testing.md#wf-sr-ct-04)

## UC-WF-SR-05 — Xuất và nhập tệp workflow

- **Tác nhân** — Quản trị viên có quyền `workflow.workflow.manage`.
- **Điều kiện trước** — Quản trị viên đăng nhập trang quản trị với quyền quản lý workflow.
- **Luồng chính** —
  - **Xuất** — Mở báo cáo của workflow trong trang quản trị rồi nhấn **Xuất tệp**; tệp xuất chỉ mang theo các mục kho dữ liệu đã mở cho người khác đọc ([Kho dữ liệu](../workflow-data-store/README.md)).
  - **Nhập** — Nhấn **Nhập tệp** ở danh sách workflow, chọn tệp JSON tối đa 2 MB; máy chủ kiểm tra trước và trả tên, số bước, số mục cùng tên mục kho dữ liệu, vấn đề, địa chỉ ngoài và mã dùng một lần; sau khi xác nhận, máy chủ tạo bản nháp thuộc quyền quản trị viên.
- **Luồng thay thế** — Gửi lặp xác nhận với cùng mã trả lại đúng workflow đã tạo (chống tạo trùng).
- **Ngoại lệ** — Thành viên thường hoặc khách bị từ chối; tệp sai định dạng hoặc vượt 2 MB bị chặn phía client; có lỗi chặn thì khóa nút nhập; có địa chỉ ngoài phải đánh dấu xác nhận trước khi nhập.
- **Kết quả** — Workflow được chuyển giữa các môi trường an toàn thành bản nháp quản trị viên.
- **Kiểm thử** — [WF-SR-IT-03](testing.md#wf-sr-it-03) · [WF-SR-CT-05](testing.md#wf-sr-ct-05)

## Sơ đồ use case

![Use case chia sẻ, đánh giá và chuyển workflow](diagrams/images/use-case.svg)

[Nguồn PlantUML](diagrams/source/use-case.puml)

## Sơ đồ hoạt động

### Mở đường dẫn chia sẻ

![Activity mở đường dẫn chia sẻ](diagrams/images/activity-share-link.svg)

[Nguồn PlantUML](diagrams/source/activity-share-link.puml)

### Nhập tệp workflow

![Activity nhập tệp workflow](diagrams/images/activity-import.svg)

[Nguồn PlantUML](diagrams/source/activity-import.puml)

## Sơ đồ tuần tự

![Sequence chia sẻ đường dẫn, đánh giá và nhập tệp workflow](diagrams/images/sequence.svg)

[Nguồn PlantUML](diagrams/source/sequence.puml)

## Sơ đồ lớp miền

![Các lớp miền chia sẻ, đánh giá và báo cáo workflow](diagrams/images/domain-class.svg)

Sơ đồ mô tả thông tin khóa chia sẻ không công khai trên `Workflow`, đánh giá `WorkflowReview`, tối đa 5 ảnh `WorkflowReviewImage` và báo cáo vi phạm `WorkflowReport`. [Nguồn PlantUML](diagrams/source/domain-class.puml)

## Kiểm thử

Danh mục chi tiết các ca kiểm thử nằm tại [testing.md](testing.md).

**Ca tự động tiêu biểu** — [Mở đường dẫn chia sẻ, đăng nhập và quay lại không cần khóa](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/WorkflowShareEndpointsIT.java#L73) · [Quản trị viên xuất, kiểm tra và nhập tệp workflow](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/WorkflowTransferEndpointsIT.java#L84).
