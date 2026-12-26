# Gửi kết quả quy trình qua Telegram, email và Slack

Ba loại bước gửi kết quả cho **chính người chạy quy trình**. Không bước nào có ô người nhận: Telegram gửi tới cuộc trò chuyện mặc định của bot người đó đã kết nối, email gửi tới địa chỉ đã xác nhận của tài khoản, Slack gửi tới webhook người đó đã lưu. Cả ba miễn phí (`V2026.12.23.110`).

| Loại bước | Cấu hình (lược đồ đóng) | Cờ, mặc định **tắt** |
|---|---|---|
| `telegram.deliver` | `message`, `attachFile` | `FLOWCORTEX_WORKFLOW_DELIVERY_TELEGRAM_ENABLED` và `FLOWCORTEX_CONNECTORS_TELEGRAM_ENABLED` |
| `email.deliver` | `subject`, `message` | `FLOWCORTEX_WORKFLOW_DELIVERY_EMAIL_ENABLED`; hạn mức `FLOWCORTEX_WORKFLOW_DELIVERY_EMAIL_DAILY_LIMIT` (20) |
| `slack.deliver` | `message` | `FLOWCORTEX_WORKFLOW_DELIVERY_SLACK_ENABLED` và `FLOWCORTEX_CONNECTORS_SLACK_ENABLED` |

Cờ tắt, hoặc bước email mà máy chủ chưa cấu hình bộ gửi thư, thì chạy quy trình có bước đó nhận `503`; lượt đang chạy mà kênh bị tắt thì bước lỗi `connector_turned_off`, không ghi sổ và không tính vào hạn mức. `api.telegram.org` và `hooks.slack.com` phải có trong `infra/egress-proxy/acl.yaml`.

## UC-WF-DEL-01 — Kết nối kênh nhận kết quả

