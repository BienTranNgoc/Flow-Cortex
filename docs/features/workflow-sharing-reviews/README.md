# Chia sẻ, đánh giá và chuyển workflow

Chủ sở hữu gửi workflow bằng đường dẫn, thành viên đánh giá hoặc báo cáo workflow, quản trị viên chuyển workflow giữa các môi trường bằng tệp. Giao diện dùng các API đã có. Backend chỉ thêm `GET /api/v1/workflows/{id}/report` để biết thành viên đã báo cáo hay chưa. Tính năng không có cờ riêng; ảnh đánh giá cần dịch vụ media đang bật.

## UC-WF-SR-01 — Quản lý đường dẫn chia sẻ

- **Tác nhân** — Chủ sở hữu workflow.
- **Luồng chính** — Nhấn **Chia sẻ** ở trang chi tiết hoặc trình soạn, chọn **Không công khai**, đặt hạn nếu cần rồi sao chép đường dẫn. Hộp thoại liệt kê người đã vào bằng đường dẫn và nhật ký truy cập.
- **Bỏ hạn** — Xóa hạn rồi lưu: đường dẫn giữ nguyên khóa và không hết hạn nữa. API phân biệt `expiresAt: null` (bỏ hạn) với không gửi trường này (giữ hạn cũ).
- **Đổi đường dẫn** — Khóa cũ ngừng hoạt động ngay, người đã có quyền vẫn giữ quyền.
- **Gỡ người** — Người bị gỡ vẫn vào lại được bằng khóa còn hiệu lực. Muốn chặn hẳn, chủ sở hữu đổi đường dẫn trước rồi gỡ.
- **Luồng thay thế** — Bản nháp có khóa nhưng đường dẫn chỉ mở được sau khi xuất bản. Khóa hết hạn không đổi được; chủ sở hữu đặt lại hạn để có khóa mới.

## UC-WF-SR-02 — Mở workflow từ đường dẫn

- **Tác nhân** — Bất kỳ ai có đường dẫn `/w/{khóa}`.
- **Luồng chính** — Trang hiện tên, tác giả và các bước. Thành viên nhấn **Mở quy trình** để nhận quyền và sang trang chi tiết. Người chưa đăng nhập được đưa qua trang đăng nhập rồi quay lại đường dẫn. Thành viên chưa xác minh số điện thoại được đưa qua bước xác minh rồi quay lại đường dẫn.
- **Luồng thay thế** — `410`: đường dẫn hết hạn. `404`: khóa đã đổi, ngừng chia sẻ hoặc không tồn tại; máy chủ cố ý không phân biệt ba trường hợp. `429`: thử quá nhiều lần.

![Activity mở đường dẫn chia sẻ](diagrams/images/activity-share-link.svg)

[Nguồn PlantUML](diagrams/source/activity-share-link.puml)

## UC-WF-SR-03 — Báo cáo workflow

- **Tác nhân** — Thành viên không sở hữu workflow.
- **Luồng chính** — Nhấn biểu tượng lá cờ trên thẻ ở trang Khám phá hoặc ở trang chi tiết, chọn lý do, ghi chi tiết nếu cần rồi gửi. Báo cáo vào hàng đợi kiểm duyệt của quản trị viên.
- **Luồng thay thế** — Đã báo cáo từ trước: hộp thoại hiện trạng thái đó thay cho biểu mẫu. `429`: quá năm báo cáo trong một giờ.

## UC-WF-SR-04 — Viết và đọc đánh giá

- **Tác nhân** — Thành viên thấy được workflow. Chủ sở hữu chỉ đọc.
- **Luồng chính** — Trên trang chi tiết workflow hiển thị thanh tóm tắt gọn (điểm trung bình, tổng số đánh giá, nút mở hộp thoại); riêng quy trình Ad Video chỉ hiện ở bước chọn dạng video (ẩn ở bước nhập thông tin sản phẩm) và xuất hiện lại dưới kết quả sau khi chạy hoàn tất (`COMPLETED`) với nút **Viết đánh giá** nổi bật kèm tự động làm mới trạng thái `canReview`. Khi mở hộp thoại đánh giá 2 cột: cột trái hiển thị tổng quan điểm, 5 thanh phân bổ bấm lọc theo số sao và khối **Đánh giá của bạn** (biểu mẫu inline chọn 1 đến 5 sao, nhận xét tối đa 5.000 ký tự, tối đa 5 ảnh ≤ 5 MB/ảnh); cột phải hiển thị bộ lọc (`Tất cả`, `Có bình luận`, `Có hình ảnh`, sắp xếp mới nhất/hữu ích nhất) và danh sách đánh giá kèm hộp thoại phóng to ảnh (Lightbox), đánh dấu **Hữu ích** và báo cáo.
- **Luồng thay thế** — `GET /api/v1/workflows/{id}/reviews/summary` trả thêm cờ `canReview` (`!owner && hasCompletedRun`): thành viên chưa có lượt chạy hoàn tất thấy nút viết đánh giá ở trạng thái khóa kèm gợi ý cuộn lên chạy thử (máy chủ vẫn chặn `403` khi gọi trực tiếp). Workflow riêng tư không hiện mục đánh giá.

