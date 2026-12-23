# Gửi kết quả quy trình qua Telegram, email và Slack

Ba loại bước gửi kết quả cho **chính người chạy quy trình**. Không bước nào có ô người nhận: Telegram gửi tới cuộc trò chuyện mặc định của bot người đó đã kết nối, email gửi tới địa chỉ đã xác nhận của tài khoản, Slack gửi tới webhook người đó đã lưu. Cả ba miễn phí (`V2026.12.23.110`).

| Loại bước | Cấu hình (lược đồ đóng) | Cờ, mặc định **tắt** |
|---|---|---|
| `telegram.deliver` | `message`, `attachFile` | `FLOWCORTEX_WORKFLOW_DELIVERY_TELEGRAM_ENABLED` và `FLOWCORTEX_CONNECTORS_TELEGRAM_ENABLED` |
| `email.deliver` | `subject`, `message` | `FLOWCORTEX_WORKFLOW_DELIVERY_EMAIL_ENABLED`; hạn mức `FLOWCORTEX_WORKFLOW_DELIVERY_EMAIL_DAILY_LIMIT` (20) |
| `slack.deliver` | `message` | `FLOWCORTEX_WORKFLOW_DELIVERY_SLACK_ENABLED` và `FLOWCORTEX_CONNECTORS_SLACK_ENABLED` |

Cờ tắt, hoặc bước email mà máy chủ chưa cấu hình bộ gửi thư, thì chạy quy trình có bước đó nhận 503; lượt đang chạy mà kênh bị tắt thì bước lỗi `connector_turned_off`, không ghi sổ và không tính vào hạn mức. `api.telegram.org` và `hooks.slack.com` phải có trong `infra/egress-proxy/acl.yaml`.

## UC — Nhận kết quả sau khi chạy

1. Thành viên mở **Tích hợp**, kết nối bot Telegram và chọn cuộc trò chuyện mặc định, hoặc dán webhook Slack. Email chỉ cần địa chỉ đã xác nhận.
2. Khi bấm chạy, `ConnectorStepOwnerGuard` từ chối (422 `CONNECTOR_STEP_NOT_OWNER`) nếu người chạy không phải chủ quy trình, rồi `DeliveryReadinessGuard` từ chối (422 `DELIVERY_NOT_READY`) nếu chưa có nơi nhận; chưa bước nào chạy hay tính phí. Bảng cài đặt của bước trong trình dựng ghi rõ điều này.
3. Bước gửi `message` nếu có, không thì gửi đầu vào của bước: văn bản, hoặc các hàng của bảng. `attachFile` đính kèm tệp đầu tiên của bước gần nhất phía trước có tệp.
4. Trang lượt chạy ghi tin đã tới đâu, có bị rút gọn không và có thể bị lặp không.

```mermaid
flowchart TD
    A[Bấm chạy] --> O{Người chạy là chủ quy trình?}
    O -- Không --> R
    O -- Có --> P{Chạy lại một bước đã gửi hoặc có thể đã gửi?}
    P -- Chưa xác nhận --> Q[422, hỏi xác nhận gửi lại]
    P -- Không, hoặc đã xác nhận --> B{Có nơi nhận riêng?}
    B -- Không --> R[422, chưa bước nào chạy]
    B -- Có --> C[Tới bước gửi]
    C --> D{Sổ gửi của bước này}
    D -- Đã gửi --> S[Hoàn tất, không gửi lại]
    D -- Lần trước đứt giữa chừng --> U[Lỗi delivery_unclear, không gửi]
    D -- Email hết hạn mức 24 giờ --> L[Lỗi delivery_daily_limit]
    D -- Được gửi --> E[Ghi sổ rồi gửi đúng một lần]
    E -- Dịch vụ nhận --> S2[Hoàn tất]
    E -- Dịch vụ từ chối --> F[Lỗi, chắc chắn chưa gửi]
    E -- Không có câu trả lời rõ --> U
    U -- Thành viên chạy lại --> G[Gửi lại, kết quả ghi có thể bị lặp]
```

## Quy tắc

