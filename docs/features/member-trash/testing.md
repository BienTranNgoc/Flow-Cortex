# Kiểm thử thùng rác của thành viên

Danh mục ca kiểm thử tiêu biểu cho [Thùng rác của thành viên](README.md). Giữ nguyên toàn bộ mã ca `TR-UT-01`, `TR-CT-01`, `TR-IT-01` đến `TR-IT-04` và dẫn tới các hàm test thực tế.

## Unit test

### TR-UT-01

- **UC liên quan** — [UC-TR-01](README.md#uc-tr-01--xóa-quy-trình-vào-thùng-rác), [UC-TR-04](README.md#uc-tr-04--xóa-vĩnh-viễn).
- **Mục tiêu** — Xác nhận chủ sở hữu xóa quy trình thì ghi `TrashRecord` và chỉ gửi `NotificationRequested` cho thành viên khác có lịch bị tạm dừng; quản trị viên xóa không ghi vào Thùng rác của chủ sở hữu; mục không tồn tại hoặc mã không phải UUID trả `Gone`; quy trình còn lượt chạy chưa xong trả `PurgeOutcome.Blocked("workflow.trash.running")` mà không gọi xóa.
- **Điều kiện** — Mock `WorkflowTrashStore`, `TrashBin`, `ApplicationEventPublisher`, `MediaJobs`.
- **Dữ liệu** — Quy trình của `ANA` có lịch của `ANA` và `BEN`; thao tác xóa bởi `ANA` hoặc `BEN`; `hasLiveRun = true`.
- **Các bước** — Gọi `WorkflowTrash.deleted`, `WorkflowTrashProvider.restore` và `WorkflowTrashProvider.purge` theo từng kịch bản.
- **Kết quả mong đợi** — Chỉ `BEN` nhận thông báo khi `ANA` xóa; `BEN` xóa không ghi `TrashBin`; `hasLiveRun = true` trả `Blocked` và không gọi `store.purge`.
- **Liên kết kiểm thử** — [Ghi Thùng rác và báo chủ lịch khác](../../../backend/modules/workflow/src/test/java/com/flowcortex/workflow/application/WorkflowTrashTest.java#L45) · [Nhân viên xóa không vào Thùng rác chủ sở hữu](../../../backend/modules/workflow/src/test/java/com/flowcortex/workflow/application/WorkflowTrashTest.java#L61) · [Mục không còn trả Gone](../../../backend/modules/workflow/src/test/java/com/flowcortex/workflow/application/WorkflowTrashTest.java#L68) · [Chặn xóa vĩnh viễn khi còn lượt chạy](../../../backend/modules/workflow/src/test/java/com/flowcortex/workflow/application/WorkflowTrashTest.java#L79)

## Component test

### TR-CT-01

- **UC liên quan** — [UC-TR-02](README.md#uc-tr-02--xem-thùng-rác), [UC-TR-03](README.md#uc-tr-03--khôi-phục), [UC-TR-04](README.md#uc-tr-04--xóa-vĩnh-viễn).
- **Mục tiêu** — Xác nhận `TrashPage` hiển thị loại, tên, số ngày còn lại, cảnh báo tệp tải lên trong Thùng rác vẫn tính vào dung lượng lưu trữ, phân biệt người xóa là thành viên hay nhân viên FlowCortex (không nêu tên nhân viên), khôi phục trả tiêu điểm về tiêu đề, xác nhận xóa vĩnh viễn, xử lý lỗi `409` và cổng tính năng `TrashFeatureGate`.
- **Điều kiện** — Ứng dụng thành viên mở `/trash`.
- **Dữ liệu** — Mục `workflow` (`27 days left`, `deletedBy: 'member'`) và mục `asset` (`1 day left`, `deletedBy: 'staff'`).
- **Các bước** — Mở `/trash`, kiểm tra từng dòng, bấm khôi phục, xác nhận xóa vĩnh viễn và kiểm tra cổng tính năng.
- **Kết quả mong đợi** — Hiển thị đúng nhãn người xóa, thông báo dung lượng, gọi `POST /api/v1/trash/restore` / `purge` đúng payload và cập nhật danh sách.
- **Liên kết kiểm thử** — [Hiển thị danh sách và số ngày còn lại](../../../frontend/src/features/trash/TrashPage.test.tsx#L65) · [Cảnh báo dung lượng thư viện](../../../frontend/src/features/trash/TrashPage.test.tsx#L76) · [Phân biệt thành viên hay nhân viên xóa](../../../frontend/src/features/trash/TrashPage.test.tsx#L84) · [Khôi phục và tiêu điểm](../../../frontend/src/features/trash/TrashPage.test.tsx#L96)

## Integration test

### TR-IT-01

- **UC liên quan** — [UC-TR-01](README.md#uc-tr-01--xóa-quy-trình-vào-thùng-rác), [UC-TR-03](README.md#uc-tr-03--khôi-phục).
- **Mục tiêu** — Xác nhận xóa quy trình đưa mục vào `GET /api/v1/trash?type=workflow`, đường dẫn `/w/{khóa}` trả `404`, lịch chạy chuyển `paused` (`workflowUnavailable`), lịch sử chạy vẫn đọc được; khôi phục trả quy trình về `private`, không phục hồi liên kết cũ và giữ lịch tạm dừng; quy trình do nhân viên xóa không vào Thùng rác chủ sở hữu.
- **Điều kiện** — `flowcortex.trash.enabled=true`, PostgreSQL thực.
- **Dữ liệu** — Quy trình `unlisted` có khóa chia sẻ, lịch chạy của người khác và một lượt chạy hoàn tất.
- **Các bước** — Gọi `DELETE /api/v1/workflows/{id}`, kiểm tra Thùng rác/liên kết/lịch/lịch sử chạy, gọi `POST /api/v1/trash/restore`, và thử luồng xóa từ `/api/v1/admin/workflows/{id}`.
- **Kết quả mong đợi** — Sau khôi phục, `visibility = private`, người từng mở bằng khóa nhận `404`, lịch vẫn `paused`, khôi phục lại lần hai trả `404`; quy trình nhân viên xóa trả `404` khi chủ sở hữu gọi khôi phục.
- **Liên kết kiểm thử** — [Xóa, dừng liên kết/lịch và khôi phục về riêng tư](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/WorkflowTrashIT.java#L52) · [Nhân viên xóa không vào Thùng rác chủ sở hữu](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/WorkflowTrashIT.java#L142)

### TR-IT-02

- **UC liên quan** — [UC-TR-04](README.md#uc-tr-04--xóa-vĩnh-viễn).
- **Mục tiêu** — Xác nhận xóa vĩnh viễn xóa toàn bộ bước, phiên bản, lịch, đánh dấu nhưng giữ dòng quy trình có `purged_at` để lịch sử chạy còn tên; nếu quy trình chưa từng chạy thì xóa hẳn dòng; nếu còn lượt chạy `waiting_approval` thì từ chối `409` và giữ mục trong Thùng rác.
- **Điều kiện** — Quy trình đang ở trong Thùng rác với 3 kịch bản: từng chạy xong, chưa từng chạy, còn lượt chờ duyệt.
- **Dữ liệu** — `POST /api/v1/trash/purge` trên từng kịch bản.
- **Các bước** — Gọi `purge` rồi kiểm tra bảng `workflow`, `workflow_step`, `workflow_version`, `workflow_schedule`, `workflow_bookmark` và `/api/v1/runs`.
- **Kết quả mong đợi** — Kịch bản từng chạy giữ tên trong `/api/v1/runs`; chưa từng chạy xóa hẳn khỏi bảng `workflow`; còn lượt đang mở trả `409` và vẫn khôi phục được.
- **Liên kết kiểm thử** — [Xóa vĩnh viễn giữ lịch sử chạy](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/WorkflowTrashIT.java#L94) · [Chưa từng chạy xóa hẳn dòng](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/WorkflowTrashIT.java#L112) · [Còn lượt chưa xong chặn 409](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/WorkflowTrashIT.java#L123)

### TR-IT-03

- **UC liên quan** — [UC-TR-03](README.md#uc-tr-03--khôi-phục), [UC-TR-04](README.md#uc-tr-04--xóa-vĩnh-viễn).
- **Mục tiêu** — Đảm bảo thành viên khác không thể khôi phục hay xóa vĩnh viễn mục trong Thùng rác của chủ sở hữu (`404`), và yêu cầu ẩn danh bị chặn `401`.
- **Điều kiện** — Quy trình của `owner` nằm trong Thùng rác; người gọi là thành viên khác hoặc không có token.
- **Dữ liệu** — `POST /api/v1/trash/restore` và `POST /api/v1/trash/purge`.
- **Các bước** — Gọi bằng token người khác, không có token, rồi gọi lại bằng token chủ sở hữu.
- **Kết quả mong đợi** — Người khác nhận `404`, ẩn danh nhận `401`, chủ sở hữu khôi phục được `200`.
- **Liên kết kiểm thử** — [Cách ly chủ sở hữu khi khôi phục và xóa vĩnh viễn](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/WorkflowTrashIT.java#L132)

### TR-IT-04

- **UC liên quan** — [UC-TR-02](README.md#uc-tr-02--xem-thùng-rác).
- **Mục tiêu** — Xác nhận `GET /api/v1/trash` phân biệt người xóa là thành viên hay nhân viên mà không trả tên hay mã của nhân viên.
- **Điều kiện** — `flowcortex.trash.enabled=true`, có mục do thành viên xóa và mục do nhân viên xóa.
- **Dữ liệu** — Các `TrashRecord` tạo qua cổng `TrashBin`.
- **Các bước** — Gọi `GET /api/v1/trash` bằng token chủ sở hữu.
- **Kết quả mong đợi** — Mục do thành viên xóa có tên người xóa; mục do nhân viên xóa trả `deletedBy = "staff"` và không lộ tên/mã nhân viên.
- **Liên kết kiểm thử** — [TrashListIT](../../../backend/boot/app/src/test/java/com/flowcortex/app/trash/TrashListIT.java)

## Nghiệm thu thủ công

### TR-AC-01

- **UC liên quan** — [UC-TR-01](README.md#uc-tr-01--xóa-quy-trình-vào-thùng-rác) đến [UC-TR-04](README.md#uc-tr-04--xóa-vĩnh-viễn).
- **Trạng thái** — **Chưa tự động hóa (kiểm tra vận hành và bộ quét hết hạn 30 ngày).**
- **Mục tiêu** — Xác nhận sau khi triển khai, giá trị `FLOWCORTEX_TRASH_ENABLED` đang bật trên môi trường đích, tab **Thùng rác** hiển thị trong **Không gian của tôi**, và lần quét bộ quét hằng ngày xóa vĩnh viễn đúng các mục quá 30 ngày.
- **Điều kiện** — Môi trường chạy thực có cờ `FLOWCORTEX_TRASH_ENABLED=true`.
- **Các bước** — Kiểm tra biến môi trường thực tế, xóa một quy trình và một tài sản thư viện, kiểm tra hiển thị trên `/trash`, khôi phục và xóa vĩnh viễn.
- **Kết quả mong đợi** — Thao tác hoạt động đúng và dung lượng tệp thư viện được giải phóng sau khi xóa vĩnh viễn.