## UC-WF-SR-05 — Xuất và nhập tệp workflow

- **Tác nhân** — Quản trị viên có quyền `workflow.workflow.manage`.
- **Xuất** — Mở báo cáo của một workflow trong trang quản trị rồi nhấn **Xuất tệp**.
- **Kho dữ liệu** — Tệp xuất và bản sao chỉ mang theo các mục chủ quy trình đã cho người khác đọc ([Kho dữ liệu](../workflow-data-store/README.md)).
- **Nhập** — Nhấn **Nhập tệp** ở danh sách workflow. Máy chủ kiểm tra tệp trước; giao diện hiện tên, số bước, số mục và tên các mục kho dữ liệu sẽ được ghi, vấn đề và địa chỉ ngoài. Workflow chỉ được tạo, thành bản nháp của quản trị viên, sau khi xác nhận.
- **Luồng thay thế** — Có lỗi chặn: không nhập được. Có địa chỉ ngoài: phải đánh dấu đã kiểm tra.

![Activity nhập tệp workflow](diagrams/images/activity-import.svg)

[Nguồn PlantUML](diagrams/source/activity-import.puml)

## Sơ đồ use case

![Use case chia sẻ, đánh giá và chuyển workflow](diagrams/images/use-case.svg)

[Nguồn PlantUML](diagrams/source/use-case.puml)

## Kiểm thử

- **WF-SR-IT-01 · UC-WF-SR-02.** Mở đường dẫn, đăng nhập và quay lại không cần khóa; thu hồi thì mất quyền. [aRecipientOpensTheLinkSignsInAndReturnsWithoutTheKey](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/WorkflowShareEndpointsIT.java#L73) · [revokingAndLeavingUnlistedEndAccess](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/WorkflowShareEndpointsIT.java#L97)
- **WF-SR-IT-04 · UC-WF-SR-01.** Không gửi hạn thì giữ hạn cũ, gửi `null` thì bỏ hạn, khóa không đổi. [anAbsentExpiryKeepsTheStoredOneAndANullExpiryRemovesItWithoutChangingTheKey](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/WorkflowShareEndpointsIT.java#L200)
- **WF-SR-IT-05 · UC-WF-SR-02, UC-WF-SR-04.** Tên tác giả không bao giờ là một phần email: hiện tên người dùng, hoặc *Một thành viên* khi chưa có. [aVisitorReadsTheOwnersUsernameOrANeutralWordInsteadOfPartOfTheEmail](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/WorkflowShareEndpointsIT.java#L54) · [aReviewNeverShowsPartOfItsWritersEmail](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/WorkflowReviewEndpointsIT.java#L237)
- **WF-SR-IT-02 · UC-WF-SR-03.** Trạng thái đã báo cáo là của riêng người gọi; workflow không thấy được trả 404, chưa đăng nhập trả 401. [reportedStateIsTheCallersOwnAndHidesUnseenWorkflows](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/WorkflowReportEndpointsIT.java#L77)
- **WF-SR-IT-03 · UC-WF-SR-05.** Thành viên và khách bị từ chối; quản trị viên xuất, kiểm tra và nhập. [aMemberAndAnAnonymousCallerAreRefusedOnTheTransferRoutes](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/WorkflowTransferEndpointsIT.java#L35) · [anAdminExportsReviewsAndImportsAWorkflowAndAReplayAnswersTheSameOne](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/WorkflowTransferEndpointsIT.java#L84)
- **WF-SR-CT-01 · UC-WF-SR-01.** Sao chép, đổi đường dẫn, gỡ người, nhật ký, bản nháp và hết hạn. [sharing.test.tsx](../../../frontend/src/features/workflow/sharing/sharing.test.tsx#L32)
- **WF-SR-CT-02 · UC-WF-SR-02.** Xem trước khi chưa đăng nhập, xác minh số điện thoại rồi quay lại, vào bằng khóa, các câu trả lời 410, 404 và 429. [sharing.test.tsx](../../../frontend/src/features/workflow/sharing/sharing.test.tsx#L169)
- **WF-SR-CT-03 · UC-WF-SR-03.** Bắt buộc lý do, gửi, trạng thái đã báo cáo, từ chối của máy chủ. [reviews.test.tsx](../../../frontend/src/features/workflow/reviews/reviews.test.tsx#L239)
- **WF-SR-CT-04 · UC-WF-SR-04.** Viết, sửa, xóa, ảnh, hữu ích, báo cáo đánh giá, quyền của chủ sở hữu; đánh giá không tải được thì biểu mẫu chạy vẫn dùng được. [reviews.test.tsx](../../../frontend/src/features/workflow/reviews/reviews.test.tsx#L55) · [reviewsBesideStartForm.test.tsx](../../../frontend/src/features/workflow/reviews/reviewsBesideStartForm.test.tsx)
- **WF-SR-CT-05 · UC-WF-SR-05.** Xem trước rồi mới nhập, lỗi chặn, địa chỉ ngoài, mục kho dữ liệu, chọn lại cùng tệp, tệp sai, quyền. [workflowTransfer.test.tsx](../../../admin/src/features/workflows/workflowTransfer.test.tsx#L60)