- **Chỉ chủ quy trình chạy được.** Tác giả chọn nội dung, tài khoản của người chạy gửi nó đi, nên hai người phải là một. Quy tắc áp dụng cho chạy trực tiếp, được chia sẻ, công khai, hàng loạt, theo lịch và từ trò chuyện; quản trị viên không thêm hay sửa được bước này trong quy trình của người khác (403), và không ai nhân bản được quy trình có bước này. Với `workflow.call`, mọi quy trình trong chuỗi gọi phải là của người chạy; nếu không, bước gọi lỗi `workflow_call_child_connector_not_owner` trước khi quy trình con chạy hay tính phí (các bước đứng trước bước gọi thì đã chạy). Quy tắc chuỗi gọi này áp dụng cả cho `connector.call` và `drive.read`.
- **Mỗi lần thử gửi nhiều nhất một lần.** Bảng `workflow_delivery` ghi dòng `sending` trước khi tin rời đi. Lần thử sau thấy `sent` thì không gửi; thấy `sending` (tiến trình chết giữa chừng) thì báo `delivery_unclear`; thấy `unclear` thì gửi và đầu ra có `mayRepeat`.
- **Gửi lại ở lượt chạy khác phải được xác nhận.** "Chạy lại từ bước" và "Chạy lại dòng thất bại" tạo bước mới, mang theo `origin_step_id` là bước gốc. Nếu bước gốc hay bản sao nào của nó, kể cả trong quy trình được gọi, đã gửi hoặc có thể đã gửi, yêu cầu nhận 422 `DELIVERY_REPEAT_UNCONFIRMED`; gửi lại với `acknowledgeRepeat: true` thì chạy. Lúc đó đầu ra có `repeat` (chắc chắn đã gửi) hoặc `mayRepeat` (không rõ). Xác nhận chỉ tính cho tin gửi trước lúc xác nhận: tin một lượt khác gửi sau đó làm bước không gửi nữa.
- **Giới hạn khi ghép bước.** Lượt chạy lại của lô và lượt con được gọi lấy bước theo định nghĩa hiện tại, nên bước thứ n của một loại được ghép với bước thứ n cùng loại của lượt trước. Đổi chỗ hai bước gửi cùng loại giữa hai lượt làm ghép nhầm.
- **Lô và lịch.** Bước gửi bị tắt hoặc chưa kết nối làm lệnh tạo lô bị từ chối; giữa chừng thì lô bị hủy (chưa kết nối) hoặc tạm dừng (bị tắt). Lịch bị tạm dừng với lý do `deliveryNotReady`, và lưu hay tiếp tục lịch cũng bị từ chối.
- **Không rõ kết quả** là khi yêu cầu đã rời đi mà không có trả lời, hoặc dịch vụ trả 5xx. Email mà bộ gửi thư báo hỏng cũng tính là không rõ.
- **Hạn mức email** đếm mọi lần thử có thể đã đi trong 24 giờ gần nhất của thành viên, dưới khóa theo thành viên. Xóa lượt chạy không trả lại lượt gửi. Bảng không giữ nội dung hay người nhận.
- **Độ dài**: Telegram 4.096 ký tự (1.024 khi kèm tệp), Slack 4.000, email 20.000; dài hơn thì cắt giữa hai ký tự và báo đã rút gọn. Tệp tối đa 20 MB. Slack và email không mang tệp.
- **Ký tự đánh dấu** trong nội dung được vô hiệu hóa theo kênh: `&`, `<`, `>` với Telegram và Slack (nên `<!channel>` không gọi ai), HTML với email; xuống dòng trong tiêu đề thư thành dấu cách.
- **Webhook Slack** phải đúng dạng `https://hooks.slack.com/services/…/…/…`, được mã hóa như token của bot, kiểm tra lại sau khi giải mã, không đi theo chuyển hướng và không xuất hiện trong phản hồi hay nhật ký. Slack không có cách thử webhook mà không đăng tin, nên lúc lưu không thử.
- **Zalo** vẫn là "Sắp ra mắt". Zalo có Bot Platform chính thức dùng token giống Telegram; phần này chưa làm vì gói giá và hạn mức tin chưa được kiểm chứng.

## Bảng ca kiểm thử

| Ca | Phương thức kiểm thử |
|---|---|
| Vô hiệu hóa ký tự, kèm tệp, cắt nội dung, kết quả không rõ, sổ gửi, không có ô người nhận, cờ, chặn trước khi chạy | [DeliveryStepExecutorTest](../../../backend/modules/workflow/src/test/java/com/flowcortex/workflow/application/DeliveryStepExecutorTest.java) |
| Chỉ chủ quy trình, kể cả qua quy trình được gọi | [ConnectorStepOwnerGuardTest](../../../backend/modules/workflow/src/test/java/com/flowcortex/workflow/application/ConnectorStepOwnerGuardTest.java), [WorkflowCallStepExecutorTest](../../../backend/modules/workflow/src/test/java/com/flowcortex/workflow/application/WorkflowCallStepExecutorTest.java), [WorkflowServiceImplTest](../../../backend/modules/workflow/src/test/java/com/flowcortex/workflow/application/WorkflowServiceImplTest.java) |
| Hỏi xác nhận trước khi gửi lại ở lượt khác, chạy lại lô, quy trình được gọi | [DeliveryRepeatIT](../../../backend/modules/workflow/src/test/java/com/flowcortex/workflow/application/DeliveryRepeatIT.java), [RunRetry.test.tsx](../../../frontend/src/features/workflow/RunRetry.test.tsx), [BatchDetailPage.test.tsx](../../../frontend/src/features/batches/BatchDetailPage.test.tsx) |
| Lịch tạm dừng, lô dừng khi kênh tắt hoặc chưa kết nối | [ScheduleRefusalsTest](../../../backend/modules/workflow/src/test/java/com/flowcortex/workflow/application/ScheduleRefusalsTest.java), [BatchRefusalsTest](../../../backend/modules/workflow/src/test/java/com/flowcortex/workflow/application/BatchRefusalsTest.java) |
| Cắt không vỡ ký tự hay chuỗi thoát | [DeliveryTextTest](../../../backend/modules/workflow/src/test/java/com/flowcortex/workflow/application/DeliveryTextTest.java) |
| Webhook sai địa chỉ, phân loại phản hồi của Slack | [SlackConnectorServiceTest](../../../backend/modules/connector/src/test/java/com/flowcortex/connector/application/slack/SlackConnectorServiceTest.java) |
| Tải tệp lên Telegram bằng multipart | [TelegramBotHttpApiTest](../../../backend/modules/connector/src/test/java/com/flowcortex/connector/infrastructure/telegram/TelegramBotHttpApiTest.java) |
| Chạy thật qua HTTP: webhook mã hóa, chỉ chủ quy trình, chạy lại và lô hỏi xác nhận, lịch tạm dừng, chưa có bộ gửi thư, hạn mức email | [DeliveryStepsIT](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/DeliveryStepsIT.java) |
| Thẻ Slack ở trang Tích hợp | [IntegrationsPage.test.tsx](../../../frontend/src/features/integrations/IntegrationsPage.test.tsx) |
| Kết quả ở trang lượt chạy | [StepOutcome.test.tsx](../../../frontend/src/features/workflow/StepOutcome.test.tsx) |

Không ca nào gửi tin thật.
