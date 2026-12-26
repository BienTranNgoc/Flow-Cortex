# Phân biệt sự kiện và kết quả nghiệp vụ

## Media và điều khiển video

Đối chiếu [schema](contracts.md) và thông điệp hàng đợi theo bộ runId, jobId, attempt. started và heartbeat mô tả tiến độ. Kết quả chỉ chuyển trạng thái sau khi máy chủ chấp nhận đúng lần thử. Một [tín hiệu SSE](../ARCHITECTURE.md#cơ-chế-thực-thi-workflow) yêu cầu trình duyệt đọc lại trạng thái.

Worker video kiểm tra quyền tiếp tục trước khi gửi tác vụ và định kỳ trong khi chạy. [Quyết định](../../contracts/media-control-response.schema.json) gồm continue, cancel_sibling_failed, cancel_run, discard_stale. Phản hồi phải ứng với đúng lượt, job và lần thử của yêu cầu. Đối chiếu [MediaControlListener](../../backend/modules/media/src/main/java/com/flowcortex/media/infrastructure/MediaControlListener.java) khi kiểm tra phản hồi bất thường.

## Thanh toán

[PaymentJourneyEventParser](../../backend/modules/billing/src/main/java/com/flowcortex/billing/journey/PaymentJourneyEventParser.java) nhận tín hiệu từ trang thanh toán. Bằng chứng thanh toán đi qua xác minh riêng. [PaymentWebhookIngestTest](../../backend/modules/billing/src/test/java/com/flowcortex/billing/webhook/PaymentWebhookIngestTest.java#L107) kiểm tra từ chối xác minh sai với 401. Sau xác minh, hệ thống còn đối chiếu đơn, đối tác và số tiền.

Không dùng riêng mã 204 để ghi nhận thanh toán thành công. [Không có đơn](../../backend/modules/billing/src/test/java/com/flowcortex/billing/webhook/PaymentWebhookIngestTest.java#L164), [chấp nhận](../../backend/modules/billing/src/test/java/com/flowcortex/billing/webhook/PaymentWebhookIngestTest.java#L237) và [trùng requestId](../../backend/modules/billing/src/test/java/com/flowcortex/billing/webhook/PaymentWebhookIngestTest.java#L252) đều có thể trả 204. Kiểm tra kết luận đã lưu và [sổ credit](../features/credits/README.md) khi đối soát.
