# Lịch chạy workflow

Thành viên đặt một workflow dạng văn bản chạy hằng ngày, hằng tuần hoặc hằng tháng, tạm dừng và tiếp tục, chạy ngay một lần, xóa lịch và xem lịch sử các lần chạy theo lịch. Trang `/runs/schedules` liệt kê mọi lịch của thành viên. Toàn bộ giao diện chỉ hiện khi `/api/v1/features` trả `schedules: true`.

Slice này bổ sung ở backend cờ `schedules` (cuối thân `FeaturesResponse`) và `GET /api/v1/schedules`; các tuyến `/api/v1/workflows/{id}/schedule` đã có từ trước. Bảng điều khiển là thành phần `SchedulePanel` trong `frontend/src/features/schedules/`. Vị trí gắn vào trang workflow (`ScheduleSlot` sau biểu mẫu bắt đầu) đã được gắn bằng thành phần `WorkflowAfterStart`.

## Cờ `schedules`

- Biến môi trường `FLOWCORTEX_WORKFLOW_SCHEDULES_ENABLED` (thuộc tính `flowcortex.workflow.schedules.enabled`) đọc lúc khởi động: mặc định `false` ở môi trường cục bộ (`.env.example`, `docker-compose.yml`, `application.yml`) và mặc định `true` trong cấu hình triển khai `compose.aws.yaml` (có thể tắt nhanh bằng `FLOWCORTEX_WORKFLOW_SCHEDULES_ENABLED=false` như kill-switch). Đổi giá trị cần khởi động lại máy chủ; thành viên có thể thấy giá trị cũ tối đa 30 giây vì `useFeatures` giữ kết quả 30 giây.
- Cờ tắt thì mọi tuyến lịch trả `503` `feature.turnedOff`, kể cả `GET /api/v1/schedules` của người chưa có lịch, nên câu trả lời không tiết lộ lịch có tồn tại hay không.
- Cờ chưa đọc xong hoặc đọc lỗi thì giao diện không hiện gì và không gửi yêu cầu lịch nào. Trang admin Feature Switches hiện hàng `schedules` chỉ đọc, nhãn "Schedules" và "Lịch chạy".

## UC-WF-SCH-01 — Đặt lịch cho workflow

- **Tác nhân** — Thành viên xem được workflow có `startInput` là `text`, trừ Ad Video.
- **Luồng chính** — Bảng "Run on a schedule" gửi `GET /schedule`. Khi chưa có lịch (`404`) bảng hiện biểu mẫu trống, không báo lỗi. Biểu mẫu có tần suất `daily`, `weekly`, `monthly`; thứ trong tuần chỉ với `weekly`; ngày trong tháng 1 đến 28 chỉ với `monthly`; giờ theo lưới 15 phút; múi giờ mặc định `Asia/Ho_Chi_Minh`; ô nội dung tối đa 10000 ký tự; ô xác nhận chi phí; công tắc `active`. "Save schedule" gửi `PUT /schedule`, thân bỏ `dayOfWeek` nếu không phải `weekly` và bỏ `dayOfMonth` nếu không phải `monthly`.
- **Luồng thay thế** — Nội dung dài 10001 ký tự: bộ đếm báo lỗi và không gửi yêu cầu. Workflow có `startInput` là `link`, `image`, `upload` hoặc là Ad Video không hiện bảng.

## UC-WF-SCH-02 — Tạm dừng, tiếp tục, chạy ngay, xóa

