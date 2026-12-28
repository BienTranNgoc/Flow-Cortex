# Thùng rác của thành viên

Thành viên xem lại quy trình và tài sản đã xóa, khôi phục hoặc xóa vĩnh viễn. Cờ `FLOWCORTEX_TRASH_ENABLED` mở trang `/trash`, tab **Thùng rác** trong **Không gian của tôi** và các API `/api/v1/trash`. Cờ bật sẵn trong `docker-compose.yml` (`compose.aws.yaml` kế thừa); `application.yml` vẫn để tắt khi chạy ngoài Compose. Mục bị xóa được giữ 30 ngày.

**Kiểm tra khi triển khai** — Máy chủ AWS có thể tự đặt `FLOWCORTEX_TRASH_ENABLED=false` trong tệp môi trường: xem giá trị đang chạy sau mỗi lần triển khai. Khi cờ tắt, tệp tải thẳng vào thư viện không xóa vĩnh viễn được và dung lượng tải lên không bao giờ được trả lại. Lần quét đầu sau khi bật sẽ xóa vĩnh viễn mọi mục đã ở Thùng rác quá 30 ngày.

Việc xóa luôn được ghi vào Thùng rác, kể cả khi cờ tắt. Khi bật cờ, những mục còn trong hạn sẽ hiện ra. Khi cờ tắt, xóa quy trình vẫn tạm dừng lịch và chặn đường dẫn chia sẻ.

## UC-TR-01 — Xóa quy trình vào Thùng rác

- **Tác nhân** — Chủ sở hữu quy trình.
- **Luồng chính** — Nhấn **Xóa quy trình** trong trình soạn. Quy trình biến khỏi mọi danh sách, đường dẫn `/w/{khóa}` trả `404`, mọi lịch chạy tạm dừng và thành viên khác có lịch nhận thông báo. Lịch sử chạy vẫn xem được.
- **Luồng thay thế** — Quản trị viên xóa quy trình của người khác: quy trình không vào Thùng rác của chủ sở hữu, để chủ sở hữu không tự hoàn tác quyết định đó.

## UC-TR-02 — Xem Thùng rác

- **Tác nhân** — Thành viên.
- **Luồng chính** — Mở **Thùng rác**. Mỗi mục có loại, tên, ngày xóa, người xóa và số ngày còn lại. Lọc theo loại, sắp xếp theo mới xóa hoặc sắp hết hạn.
- **Người xóa** — Nếu chính thành viên xóa thì hiện tên của họ. Nếu nhân viên xóa thì chỉ ghi là nhân viên; API không trả tên hay mã của nhân viên.

## UC-TR-03 — Khôi phục

- **Tác nhân** — Thành viên sở hữu mục.
- **Luồng chính** — Nhấn **Khôi phục**. Quy trình trở về trạng thái riêng tư, không còn khóa chia sẻ và người từng vào bằng đường dẫn mất quyền. Lịch chạy vẫn tạm dừng để không tự tốn tín dụng.
- **Luồng thay thế** — Mục không còn: `404`. Mục đang bận: `409` kèm lý do.

## UC-TR-04 — Xóa vĩnh viễn

- **Tác nhân** — Thành viên sở hữu mục, hoặc bộ quét khi hết hạn.
- **Luồng chính** — Nhấn **Xóa vĩnh viễn** rồi xác nhận. Máy chủ xóa bước, phiên bản, lịch, đánh giá và ảnh đánh giá. Nếu quy trình từng chạy, dòng quy trình được giữ và đánh dấu `purged_at` để lịch sử chạy còn tên.
- **Luồng thay thế** — Còn lần chạy chưa kết thúc: `409`, mục vẫn ở trong Thùng rác.

![Activity xóa và khôi phục quy trình](diagrams/images/activity-workflow-trash.svg)

[Nguồn PlantUML](diagrams/source/activity-workflow-trash.puml)

## Phim của Xưởng Phim

Loại `film`. Chủ phim chuyển phim vào Thùng rác từ trang phim; khôi phục chỉ bỏ dấu xóa và không gì tự chạy; xóa vĩnh viễn bị chặn (`409`) khi phim còn lần làm chưa chốt. Chi tiết: [Xưởng Phim](../film-studio/README.md#chuyển-vào-thùng-rác).

## Loại chưa có trong Thùng rác

- **Thực thể** — đã có xóa mềm nhưng module chưa ghi vào Thùng rác.
- **Lần chạy** — đã có xóa mềm nhưng số liệu sử dụng và tín dụng vẫn đếm lần chạy đã xóa, nên chưa có cách xóa vĩnh viễn an toàn.
- **Cuộc trò chuyện** — đang xóa hẳn ngay.

## Sơ đồ use case

![Use case Thùng rác](diagrams/images/use-case.svg)

[Nguồn PlantUML](diagrams/source/use-case.puml)

## Kiểm thử

- **TR-IT-01 · UC-TR-01, UC-TR-03.** Xóa, liệt kê, dừng lịch và đường dẫn, khôi phục về riêng tư: `aDeletedWorkflowIsListedItsLinkAndSchedulesStopAndRestoreBringsItBackPrivate`, `aWorkflowStaffDeletedIsNotInItsOwnersTrash`. [WorkflowTrashIT](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/WorkflowTrashIT.java)
- **TR-IT-02 · UC-TR-04.** Xóa vĩnh viễn giữ lịch sử, xóa cả dòng khi chưa từng chạy, chặn khi còn lần chạy: `deletingForGoodRemovesTheDefinitionButKeepsTheRunHistory`, `deletingANeverRunWorkflowForGoodRemovesItsRow`, `anUnfinishedRunBlocksDeletingForGoodAndTheItemStays`. [WorkflowTrashIT](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/WorkflowTrashIT.java)
- **TR-IT-03 · UC-TR-03, UC-TR-04.** Người khác không khôi phục hay xóa được: `anotherMemberCanNeitherRestoreNorDeleteItForGood`. [WorkflowTrashIT](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/WorkflowTrashIT.java)
- **TR-IT-04 · UC-TR-02.** Người xóa là thành viên hay nhân viên, không lộ tên nhân viên: `saysWhetherTheMemberOrStaffDeletedItWithoutNamingStaff`. [TrashListIT](../../../backend/boot/app/src/test/java/com/flowcortex/app/trash/TrashListIT.java)
- **TR-UT-01 · UC-TR-01, UC-TR-04.** Ghi Thùng rác, báo chủ lịch khác, lý do chặn. [WorkflowTrashTest](../../../backend/modules/workflow/src/test/java/com/flowcortex/workflow/application/WorkflowTrashTest.java)
- **TR-CT-01 · UC-TR-02 đến UC-TR-04.** Danh sách, người xóa, lọc, khôi phục, xác nhận xóa, lỗi, cổng tính năng. [TrashPage.test.tsx](../../../frontend/src/features/trash/TrashPage.test.tsx)
