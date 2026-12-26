# Kiểm thử gửi kết quả quy trình qua Telegram, email và Slack

Danh mục ca tiêu biểu cho [UC-WF-DEL-01](README.md#uc-wf-del-01--kết-nối-kênh-nhận-kết-quả), [UC-WF-DEL-02](README.md#uc-wf-del-02--gửi-kết-quả-quy-trình-cho-chính-mình) và [UC-WF-DEL-03](README.md#uc-wf-del-03--xác-nhận-gửi-lại-khi-chạy-lại-bước-đã-gửi). Không ca kiểm thử nào gửi tin thật ra dịch vụ ngoài. Ghi kết quả thực tế theo [hướng dẫn kiểm thử](../../TESTING.md).

## Unit test

### WF-DEL-UT-01

- **UC** — UC-WF-DEL-02
- **Mục tiêu** — Xác minh `DeliveryStepExecutor` vô hiệu hóa ký tự đánh dấu (`&`, `<`, `>`, HTML), đính kèm tệp gần nhất trên Telegram, rút gọn nội dung, xử lý kết quả không rõ, kiểm tra sổ gửi, không có ô người nhận, kiểm tra cờ và chặn trước khi chạy.
- **Điều kiện & Dữ liệu** — `DeliveryStepExecutorTest` với mock `TelegramConnector`, `SlackConnector`, `Mailer` và `DeliveryLedger`.
- **Bước** — Thực thi ba bước `telegram.deliver`, `email.deliver`, `slack.deliver` theo từng kịch bản.
- **Kết quả mong đợi** — Gửi đúng tới nơi nhận của chính người chạy, thoát ký tự chính xác và ghi sổ `SENT`/`FAILED`/`UNCLEAR`.
- **Bằng chứng** — [DeliveryStepExecutorTest](../../../backend/modules/workflow/src/test/java/com/flowcortex/workflow/application/DeliveryStepExecutorTest.java#L113)

### WF-DEL-UT-02

- **UC** — UC-WF-DEL-02
- **Mục tiêu** — Xác minh quy tắc chỉ chủ quy trình mới chạy/sửa được bước gửi, kể cả khi đi qua chuỗi `workflow.call` nhiều cấp.
- **Điều kiện & Dữ liệu** — `ConnectorStepOwnerGuardTest`, `WorkflowCallStepExecutorTest`, `WorkflowServiceImplTest`.
- **Bước** — Kiểm tra chạy trực tiếp, gọi quy trình con không thuộc chủ và quản trị viên sửa quy trình người khác.
- **Kết quả mong đợi** — Từ chối `422 CONNECTOR_STEP_NOT_OWNER`, `workflow_call_child_connector_not_owner` và `403` trước khi bước chạy hay tính phí.
- **Bằng chứng** — [ConnectorStepOwnerGuardTest](../../../backend/modules/workflow/src/test/java/com/flowcortex/workflow/application/ConnectorStepOwnerGuardTest.java) · [WorkflowCallStepExecutorTest](../../../backend/modules/workflow/src/test/java/com/flowcortex/workflow/application/WorkflowCallStepExecutorTest.java) · [WorkflowServiceImplTest](../../../backend/modules/workflow/src/test/java/com/flowcortex/workflow/application/WorkflowServiceImplTest.java)

### WF-DEL-UT-03

- **UC** — UC-WF-DEL-02
- **Mục tiêu** — Xác minh lịch tự tạm dừng (`deliveryNotReady`) và lô dừng/tạm dừng khi kênh gửi bị tắt hoặc chưa kết nối.
- **Điều kiện & Dữ liệu** — `ScheduleRefusalsTest` và `BatchRefusalsTest`.
- **Bước** — Mô phỏng từ chối từ kênh gửi trong ngữ cảnh lịch chạy và chạy hàng loạt.
- **Kết quả mong đợi** — Lịch chuyển tạm dừng với `deliveryNotReady`; lô bị hủy hoặc tạm dừng tương ứng.
- **Bằng chứng** — [ScheduleRefusalsTest](../../../backend/modules/workflow/src/test/java/com/flowcortex/workflow/application/ScheduleRefusalsTest.java) · [BatchRefusalsTest](../../../backend/modules/workflow/src/test/java/com/flowcortex/workflow/application/BatchRefusalsTest.java)

### WF-DEL-UT-04

- **UC** — UC-WF-DEL-02
- **Mục tiêu** — Xác minh cắt độ dài nội dung không làm vỡ ký tự surrogate hay chuỗi thoát HTML/đánh dấu.
- **Điều kiện & Dữ liệu** — `DeliveryTextTest` với văn bản vượt trần 4.096 / 1.024 / 4.000 / 20.000 ký tự chứa emoji và thực thể thoát.
- **Bước** — Chạy hàm cắt và thoát văn bản.
- **Kết quả mong đợi** — Cắt đúng ranh giới ký tự và đánh dấu đã rút gọn.
- **Bằng chứng** — [DeliveryTextTest](../../../backend/modules/workflow/src/test/java/com/flowcortex/workflow/application/DeliveryTextTest.java)

### WF-DEL-UT-05

- **UC** — UC-WF-DEL-01, UC-WF-DEL-02
- **Mục tiêu** — Xác minh `SlackConnectorService` từ chối webhook sai định dạng `https://hooks.slack.com/services/...` và phân loại đúng phản hồi Slack; `TelegramBotHttpApi` tải tệp lên bằng multipart.
- **Điều kiện & Dữ liệu** — `SlackConnectorServiceTest` và `TelegramBotHttpApiTest`.
- **Bước** — Lưu webhook hợp lệ/sai định dạng, gửi yêu cầu và kiểm tra multipart Telegram.
- **Kết quả mong đợi** — Chặn webhook sai, không theo redirect và gửi đúng định dạng multipart.
- **Bằng chứng** — [SlackConnectorServiceTest](../../../backend/modules/connector/src/test/java/com/flowcortex/connector/application/slack/SlackConnectorServiceTest.java) · [TelegramBotHttpApiTest](../../../backend/modules/connector/src/test/java/com/flowcortex/connector/infrastructure/telegram/TelegramBotHttpApiTest.java)

## Component test

### WF-DEL-CT-01

- **UC** — UC-WF-DEL-01
- **Mục tiêu** — Thẻ tích hợp Slack trên trang Tích hợp hiển thị, lưu và xóa webhook mà không lộ giá trị bí mật.
- **Điều kiện & Dữ liệu** — `IntegrationsPage.test.tsx`.
- **Bước** — Thao tác cấu hình thẻ Slack trên trang Tích hợp.
- **Kết quả mong đợi** — Gửi và cập nhật trạng thái tích hợp đúng quy định.
- **Bằng chứng** — [IntegrationsPage.test.tsx](../../../frontend/src/features/integrations/IntegrationsPage.test.tsx)

### WF-DEL-CT-02

- **UC** — UC-WF-DEL-02
- **Mục tiêu** — Trang lượt chạy hiển thị rõ kết quả bước gửi: tin đã tới kênh nào, có bị rút gọn không và có cờ `repeat`/`mayRepeat` hay không.
- **Điều kiện & Dữ liệu** — `StepOutcome.test.tsx`.
- **Bước** — Render đầu ra của các bước gửi ở các trạng thái khác nhau.
- **Kết quả mong đợi** — Hiển thị chính xác thông điệp kênh, rút gọn và cảnh báo lặp.
- **Bằng chứng** — [StepOutcome.test.tsx](../../../frontend/src/features/workflow/StepOutcome.test.tsx)

### WF-DEL-CT-03

- **UC** — UC-WF-DEL-03
- **Mục tiêu** — Giao diện chạy lại từ bước và chạy lại dòng lỗi của lô mở xác nhận gửi lại khi nhận `422 DELIVERY_REPEAT_UNCONFIRMED` rồi gửi lại với `acknowledgeRepeat: true`.
- **Điều kiện & Dữ liệu** — `RunRetry.test.tsx` và `BatchDetailPage.test.tsx`.
- **Bước** — Bấm chạy lại, nhận `422` và bấm xác nhận gửi lại.
- **Kết quả mong đợi** — Chỉ gửi yêu cầu có `acknowledgeRepeat: true` sau khi thành viên xác nhận.
- **Bằng chứng** — [RunRetry.test.tsx](../../../frontend/src/features/workflow/RunRetry.test.tsx) · [BatchDetailPage.test.tsx](../../../frontend/src/features/batches/BatchDetailPage.test.tsx)

## Integration test

### WF-DEL-IT-01

- **UC** — UC-WF-DEL-03
- **Mục tiêu** — Xác minh `DeliveryRepeatIT` yêu cầu xác nhận trước khi gửi lại trên lượt chạy khác, chạy lại lô và quy trình được gọi qua `origin_step_id`.
- **Điều kiện & Dữ liệu** — `DeliveryRepeatIT`.
- **Bước** — Chạy lần đầu gửi thành công/không rõ, sau đó chạy lại có và không có `acknowledgeRepeat`.
- **Kết quả mong đợi** — Không có xác nhận trả `422 DELIVERY_REPEAT_UNCONFIRMED`; có xác nhận mới gửi và gắn `repeat`/`mayRepeat`.
- **Bằng chứng** — [DeliveryRepeatIT](../../../backend/modules/workflow/src/test/java/com/flowcortex/workflow/application/DeliveryRepeatIT.java)

### WF-DEL-IT-02

- **UC** — UC-WF-DEL-01, UC-WF-DEL-02, UC-WF-DEL-03
- **Mục tiêu** — Chạy thật qua HTTP trên Spring Boot + PostgreSQL: mã hóa webhook Slack, quy tắc chỉ chủ quy trình, hỏi xác nhận khi chạy lại/chạy lại lô, lịch tạm dừng khi kênh chưa sẵn sàng, chưa cấu hình bộ gửi thư và hạn mức 20 email / 24 giờ.
- **Điều kiện & Dữ liệu** — `DeliveryStepsIT`.
- **Bước** — Thực hiện đầy đủ các luồng HTTP của ba kênh gửi.
- **Kết quả mong đợi** — Đúng mã trạng thái `200`/`422`/`503`, bảo vệ hạn mức 24 giờ và không lưu nội dung tin hay người nhận trong sổ gửi.
- **Bằng chứng** — [DeliveryStepsIT](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/DeliveryStepsIT.java)