- **Tác nhân** — Thành viên có lịch.
- **Luồng chính** — Bản tóm tắt hiện trạng thái, lần chạy tới theo múi giờ của lịch (đọc từ `nextRunLocal`, không đổi sang múi giờ trình duyệt) và các nút. "Pause" gửi `POST /schedule/pause`, sau đó hiện "Paused", không có lần chạy tới và nút "Resume". "Run now" gửi `POST /schedule/run-now` và khi nhận `201` mở `/workflows/{workflowId}/runs/{runId}`. "Delete" mở hộp thoại xác nhận, trả tiêu điểm về nút "Delete" khi đóng, rồi gửi `DELETE /schedule` (`204`): biểu mẫu trống lại, lịch sử vẫn còn.
- **Từ chối** — Bảng ánh xạ S3-1 đến S3-13 nằm trong [errorMap.ts](../../../frontend/src/features/schedules/errorMap.ts). Điểm đáng chú ý: lỗi trường (`400`) hiện ngay dưới trường; `422` `workflow.schedule.textInputOnly` ẩn biểu mẫu; `422` `WORKFLOW_INCOMPLETE` hiện chi tiết từ máy chủ và bước lỗi đầu tiên; `402` `INSUFFICIENT_CREDITS` khi chạy ngay hiện nút "Turn on cost acknowledgement" (lưu lịch với `acknowledgeCost: true`) khi số dư dương, còn số dư 0 hiện liên kết nạp credit và không có "Run anyway" vì run-now không nhận thân yêu cầu; `503` làm bảng biến mất và đọc lại cờ.
- **Lưu ý ánh xạ** — Các `404` và `503` của backend không có `code`, nên giao diện phân biệt theo tuyến: `GET /schedule` trả `404` nghĩa là chưa có lịch; `PUT` trả `404` nghĩa là workflow không còn; `pause`, `resume`, `run-now`, `DELETE` trả `404` nghĩa là lịch không còn (tải lại lịch). Một `503` trên `PUT`, `resume` hoặc `run-now` có thể là cờ tắt hoặc chạy bị vô hiệu, nên giao diện đọc lại cờ và hiện thông báo kèm "Retry"; cờ đã tắt thì bảng biến mất.

## UC-WF-SCH-03 — Xem lịch sử các lần chạy

- **Tác nhân** — Thành viên có (hoặc từng có) lịch của workflow.
- **Luồng chính** — Danh sách `GET /schedule/runs?page=&size=20`, mới nhất trước, mỗi dòng có cách kích hoạt (`manual` hoặc `scheduled`), thời điểm, trạng thái (`starting`, `started`, `failed`), thông báo lỗi khi thất bại và liên kết tới lần chạy khi có `runId`. Trang đầu được đọc lại mỗi 15 giây khi bảng còn mở, trong vùng `aria-live="polite"`; rời trang thì dừng.
- **Luồng thay thế** — Có khung chờ riêng, khối lỗi có "Retry" chỉ gửi lại yêu cầu lịch sử (bản tóm tắt vẫn hiện) và khối rỗng "No fires yet.".

## UC-WF-SCH-04 — Xem mọi lịch của mình

- **Tác nhân** — Thành viên.
- **Luồng chính** — Chọn tab **Lịch chạy** trong thanh điều hướng **Lượt chạy & Vận hành** để mở `/runs/schedules`. Tab chỉ hiện khi cờ `schedules` bật. `SchedulesFeatureGate` chuyển về `/runs` nếu truy cập trực tiếp khi cờ tắt. Trang gửi `GET /api/v1/schedules?status=&page=&size=20`. Bộ lọc trạng thái gồm tất cả, `active`, `paused`. Mỗi thẻ có tên và liên kết tới workflow, giờ và tần suất chạy, lần chạy tới, trạng thái, lý do tạm dừng nếu có và nút **Tạm dừng** hoặc **Tiếp tục**.
- **Quy tắc backend** — Chỉ trả lịch của người gọi mà workflow vẫn hiện với họ: workflow đã xóa hoặc không còn thấy bị ẩn khỏi danh sách và tổng, lịch vẫn được giữ và xuất hiện lại khi workflow hiện lại. Thứ tự: `active` theo lần chạy tới sớm nhất trước, rồi `paused`. `status` sai trả `400` với `errors.status`. Không có token trả `401`.

## Máy chủ chạy lịch

Công việc cụm `workflow.schedule-tick` (`ScheduleTickJob`) chạy khi cờ `schedules` bật; cờ tắt thì mỗi lượt chạy không đọc và không ghi gì, chỉ đếm `workflow.schedule.tick.passes{result=disabled}`. Chu kỳ `flowcortex.workflow.schedules.tick-interval` (mặc định `PT1M`, tính từ lúc một lượt kết thúc), thuê (lease) 5 phút; tại mọi thời điểm chỉ một instance giữ công việc.

### UC-WF-SCH-05 — Tick chạy lịch đến hạn

