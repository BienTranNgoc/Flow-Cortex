# Thùng rác của thành viên

Thành viên xem lại quy trình và tài sản đã xóa, khôi phục hoặc xóa vĩnh viễn. Cờ `FLOWCORTEX_TRASH_ENABLED` mở trang `/trash`, tab **Thùng rác** trong **Không gian của tôi** và các API `/api/v1/trash`. Cờ bật sẵn trong `docker-compose.yml` (`compose.aws.yaml` kế thừa); `application.yml` vẫn để tắt khi chạy ngoài Compose. Mục bị xóa được giữ 30 ngày.

## UC-TR-01 — Xóa quy trình vào Thùng rác

- **Tác nhân** — Chủ sở hữu quy trình (Thành viên), Quản trị viên (luồng thay thế).
- **Điều kiện trước** — Chủ sở hữu đang mở trình soạn thảo quy trình của mình. Việc ghi vào Thùng rác diễn ra ngay cả khi cờ `FLOWCORTEX_TRASH_ENABLED` đang tắt.
- **Luồng chính** — Chủ sở hữu nhấn **Xóa quy trình** (`DELETE /api/v1/workflows/{id}`). Quy trình biến khỏi mọi danh sách, đường dẫn `/w/{khóa}` trả `404`, mọi lịch chạy chuyển sang tạm dừng (`workflowUnavailable`), thành viên khác có lịch trên quy trình nhận thông báo, và mục được ghi vào `trash_entry` của chủ sở hữu. Lịch sử chạy vẫn xem được.
- **Luồng thay thế** — Quản trị viên xóa quy trình của người khác qua `/api/v1/admin/workflows/{id}`: quy trình không vào Thùng rác của chủ sở hữu để chủ sở hữu không tự hoàn tác quyết định đó.
- **Ngoại lệ** — Người không phải chủ sở hữu không xóa được qua API thành viên.
- **Kết quả** — Quy trình bị xóa mềm, lưu chỉ mục trong Thùng rác trong 30 ngày và bảo toàn lịch sử chạy.
- **Kiểm thử** — [TR-UT-01](testing.md#tr-ut-01) · [TR-IT-01](testing.md#tr-it-01)

## UC-TR-02 — Xem Thùng rác

- **Tác nhân** — Thành viên.
- **Điều kiện trước** — Đã đăng nhập và cờ `FLOWCORTEX_TRASH_ENABLED` đang bật.
- **Luồng chính** — Thành viên mở `/trash` hoặc tab **Thùng rác** trong **Không gian của tôi** (`GET /api/v1/trash`). Mỗi mục hiển thị loại, tên, vị trí gốc, ngày xóa, người xóa và số ngày còn lại. Thành viên có thể lọc theo loại (`workflow`, `asset`), sắp xếp theo mới xóa hoặc sắp hết hạn. Khi có tệp tải lên trong Thùng rác, trang thông báo các tệp này vẫn tính vào dung lượng lưu trữ.
- **Luồng thay thế** — Nếu chính thành viên xóa thì hiện tên của họ (`deletedBy: "member"`). Nếu nhân viên xóa thì chỉ ghi là nhân viên FlowCortex (`deletedBy: "staff"`); API không trả tên hay mã của nhân viên.
- **Ngoại lệ** — Khi cờ tắt, trang `/trash` bị chặn bởi cổng tính năng và các mục chỉ xuất hiện khi bật lại cờ trong hạn 30 ngày.
- **Kết quả** — Thành viên nắm rõ mọi mục đang chờ hết hạn và quyết định khôi phục hay xóa vĩnh viễn.
- **Kiểm thử** — [TR-CT-01](testing.md#tr-ct-01) · [TR-IT-04](testing.md#tr-it-04)

## UC-TR-03 — Khôi phục

- **Tác nhân** — Thành viên sở hữu mục.
- **Điều kiện trước** — Mục đang ở trong Thùng rác của chính thành viên và chưa hết hạn.
- **Luồng chính** — Thành viên nhấn **Khôi phục** (`POST /api/v1/trash/restore`). Quy trình trở về trạng thái riêng tư (`private`), không còn khóa chia sẻ (người từng vào bằng đường dẫn mất quyền), lịch chạy vẫn tạm dừng để không tự tốn tín dụng, và tiêu điểm chuyển về tiêu đề trang sau khi thông báo thành công.
- **Luồng thay thế** — Các mục khác loại (như tài sản thư viện) khôi phục về vị trí gốc qua provider tương ứng.
- **Ngoại lệ** — Mục không còn hoặc thuộc người khác trả `404`; chưa đăng nhập trả `401`; mục đang bận trả `409` kèm lý do.
- **Kết quả** — Mục quay lại không gian làm việc của chủ sở hữu một cách an toàn ở trạng thái riêng tư.
- **Kiểm thử** — [TR-UT-01](testing.md#tr-ut-01) · [TR-CT-01](testing.md#tr-ct-01) · [TR-IT-01](testing.md#tr-it-01) · [TR-IT-03](testing.md#tr-it-03)

## UC-TR-04 — Xóa vĩnh viễn

- **Tác nhân** — Thành viên sở hữu mục, Bộ quét hằng ngày (khi hết hạn 30 ngày).
- **Điều kiện trước** — Mục đang ở trong Thùng rác của chủ sở hữu (hoặc đã vượt quá 30 ngày với bộ quét).
- **Luồng chính** — Thành viên nhấn **Xóa vĩnh viễn** rồi xác nhận (`POST /api/v1/trash/purge`), hoặc bộ quét hằng ngày tự xử lý mục hết hạn. Máy chủ xóa bước, phiên bản, lịch, đánh dấu, đánh giá và ảnh đánh giá. Nếu quy trình từng chạy, dòng quy trình được giữ và đánh dấu `purged_at` để lịch sử chạy còn tên; nếu chưa từng chạy, xóa hẳn dòng quy trình.
- **Luồng thay thế** — Với tệp tải lên trong thư viện, xóa vĩnh viễn giải phóng dung lượng lưu trữ của thành viên.
- **Ngoại lệ** — Nếu quy trình còn lần chạy chưa kết thúc (ví dụ `waiting_approval`), máy chủ từ chối `409` (`workflow.trash.running`) và mục vẫn nằm lại trong Thùng rác. Người khác gọi xóa vĩnh viễn nhận `404`.
- **Kết quả** — Định nghĩa/tài sản bị xóa vĩnh viễn mà không làm hỏng lịch sử chạy hiện có.
- **Kiểm thử** — [TR-UT-01](testing.md#tr-ut-01) · [TR-CT-01](testing.md#tr-ct-01) · [TR-IT-02](testing.md#tr-it-02) · [TR-IT-03](testing.md#tr-it-03) · [TR-AC-01](testing.md#tr-ac-01)

## Quy tắc nghiệp vụ, vận hành và phạm vi chưa hỗ trợ

- **Kiểm tra khi triển khai** — Máy chủ AWS có thể tự đặt `FLOWCORTEX_TRASH_ENABLED=false` trong tệp môi trường: cần kiểm tra giá trị đang chạy sau mỗi lần triển khai. Khi cờ tắt, tệp tải thẳng vào thư viện không xóa vĩnh viễn được và dung lượng tải lên không được trả lại. Lần quét đầu sau khi bật sẽ xóa vĩnh viễn mọi mục đã ở Thùng rác quá 30 ngày.
- Việc xóa luôn được ghi vào Thùng rác kể cả khi cờ tắt; khi cờ tắt, xóa quy trình vẫn tạm dừng lịch và chặn đường dẫn chia sẻ.
- **Loại chưa có trong Thùng rác**:
  - **Thực thể** — đã có xóa mềm nhưng module chưa ghi vào Thùng rác.
  - **Lần chạy** — đã có xóa mềm nhưng số liệu sử dụng và tín dụng vẫn đếm lần chạy đã xóa, nên chưa có cách xóa vĩnh viễn an toàn.
  - **Cuộc trò chuyện** — đang xóa hẳn ngay.

## Sơ đồ use case

![Use case Thùng rác](diagrams/images/use-case.svg)

Phân tách tác vụ xóa vào Thùng rác, xem/lọc, khôi phục, xóa vĩnh viễn của thành viên, xóa quản trị và bộ quét hằng ngày. [Nguồn PlantUML](diagrams/source/use-case.puml)

## Sơ đồ hoạt động

![Activity xóa và khôi phục quy trình](diagrams/images/activity-workflow-trash.svg)

Luồng xóa mềm quy trình vào Thùng rác, khôi phục về trạng thái riêng tư hoặc xóa vĩnh viễn có giữ `purged_at` khi đã từng chạy. [Nguồn PlantUML](diagrams/source/activity-workflow-trash.puml)

## Sơ đồ tuần tự

![Sequence thùng rác của thành viên](diagrams/images/sequence.svg)

Tương tác giữa giao diện thành viên, backend, `WorkflowTrashProvider` và PostgreSQL khi xóa quy trình, liệt kê Thùng rác, khôi phục và xóa vĩnh viễn. [Nguồn PlantUML](diagrams/source/sequence.puml)

## Sơ đồ lớp miền

Không áp dụng sơ đồ lớp miền riêng: Thùng rác dùng bảng chỉ mục đa hình đơn lẻ `trash_entry` không có khóa ngoại sang các module sở hữu ([ERD](../../ERD.md)), giao tiếp qua cổng SPI `TrashBin` và các provider theo từng loại mục (`WorkflowTrashProvider`), không tạo đồ thị quan hệ đa thực thể riêng trong module `trash`.

## Kiểm thử

Danh mục ca kiểm thử chi tiết nằm tại [testing.md](testing.md):

- [TR-UT-01](testing.md#tr-ut-01) — Ghi Thùng rác, báo chủ lịch khác, bỏ qua khi nhân viên xóa và chặn xóa khi còn lượt chạy ([WorkflowTrashTest](../../../backend/modules/workflow/src/test/java/com/flowcortex/workflow/application/WorkflowTrashTest.java)).
- [TR-CT-01](testing.md#tr-ct-01) — Danh sách, cảnh báo dung lượng, người xóa, khôi phục và cổng tính năng ([TrashPage.test.tsx](../../../frontend/src/features/trash/TrashPage.test.tsx)).
- [TR-IT-01](testing.md#tr-it-01) — Xóa, liệt kê, dừng lịch/đường dẫn và khôi phục về riêng tư ([WorkflowTrashIT](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/WorkflowTrashIT.java#L52)).
- [TR-IT-02](testing.md#tr-it-02) — [Xóa vĩnh viễn định nghĩa nhưng giữ lịch sử chạy](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/WorkflowTrashIT.java#L94), xóa hẳn khi chưa chạy và chặn `409` khi còn lượt chạy.
- [TR-IT-03](testing.md#tr-it-03) — Cách ly chủ sở hữu khi khôi phục/xóa vĩnh viễn (`404`/`401`).
- [TR-IT-04](testing.md#tr-it-04) — Phân biệt thành viên hay nhân viên xóa mà không lộ tên nhân viên ([TrashListIT](../../../backend/boot/app/src/test/java/com/flowcortex/app/trash/TrashListIT.java)).
