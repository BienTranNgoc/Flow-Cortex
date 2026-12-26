# Kiểm thử chia sẻ, đánh giá và chuyển workflow

Danh mục ca tiêu biểu cho [UC-WF-SR-01](README.md#uc-wf-sr-01--quản-lý-đường-dẫn-chia-sẻ) đến [UC-WF-SR-05](README.md#uc-wf-sr-05--xuất-và-nhập-tệp-workflow). Ghi kết quả thực tế theo [hướng dẫn kiểm thử](../../TESTING.md).

## Integration test

### WF-SR-IT-01

- **UC** — UC-WF-SR-02
- **Mục tiêu** — Người nhận mở đường dẫn `/w/{khóa}`, đăng nhập, quay lại trang chi tiết không cần khóa; thu hồi quyền hoặc rời chế độ Không công khai chấm dứt quyền truy cập.
- **Điều kiện & Dữ liệu** — Workflow đã xuất bản ở chế độ `UNLISTED` có khóa hợp lệ.
- **Bước** — Mở liên kết, xác thực, nhận quyền, rồi chủ sở hữu thu hồi quyền và chuyển về `PRIVATE`.
- **Kết quả mong đợi** — Nhận quyền thành công khi mở link và mất quyền truy cập sau khi thu hồi/đổi chế độ.
- **Bằng chứng** — [aRecipientOpensTheLinkSignsInAndReturnsWithoutTheKey](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/WorkflowShareEndpointsIT.java#L73) · [revokingAndLeavingUnlistedEndAccess](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/WorkflowShareEndpointsIT.java#L97)

### WF-SR-IT-02

- **UC** — UC-WF-SR-03
- **Mục tiêu** — `GET /api/v1/workflows/{id}/report` trả trạng thái đã báo cáo của riêng người gọi; ẩn workflow không thấy với `404` và từ chối chưa đăng nhập `401`.
- **Điều kiện & Dữ liệu** — Workflow công khai và riêng tư với nhiều thành viên.
- **Bước** — Thành viên A báo cáo workflow rồi kiểm tra bằng A, B, người không thấy và khách chưa đăng nhập.
- **Kết quả mong đợi** — Chỉ A thấy đã báo cáo; workflow không thấy trả `404`; khách trả `401`.
- **Bằng chứng** — [reportedStateIsTheCallersOwnAndHidesUnseenWorkflows](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/WorkflowReportEndpointsIT.java#L77)

### WF-SR-IT-03

- **UC** — UC-WF-SR-05
- **Mục tiêu** — Thành viên thường và khách bị từ chối tuyến xuất/nhập; quản trị viên có quyền `workflow.workflow.manage` xuất, kiểm tra xem trước, nhập thành bản nháp và gửi lặp trả cùng workflow.
- **Điều kiện & Dữ liệu** — Tài khoản khách, thành viên và quản trị viên.
- **Bước** — Gọi tuyến transfer bằng ba vai trò và thực hiện đủ chuỗi export → preview → import → replay.
- **Kết quả mong đợi** — Khách/thành viên bị chặn; quản trị viên nhập thành công và chống tạo trùng khi gửi lặp.
- **Bằng chứng** — [aMemberAndAnAnonymousCallerAreRefusedOnTheTransferRoutes](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/WorkflowTransferEndpointsIT.java#L35) · [anAdminExportsReviewsAndImportsAWorkflowAndAReplayAnswersTheSameOne](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/WorkflowTransferEndpointsIT.java#L84)

### WF-SR-IT-04

- **UC** — UC-WF-SR-01
- **Mục tiêu** — Không gửi `expiresAt` giữ nguyên hạn cũ; gửi `expiresAt: null` bỏ hạn hết hạn mà không làm đổi khóa đường dẫn.
- **Điều kiện & Dữ liệu** — Workflow `UNLISTED` đang có hạn sử dụng.
- **Bước** — Cập nhật không gửi `expiresAt`, sau đó cập nhật với `expiresAt: null`.
- **Kết quả mong đợi** — Phân biệt chính xác thiếu trường với `null`, giữ nguyên `unlistedKey`.
- **Bằng chứng** — [anAbsentExpiryKeepsTheStoredOneAndANullExpiryRemovesItWithoutChangingTheKey](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/WorkflowShareEndpointsIT.java#L200)

### WF-SR-IT-05

- **UC** — UC-WF-SR-02, UC-WF-SR-04
- **Mục tiêu** — Tên tác giả trên trang xem trước đường dẫn và trên đánh giá không bao giờ lộ một phần email (hiển thị tên người dùng hoặc *Một thành viên*).
- **Điều kiện & Dữ liệu** — Tác giả/người đánh giá có và không có username.
- **Bước** — Đọc xem trước đường dẫn chia sẻ và danh sách đánh giá.
- **Kết quả mong đợi** — Không chuỗi nào chứa phần cục bộ hay tên miền của email.
- **Bằng chứng** — [aVisitorReadsTheOwnersUsernameOrANeutralWordInsteadOfPartOfTheEmail](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/WorkflowShareEndpointsIT.java#L54) · [aReviewNeverShowsPartOfItsWritersEmail](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/WorkflowReviewEndpointsIT.java#L237)

## Component test

### WF-SR-CT-01

- **UC** — UC-WF-SR-01
- **Mục tiêu** — Hộp thoại chia sẻ hỗ trợ sao chép đường dẫn, đặt/bỏ hạn, đổi khóa, gỡ người, xem nhật ký truy cập và thông báo cho bản nháp/khóa hết hạn.
- **Điều kiện & Dữ liệu** — Thành phần hộp thoại chia sẻ ở các trạng thái bản nháp, đang hoạt động và hết hạn.
- **Bước** — Thao tác từng nút trên hộp thoại chia sẻ.
- **Kết quả mong đợi** — Gửi đúng API và cập nhật danh sách người nhận cùng nhật ký.
- **Bằng chứng** — [sharing.test.tsx](../../../frontend/src/features/workflow/sharing/sharing.test.tsx#L32)

### WF-SR-CT-02

- **UC** — UC-WF-SR-02
- **Mục tiêu** — Trang `/w/{khóa}` xem trước khi chưa đăng nhập, điều hướng qua đăng nhập/xác minh SĐT rồi quay lại, nhận quyền và xử lý lỗi `410`, `404`, `429`.
- **Điều kiện & Dữ liệu** — Trang đường dẫn chia sẻ với các trạng thái phiên và mã lỗi phản hồi.
- **Bước** — Render trang `/w/{khóa}` cho từng kịch bản.
- **Kết quả mong đợi** — Điều hướng mượt và hiển thị đúng thông điệp lỗi.
- **Bằng chứng** — [sharing.test.tsx](../../../frontend/src/features/workflow/sharing/sharing.test.tsx#L169)

### WF-SR-CT-03

- **UC** — UC-WF-SR-03
- **Mục tiêu** — Hộp thoại báo cáo workflow yêu cầu chọn lý do, gửi báo cáo, hiển thị trạng thái đã báo cáo và xử lý lỗi từ chối (gồm `429`).
- **Điều kiện & Dữ liệu** — Hộp thoại báo cáo trên thẻ và trang chi tiết.
- **Bước** — Gửi thiếu lý do, gửi hợp lệ và mở lại khi đã báo cáo.
- **Kết quả mong đợi** — Chặn gửi thiếu lý do, chuyển sang trạng thái đã báo cáo sau khi gửi.
- **Bằng chứng** — [reviews.test.tsx](../../../frontend/src/features/workflow/reviews/reviews.test.tsx#L239)

### WF-SR-CT-04

- **UC** — UC-WF-SR-04
- **Mục tiêu** — Khối đánh giá hỗ trợ viết, sửa, xóa, tải tối đa 5 ảnh, đánh dấu hữu ích, báo cáo, tôn trọng `canReview`/chủ sở hữu và không làm hỏng biểu mẫu chạy khi lỗi tải đánh giá.
- **Điều kiện & Dữ liệu** — Khối đánh giá và biểu mẫu bắt đầu chạy workflow.
- **Bước** — Thực hiện CRUD đánh giá, kiểm tra chủ sở hữu chỉ đọc và mô phỏng lỗi mạng đánh giá.
- **Kết quả mong đợi** — Đủ chức năng đánh giá và cách ly lỗi khỏi biểu mẫu khởi chạy.
- **Bằng chứng** — [reviews.test.tsx](../../../frontend/src/features/workflow/reviews/reviews.test.tsx#L55) · [reviewsBesideStartForm.test.tsx](../../../frontend/src/features/workflow/reviews/reviewsBesideStartForm.test.tsx)

### WF-SR-CT-05

- **UC** — UC-WF-SR-05
- **Mục tiêu** — Giao diện xuất/nhập tệp quản trị yêu cầu xem trước trước khi nhập, khóa khi có lỗi chặn, buộc xác nhận địa chỉ ngoài, hiện mục kho dữ liệu, cho chọn lại cùng tệp, báo tệp sai và tuân thủ phân quyền.
- **Điều kiện & Dữ liệu** — `workflowTransfer.test.tsx` trong ứng dụng admin.
- **Bước** — Chọn tệp hợp lệ, tệp có lỗi chặn, tệp có địa chỉ ngoài và tệp sai định dạng.
- **Kết quả mong đợi** — Chỉ cho phép tạo bản nháp sau khi đủ điều kiện xác nhận.
- **Bằng chứng** — [workflowTransfer.test.tsx](../../../admin/src/features/workflows/workflowTransfer.test.tsx#L60)