- **Tác nhân** — Máy chủ (công việc cụm), thay mặt chủ lịch.
- **Luồng chính** — Mỗi lượt đọc lịch `active` có `next_run_at` đã qua, cũ nhất trước, theo lô 200; dừng sau 1 000 lịch hoặc 4 phút. Mỗi lịch được nhận bằng một lệnh cập nhật có điều kiện trên `next_run_at` (cùng giao dịch với dòng kích hoạt `scheduled`), rồi chạy qua đường bắt đầu chạy với chủ lịch là người gọi, đầu vào và `acknowledgeCost` của lịch, khóa yêu cầu `scheduled:<scheduleId>:<mili-giây của khung giờ>`. Mỗi khung giờ chỉ một lượt chạy, kể cả khi hai instance cùng quét: chỉ lệnh nhận thắng, và chỉ mục duy nhất `(schedule_id, scheduled_at)` chặn dòng kích hoạt thứ hai.
- **Lịch trễ** — Lịch trễ (máy chủ tắt, cờ tắt rồi bật) chỉ chạy một lần rồi chuyển sang khung giờ đầu tiên sau hiện tại; các khung đã lỡ không chạy bù và không có ngưỡng trễ (như Xood).
- **Chủ lịch không được chạy nền** — Chủ lịch bị tạm khóa hoặc đang có yêu cầu xóa tài khoản (chờ, hết hạn hoặc đang hoàn tất) thì không chạy, không ghi dòng kích hoạt, không rung chuông; con trỏ chuyển sang khung kế tiếp và lịch vẫn `active` (cổng `BackgroundWorkGate` của module `user`). Cổng lỗi thì lô đó giữ nguyên và lượt kết thúc `error`.
- **Dòng kích hoạt kẹt** — Dòng `scheduled` ở `starting` quá 10 phút mà không có lượt chạy thì thành `failed` với `startInterrupted` và một chuông; nếu đã có lượt chạy thì chuyển `started`.

### UC-WF-SCH-06 — Lịch bị hệ thống tạm dừng

- **Tác nhân** — Máy chủ; thành viên thấy kết quả.
- **Luồng chính** — Khi đường bắt đầu chạy từ chối một lượt chạy theo lịch, bảng sau quyết định (thứ tự từ trên xuống, dòng đầu khớp thắng):

| Từ chối | Kết quả | Chuông |
|---|---|---|
| Bước gửi kết quả qua kênh đang tắt hoặc chưa kết nối | Tạm dừng `deliveryNotReady` | Có |
| 503 khác (công tắc tắt) | Giữ lịch | Không |
| Không đủ credit | Giữ lịch | Có |
| Workflow không còn thấy được | Tạm dừng `workflowUnavailable` | Có, không nêu tên workflow |
| Workflow chưa hoàn chỉnh | Tạm dừng `workflowIncomplete` | Có |
| Giờ bắt đầu từ tệp tải lên | Tạm dừng `textInputOnly` | Có |
| Connector của thành viên khác | Tạm dừng `connectorNotOwned` | Có |
| Quy tắc thời gian không tính được | Tạm dừng `ruleInvalid` | Có |
| Lỗi 4xx khác | Giữ lịch | Có |
| Lỗi bất ngờ | Giữ lịch | Không (ghi log ERROR) |

  Dòng kích hoạt luôn `failed` với mã và khóa thông báo của lỗi. Tạm dừng chỉ ghi khi con trỏ vẫn là giá trị lệnh nhận đã ghi, nên chỉnh sửa đồng thời của thành viên luôn thắng. Cột `pause_reason` hiện ra `pauseReason` trên `GET /schedule` và danh sách; bảng điều khiển và dòng ở "Your schedules" hiện một câu lý do (`schedules.pauseReason.*`). Tạm dừng, đặt lại và tiếp tục bởi thành viên xóa lý do; tiếp tục vẫn bị chặn bởi các kiểm tra thông thường khi workflow chưa chạy được.
- **Chỉ số** — `workflow.schedule.fire{outcome,reason}`, `workflow.schedule.tick.duration`, `workflow.schedule.tick.passes{result}`, `workflow.schedule.fire.lag.seconds` (phân vị 0,5, 0,95, 0,99), `workflow.schedule.overdue` (lịch trễ hơn 5 phút); mỗi lượt ghi một dòng log `schedule.tick due=… started=… refused=… paused=… skipped=… lost=… error=… overdue=… ms=…`.

## Sơ đồ use case

![Use case lịch chạy workflow](diagrams/images/use-case.svg)

[Nguồn PlantUML](diagrams/source/use-case.puml)

## Sơ đồ hoạt động

![Activity lịch chạy workflow](diagrams/images/activity.svg)

[Nguồn PlantUML](diagrams/source/activity.puml) · [Kiểm thử](testing.md)
