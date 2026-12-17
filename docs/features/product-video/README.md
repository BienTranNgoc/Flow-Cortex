# Tạo video quảng cáo

## UC-PV-01 — Tạo video từ thông tin sản phẩm

- **Tác nhân** — Thành viên khởi chạy và duyệt kịch bản của lượt chạy.
- **Điều kiện trước** — Thành viên đã đăng nhập, tính năng khả dụng và ảnh tham chiếu đã được tải lên theo yêu cầu của biểu mẫu.
- **Luồng chính** — Thành viên gửi thông tin sản phẩm và theo dõi lượt chạy. Hệ thống sinh kịch bản và chờ duyệt. Sau khi thành viên duyệt, hệ thống sinh storyboard và lời đọc, điều phối hai tác vụ tạo clip rồi kết xuất.
- **Luồng thay thế** — Thành viên có thể sửa kịch bản trước khi duyệt. Hệ thống lưu bản sửa mới và yêu cầu duyệt đúng bản hiện tại. Nếu thao tác duyệt dùng phiên bản đã cũ, API trả `409`. Nếu một clip lỗi, backend ghi lỗi gốc, yêu cầu hủy nhánh còn lại và bỏ qua kết quả đến muộn.
- **Duyệt tự động (tùy chọn)** — Thành viên có thể bật `autoApprove` khi khởi chạy. Khi đó bước duyệt kịch bản và bước duyệt keyframe được hệ thống duyệt ngay tại chỗ: lượt chạy không chuyển sang `waiting_approval`, bản kịch bản vẫn được lưu thành bản sửa số 1 để các bước sau dùng đúng bản đã duyệt. Khi `autoApprove` vắng mặt hoặc là `false`, hành vi duyệt thủ công giữ nguyên; bước `qa.review` không bao giờ tự duyệt. Nếu lượt chạy đã bị dừng hoặc bước đã được xử lý bởi luồng khác, hệ thống không tạo tác vụ duyệt.
- **Dừng lượt chạy** — Khi thành viên dừng lượt chạy, lượt chạy chuyển sang `cancelling`, các bước chưa chạy bị bỏ qua và backend gửi quyết định `cancel_run` cho mọi clip video đang chạy. Worker hủy tác vụ ở nhà cung cấp, kể cả khi chưa xác nhận được việc hủy, và trả lỗi `run_cancelled`; lượt chạy chuyển sang `cancelled` khi các clip kết thúc. Clip đã hoàn tất trước khi lệnh hủy có hiệu lực vẫn được giữ. Hành vi cũ "để cả hai clip chạy tiếp tới khi xong" không còn áp dụng.
- **Kiểm tra điều khiển có giới hạn** — Mọi tác vụ video đều hỏi backend một quyết định điều khiển ban đầu trước khi gửi tác vụ. Nếu bộ lắng nghe điều khiển của backend không phản hồi, worker thử lại tối đa `CONTROL_INITIAL_CHECK_TIMEOUT_SECONDS` (mặc định 180 giây) rồi trả tác vụ về hàng đợi như lỗi tạm thời; hết ngân sách thử lại, tác vụ kết thúc với `provider_request_failed` thay vì treo vô hạn.
- **Khóa lặp lại** — `POST /api/v1/ad-videos/runs` nhận header `Idempotency-Key` tùy chọn (1–80 ký tự sau khi cắt khoảng trắng). Gửi lại cùng khóa trả về cùng lượt chạy mà không tạo lượt chạy mới; khóa rỗng hoặc dài hơn 80 ký tự bị từ chối `400` với lỗi theo trường `Idempotency-Key`.
- **Kết quả** — Thành viên xem video quảng cáo dài 10 giây khi kết xuất thành công. [Định nghĩa thời lượng](../../../backend/modules/workflow/src/main/java/com/flowcortex/workflow/api/ProductVideoWorkflow.java)

## Thứ tự triển khai

Triển khai worker trước backend. Worker cũ không phân tích được quyết định `cancel_run` và sẽ lỗi khi backend dừng một lượt chạy. Kiểm thử liên quan: [PV-UT-07](testing.md#pv-ut-07) đến [PV-UT-10](testing.md#pv-ut-10), [PV-IT-06](testing.md#pv-it-06).

## Sơ đồ use case

![Use case tạo video quảng cáo](diagrams/images/use-case.svg)

Các thao tác của thành viên nằm trong ranh giới tính năng. [Nguồn PlantUML](diagrams/source/use-case.puml)

## Sơ đồ hoạt động

![Activity tạo video quảng cáo](diagrams/images/activity.svg)

Hai nhánh tạo clip hội tụ trước khi kết xuất. [Nguồn PlantUML](diagrams/source/activity.puml) · [Migration storyboard](../../../backend/boot/app/src/main/resources/db/migration/V2026.10.17.002__product_video_visual_storyboard.sql) · [PV-IT-03](testing.md#pv-it-03)

## Sơ đồ tuần tự

![Sequence tạo video quảng cáo](diagrams/images/sequence.svg)

Ví dụ thành công cho thấy clip 2 trả trước nhưng backend vẫn gửi clip 1 trước clip 2 trong đầu vào kết xuất. Nhánh lỗi cho thấy cách backend xử lý một clip thất bại. [Nguồn PlantUML](diagrams/source/sequence.puml) · [PV-IT-01](testing.md#pv-it-01) · [PV-IT-02](testing.md#pv-it-02)

## Sơ đồ lớp miền

![Các lớp miền của tính năng tạo video quảng cáo](diagrams/images/domain-class.svg)

Sơ đồ mô tả dữ liệu đầu vào, lượt chạy, các bước, tác vụ duyệt và lịch sử bản sửa. [Nguồn PlantUML](diagrams/source/domain-class.puml) · [ERD](../../ERD.md) · [Kiến trúc dùng chung](../../ARCHITECTURE.md)