- **Tác nhân** — Thành viên (chủ sở hữu quy trình).
- **Điều kiện trước** — Thành viên đã đăng nhập; cờ của kênh tương ứng đang bật.
- **Luồng chính** — Thành viên mở trang **Tích hợp**, kết nối bot Telegram và chọn cuộc trò chuyện mặc định, hoặc dán webhook Slack đúng dạng `https://hooks.slack.com/services/…/…/…`. Với email, chỉ cần tài khoản đã có địa chỉ email xác nhận.
- **Luồng thay thế** — Webhook Slack được lưu mã hóa như token bot mà không đăng tin thử khi lưu; sau khi giải mã để gửi, địa chỉ được kiểm tra lại và không đi theo chuyển hướng.
- **Ngoại lệ** — Webhook sai định dạng bị từ chối khi lưu; webhook không bao giờ xuất hiện trong phản hồi hay nhật ký.
- **Kết quả** — Kênh nhận sẵn sàng để các bước gửi thuộc quy trình của chính thành viên sử dụng.
- **Kiểm thử** — [WF-DEL-UT-05](testing.md#wf-del-ut-05) · [WF-DEL-CT-01](testing.md#wf-del-ct-01) · [WF-DEL-IT-02](testing.md#wf-del-it-02)

## UC-WF-DEL-02 — Gửi kết quả quy trình cho chính mình

- **Tác nhân** — Chủ sở hữu quy trình (người chạy).
- **Điều kiện trước** — Người chạy là chủ mọi quy trình trong chuỗi gọi, cờ kênh bật và đã kết nối nơi nhận riêng.
- **Luồng chính** — Trước khi tạo lượt chạy, `ConnectorStepOwnerGuard` kiểm tra quyền sở hữu và `DeliveryReadinessGuard` kiểm tra nơi nhận. Khi tới bước gửi, `DeliveryLedger` ghi dòng `sending` dưới khóa theo thành viên rồi gửi đúng một lần nội dung `message` (hoặc đầu vào văn bản / các hàng của bảng nếu không đặt `message`), đã thoát ký tự đánh dấu và rút gọn nếu vượt giới hạn; với `telegram.deliver` có `attachFile`, đính kèm tệp đầu tiên (≤ 20 MB) của bước gần nhất phía trước có tệp. Trang lượt chạy hiển thị kênh đã nhận, trạng thái rút gọn và cảnh báo lặp nếu có.
- **Luồng thay thế** — Lần thử sau trên cùng bước thấy `sent` thì hoàn tất mà không gửi lại; thấy `unclear` thì gửi lại kèm cờ `mayRepeat`.
- **Ngoại lệ** — Không phải chủ quy trình trả `422 CONNECTOR_STEP_NOT_OWNER` (hoặc `workflow_call_child_connector_not_owner` trong `workflow.call`); chưa kết nối nơi nhận trả `422 DELIVERY_NOT_READY`; cờ tắt/chưa có bộ gửi thư trả `503` (hoặc `connector_turned_off` nếu tắt giữa chừng); email vượt hạn mức 24 giờ trả `delivery_daily_limit`; yêu cầu mất kết nối/5xx/lỗi bộ gửi thư ghi `unclear` và báo `delivery_unclear`.
- **Kết quả** — Tin nhắn/email được giao tối đa một lần mỗi lần thử cho chính người chạy, có sổ gửi kiểm chứng.
- **Kiểm thử** — [WF-DEL-UT-01](testing.md#wf-del-ut-01) đến [WF-DEL-UT-04](testing.md#wf-del-ut-04) · [WF-DEL-CT-02](testing.md#wf-del-ct-02) · [WF-DEL-IT-02](testing.md#wf-del-it-02)

## UC-WF-DEL-03 — Xác nhận gửi lại khi chạy lại bước đã gửi

- **Tác nhân** — Chủ sở hữu quy trình.
- **Điều kiện trước** — Thành viên thực hiện "Chạy lại từ bước" hoặc "Chạy lại dòng thất bại" của lô có bước gửi gốc (`origin_step_id`) đã gửi hoặc có thể đã gửi (kể cả trong quy trình được gọi).
- **Luồng chính** — Yêu cầu đầu tiên bị trả `422 DELIVERY_REPEAT_UNCONFIRMED`. Giao diện hỏi xác nhận thành viên; khi xác nhận, gửi lại với `acknowledgeRepeat: true`. Hệ thống cho phép chạy và đánh dấu đầu ra `repeat` (chắc chắn đã gửi trước đó) hoặc `mayRepeat` (không rõ).
- **Luồng thay thế** — Nếu một lượt chạy khác gửi thêm tin sau mốc thời điểm xác nhận, bước không gửi lại nữa.
- **Ngoại lệ** — Giới hạn ghép bước: lượt chạy lại của lô và lượt con lấy bước theo định nghĩa hiện tại (ghép bước thứ n cùng loại), nên đổi chỗ hai bước gửi cùng loại giữa hai lượt có thể ghép nhầm.
- **Kết quả** — Ngăn chặn gửi trùng tin ngoài ý muốn khi chạy lại.
- **Kiểm thử** — [WF-DEL-CT-03](testing.md#wf-del-ct-03) · [WF-DEL-IT-01](testing.md#wf-del-it-01) · [WF-DEL-IT-02](testing.md#wf-del-it-02)

## Quy tắc nghiệp vụ và giới hạn

- **Chỉ chủ quy trình chạy được** — Áp dụng cho chạy trực tiếp, được chia sẻ, công khai, hàng loạt, theo lịch và từ trò chuyện; quản trị viên không thêm hay sửa được bước này trong quy trình của người khác (`403`), và không ai nhân bản được quy trình có bước này. Với `workflow.call`, mọi quy trình trong chuỗi gọi phải thuộc người chạy (quy tắc chuỗi gọi này áp dụng cả cho `connector.call` và `drive.read`).
- **Mỗi lần thử gửi nhiều nhất một lần** — Bảng `workflow_delivery` ghi dòng `sending` trước khi tin rời đi. Lần thử sau thấy `sent` thì không gửi; thấy `sending` (tiến trình chết giữa chừng) thì báo `delivery_unclear`; thấy `unclear` thì gửi và đầu ra có `mayRepeat`.
- **Lô và lịch** — Bước gửi bị tắt hoặc chưa kết nối làm lệnh tạo lô bị từ chối; giữa chừng thì lô bị hủy (chưa kết nối) hoặc tạm dừng (bị tắt). Lịch bị tạm dừng với lý do `deliveryNotReady`, và lưu hay tiếp tục lịch cũng bị từ chối.
- **Không rõ kết quả** — Là khi yêu cầu đã rời đi mà không có trả lời, hoặc dịch vụ trả 5xx; email mà bộ gửi thư báo hỏng cũng tính là không rõ.
- **Hạn mức email** — Đếm mọi lần thử có thể đã đi trong 24 giờ gần nhất của thành viên, dưới khóa theo thành viên (mặc định 20). Xóa lượt chạy không trả lại lượt gửi. Bảng không giữ nội dung hay người nhận.
- **Độ dài và tệp** — Telegram 4.096 ký tự (1.024 khi kèm tệp), Slack 4.000, email 20.000; dài hơn thì cắt giữa hai ký tự và báo đã rút gọn. Tệp Telegram tối đa 20 MB; Slack và email không mang tệp.
- **Ký tự đánh dấu** — Vô hiệu hóa `&`, `<`, `>` với Telegram và Slack (nên `<!channel>` không gọi ai), thoát HTML với email; xuống dòng trong tiêu đề thư thành dấu cách.
- **Zalo** — Vẫn là "Sắp ra mắt" (chưa triển khai vì gói giá và hạn mức tin của Zalo Bot Platform chưa được kiểm chứng).

## Sơ đồ use case

![Use case gửi kết quả quy trình](diagrams/images/use-case.svg)

[Nguồn PlantUML](diagrams/source/use-case.puml)

## Sơ đồ hoạt động

![Activity gửi kết quả quy trình và kiểm soát sổ gửi](diagrams/images/activity.svg)

[Nguồn PlantUML](diagrams/source/activity.puml)

## Sơ đồ tuần tự

![Sequence kiểm tra trước khi chạy và thực thi bước gửi qua DeliveryLedger](diagrams/images/sequence.svg)

[Nguồn PlantUML](diagrams/source/sequence.puml)

## Sơ đồ lớp miền

![Các lớp thực thi kênh gửi và sổ gửi DeliveryLedger](diagrams/images/domain-class.svg)

Sơ đồ mô tả cấu trúc đăng ký ba kênh (`TelegramDeliveryChannel`, `EmailDeliveryChannel`, `SlackDeliveryChannel`) dưới `DeliveryChannel`, bộ thực thi `DeliveryStepExecutor` và sổ gửi `DeliveryLedger` (`Permit`, `Outcome`). [Nguồn PlantUML](diagrams/source/domain-class.puml)

## Kiểm thử

Danh mục chi tiết các ca kiểm thử nằm tại [testing.md](testing.md).

**Ca tự động tiêu biểu** — [Gửi văn bản tới cuộc trò chuyện Telegram mặc định của người chạy](../../../backend/modules/workflow/src/test/java/com/flowcortex/workflow/application/DeliveryStepExecutorTest.java#L113).
