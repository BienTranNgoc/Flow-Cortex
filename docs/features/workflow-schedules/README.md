# Lịch chạy workflow

Thành viên đặt một workflow dạng văn bản (hoặc biểu mẫu không có tệp) chạy hằng ngày, hằng tuần hoặc hằng tháng, tạm dừng và tiếp tục, chạy ngay một lần, xóa lịch và xem lịch sử các lần chạy theo lịch. Trang `/runs/schedules` liệt kê mọi lịch của thành viên. Toàn bộ giao diện chỉ hiện khi `/api/v1/features` trả `schedules: true`.

Bảng điều khiển là thành phần `SchedulePanel` trong `frontend/src/features/schedules/`, gắn vào trang chi tiết workflow tại `ScheduleSlot` qua `WorkflowAfterStart`.

## UC-WF-SCH-01 — Đặt lịch cho workflow

- **Tác nhân** — Thành viên xem được workflow có `startInput` là `text` (trừ Ad Video).
- **Điều kiện trước** — Cờ `schedules` đang bật và thành viên xem được workflow hợp lệ.
- **Luồng chính** — Bảng **Run on a schedule** gửi `GET /schedule` (nhận `404` sẽ hiện biểu mẫu trống không báo lỗi). Thành viên chọn tần suất `daily`, `weekly` (kèm thứ trong tuần) hoặc `monthly` (ngày 1–28), giờ theo lưới 15 phút, múi giờ (mặc định `Asia/Ho_Chi_Minh`), nhập nội dung (tối đa 10.000 ký tự), tùy chọn xác nhận chi phí (`acknowledgeCost`) và công tắc `active`, rồi bấm **Save schedule** gửi `PUT /schedule` (bỏ `dayOfWeek` nếu không phải `weekly`, bỏ `dayOfMonth` nếu không phải `monthly`).
- **Luồng thay thế** — Workflow có `startInput` là `link`, `image`, `upload` hoặc là Ad Video không hiện bảng đặt lịch; lưu lại lịch hiện có cập nhật nguyên tử lịch cũ và xóa `pauseReason` nếu có.
- **Ngoại lệ** — Nội dung 10.001 ký tự bị bộ đếm chặn phía client; dữ liệu lệch lưới giờ/múi giờ/tần suất trả `400` theo trường; workflow bắt đầu bằng tệp trả `422 workflow.schedule.textInputOnly`; khu vực bị chặn clip H3 trả `403 CLIP_REGION_BLOCKED`; cờ tắt trả `503`.
- **Kết quả** — Lịch được lưu trong `workflow_schedule` kèm `next_run_at` tính theo múi giờ đã chọn.
- **Kiểm thử** — [WF-SCH-IT-05](testing.md#wf-sch-it-05) · [WF-SCH-IT-06](testing.md#wf-sch-it-06) · [WF-SCH-IT-13](testing.md#wf-sch-it-13) · [WF-SCH-CT-01](testing.md#wf-sch-ct-01) · [WF-SCH-CT-02](testing.md#wf-sch-ct-02) · [WF-SCH-CT-05](testing.md#wf-sch-ct-05)

## UC-WF-SCH-02 — Tạm dừng, tiếp tục, chạy ngay, xóa

- **Tác nhân** — Thành viên có lịch của workflow.
- **Điều kiện trước** — Thành viên đang có lịch trên workflow và cờ `schedules` bật.
- **Luồng chính** — Bản tóm tắt hiện trạng thái, lần chạy tới theo múi giờ của lịch (`nextRunLocal`, không đổi sang múi giờ trình duyệt) và các nút thao tác: **Pause** gửi `POST /schedule/pause` (idempotent, ẩn lần chạy tới, hiện **Resume**); **Run now** gửi `POST /schedule/run-now` và khi nhận `201` mở `/workflows/{workflowId}/runs/{runId}`; **Delete** mở hộp thoại xác nhận (trả tiêu điểm về nút Delete khi đóng) rồi gửi `DELETE /schedule` (`204`), trả biểu mẫu trống trong khi vẫn giữ lịch sử kích hoạt.
- **Luồng thay thế** — Các `404` và `503` không mang `code` được phân biệt theo tuyến (`GET /schedule` 404 = chưa có lịch; `PUT` 404 = workflow không còn; `pause`/`resume`/`run-now`/`DELETE` 404 = lịch không còn → tải lại lịch).
- **Ngoại lệ** — Bảng ánh xạ S3-1 đến S3-13 nằm tại [errorMap.ts](../../../frontend/src/features/schedules/errorMap.ts): `400` hiện dưới trường; `422 workflow.schedule.textInputOnly` ẩn biểu mẫu; `422 WORKFLOW_INCOMPLETE` hiện bước lỗi đầu tiên; `402 INSUFFICIENT_CREDITS` khi chạy ngay hiện nút "Turn on cost acknowledgement" khi số dư > 0 hoặc liên kết nạp credit khi số dư = 0; `403 CLIP_REGION_BLOCKED`; `503` đọc lại cờ và gỡ bảng nếu cờ đã tắt.
- **Kết quả** — Trạng thái lịch hoặc lượt chạy tức thời được thực thi chính xác mà không làm mất lịch sử kích hoạt.
- **Kiểm thử** — [WF-SCH-IT-06](testing.md#wf-sch-it-06) · [WF-SCH-IT-07](testing.md#wf-sch-it-07) · [WF-SCH-IT-13](testing.md#wf-sch-it-13) · [WF-SCH-CT-01](testing.md#wf-sch-ct-01) · [WF-SCH-CT-02](testing.md#wf-sch-ct-02) · [WF-SCH-CT-04](testing.md#wf-sch-ct-04)

## UC-WF-SCH-03 — Xem lịch sử các lần chạy

- **Tác nhân** — Thành viên có (hoặc từng có) lịch của workflow.
- **Điều kiện trước** — Bảng lịch đang mở và cờ `schedules` bật.
- **Luồng chính** — Giao diện gọi `GET /schedule/runs?page=&size=20` (mới nhất trước), hiển thị cách kích hoạt (`manual`/`scheduled`), thời điểm, trạng thái (`starting`, `started`, `failed`), thông báo lỗi khi thất bại và liên kết tới lần chạy khi có `runId`. Trang đầu tự đọc lại mỗi 15 giây trong vùng `aria-live="polite"` và dừng khi rời trang.
- **Luồng thay thế** — Có khung chờ riêng và trạng thái rỗng `"No fires yet."`.
- **Ngoại lệ** — Lỗi đọc lịch sử hiện khối lỗi có **Retry** chỉ gửi lại yêu cầu lịch sử mà vẫn giữ nguyên bản tóm tắt lịch.
- **Kết quả** — Thành viên theo dõi đầy đủ kết quả kích hoạt thủ công và tự động của lịch.
- **Kiểm thử** — [WF-SCH-IT-06](testing.md#wf-sch-it-06) · [WF-SCH-CT-03](testing.md#wf-sch-ct-03) · [WF-SCH-CT-06](testing.md#wf-sch-ct-06) · [WF-SCH-CT-09](testing.md#wf-sch-ct-09)

## UC-WF-SCH-04 — Xem mọi lịch của mình

- **Tác nhân** — Thành viên.
- **Điều kiện trước** — Cờ `schedules` đang bật.
- **Luồng chính** — Chọn tab **Lịch chạy** trong thanh điều hướng **Lượt chạy & Vận hành** để mở `/runs/schedules`. Giao diện gửi `GET /api/v1/schedules?status=&page=&size=20` với bộ lọc tất cả, `active`, `paused`. Backend chỉ trả lịch của người gọi mà workflow còn hiển thị với họ, sắp `active` theo lần chạy tới sớm nhất trước rồi `paused`. Mỗi thẻ hiện tên và liên kết workflow, tần suất, giờ chạy, lần chạy tới, trạng thái, lý do tạm dừng nếu có và nút **Tạm dừng** / **Tiếp tục**.
- **Luồng thay thế** — Workflow bị xóa hoặc chuyển riêng tư tạm ẩn khỏi danh sách và tổng nhưng vẫn được giữ lại nếu workflow hiển thị lại; `SchedulesFeatureGate` chuyển về `/runs` khi truy cập trực tiếp lúc cờ tắt.
- **Ngoại lệ** — `status` sai, `size > 100` hoặc `page < 0` trả `400` nêu tên tham số; chưa đăng nhập trả `401`; cờ tắt trả `503`.
- **Kết quả** — Thành viên quản lý tập trung toàn bộ lịch chạy cá nhân.
- **Kiểm thử** — [WF-SCH-IT-01](testing.md#wf-sch-it-01) đến [WF-SCH-IT-04](testing.md#wf-sch-it-04) · [WF-SCH-CT-07](testing.md#wf-sch-ct-07) · [WF-SCH-CT-08](testing.md#wf-sch-ct-08) · [WF-SCH-CT-12](testing.md#wf-sch-ct-12)

## UC-WF-SCH-05 — Kích hoạt lịch đến hạn theo chu kỳ

- **Tác nhân** — Bộ lập lịch cụm (`ScheduleTickJob`), chạy thay mặt chủ lịch.
- **Điều kiện trước** — Cờ `schedules` bật và một instance giữ được lease 5 phút của công việc cụm `workflow.schedule-tick` (chu kỳ `flowcortex.workflow.schedules.tick-interval`, mặc định `PT1M`).
- **Luồng chính** — Mỗi lượt đọc các lịch `active` có `next_run_at` đã qua (cũ nhất trước, lô 200; dừng sau 1.000 lịch hoặc 4 phút). Mỗi lịch được chiếm bằng cập nhật có điều kiện theo `next_run_at` cùng giao dịch với dòng `ScheduleFire` (`scheduled`/`starting`), rồi khởi chạy qua đường bắt đầu chạy với chủ lịch, đầu vào, `acknowledgeCost` và khóa idempotency `scheduled:<scheduleId>:<mili-giây khung giờ>`. Chỉ mục duy nhất `(schedule_id, scheduled_at)` đảm bảo tối đa một lượt chạy mỗi khung giờ kể cả khi hai instance cùng quét.
- **Luồng thay thế** — Lịch trễ chỉ chạy một lần rồi nhảy sang khung giờ đầu tiên sau hiện tại (không chạy bù). Chủ lịch bị tạm khóa hoặc đang xóa tài khoản (`BackgroundWorkGate`) không chạy, không ghi dòng kích hoạt, không gửi thông báo và chỉ dịch con trỏ sang khung kế tiếp. Dòng `starting` kẹt quá 10 phút không có lượt chạy được đánh dấu `failed` (`startInterrupted`) kèm một chuông; nếu đã có lượt chạy thì chuyển `started`.
- **Ngoại lệ** — Cờ tắt thì không đọc/ghi gì và ghi chỉ số `workflow.schedule.tick.passes{result=disabled}`. `BackgroundWorkGate` lỗi thì giữ nguyên lô và kết thúc lượt với `error`.
- **Kết quả** — Lịch đến hạn được kích hoạt tin cậy, đúng một lần mỗi khung giờ và tự hồi phục khi tiến trình gián đoạn.
- **Kiểm thử** — [WF-SCH-IT-08](testing.md#wf-sch-it-08) · [WF-SCH-IT-10](testing.md#wf-sch-it-10) · [WF-SCH-IT-11](testing.md#wf-sch-it-11) · [WF-SCH-IT-12](testing.md#wf-sch-it-12) · [WF-SCH-IT-13](testing.md#wf-sch-it-13)

## UC-WF-SCH-06 — Tạm dừng lịch bị từ chối và thông báo

- **Tác nhân** — Bộ lập lịch cụm (`ScheduleTickJob`); Thành viên nhận thông báo và xem lý do.
- **Điều kiện trước** — Một lượt kích hoạt lịch bị đường bắt đầu chạy từ chối.
- **Luồng chính** — Hệ thống đánh dấu `ScheduleFire` là `failed` (kèm mã và khóa thông báo lỗi) và áp dụng bảng quyết định theo thứ tự từ trên xuống (dòng đầu khớp thắng); nếu thuộc nhóm cần tạm dừng, ghi `pause_reason` có điều kiện theo con trỏ vừa chiếm (nên chỉnh sửa đồng thời của thành viên luôn thắng) và gửi thông báo chuông nếu áp dụng.
- **Luồng thay thế** — Thành viên tự tạm dừng, đặt lại hoặc tiếp tục sẽ xóa `pause_reason`; khi tiếp tục vẫn chạy đủ kiểm tra thông thường của workflow.
- **Ngoại lệ** — Lỗi bất ngờ không tạm dừng lịch và không gửi chuông, chỉ ghi log `ERROR`.
- **Kết quả** — Lịch hỏng vĩnh viễn dừng chạy tránh lỗi lặp và hiển thị lý do rõ ràng (`schedules.pauseReason.*`) trên bảng lịch và trang danh sách.
- **Kiểm thử** — [WF-SCH-IT-09](testing.md#wf-sch-it-09) · [WF-SCH-IT-12](testing.md#wf-sch-it-12) · [WF-SCH-CT-11](testing.md#wf-sch-ct-11)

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

## Cấu hình và chỉ số vận hành

- **Cờ `schedules`** — `FLOWCORTEX_WORKFLOW_SCHEDULES_ENABLED` (`flowcortex.workflow.schedules.enabled`): mặc định `false` ở môi trường cục bộ (`.env.example`, `docker-compose.yml`, `application.yml`) và `true` trên `compose.aws.yaml` (dùng như kill-switch). Đổi giá trị cần khởi động lại máy chủ; `useFeatures` đệm 30 giây. Trang admin Feature Switches hiện hàng `schedules` chỉ đọc.
- **Chỉ số** — `workflow.schedule.fire{outcome,reason}`, `workflow.schedule.tick.duration`, `workflow.schedule.tick.passes{result}`, `workflow.schedule.fire.lag.seconds` (p50, p95, p99), `workflow.schedule.overdue` (trễ > 5 phút); mỗi lượt ghi một dòng log `schedule.tick due=… started=… refused=… paused=… skipped=… lost=… error=… overdue=… ms=…`.

## Sơ đồ use case

![Use case lịch chạy workflow](diagrams/images/use-case.svg)

[Nguồn PlantUML](diagrams/source/use-case.puml)

## Sơ đồ hoạt động

![Activity lịch chạy workflow](diagrams/images/activity.svg)

[Nguồn PlantUML](diagrams/source/activity.puml)

## Sơ đồ tuần tự

![Sequence đặt lịch, chạy ngay và chu kỳ tick định kỳ](diagrams/images/sequence.svg)

[Nguồn PlantUML](diagrams/source/sequence.puml)

## Sơ đồ lớp miền

![Các lớp miền lịch chạy workflow](diagrams/images/domain-class.svg)

Sơ đồ mô tả quan hệ giữa `Workflow`, lịch chạy `WorkflowSchedule`, bản ghi từng lần kích hoạt `ScheduleFire` (vẫn được giữ sau khi xóa lịch với `scheduleId = null`) và lượt chạy `WorkflowRun`. [Nguồn PlantUML](diagrams/source/domain-class.puml)

## Kiểm thử

Danh mục chi tiết các ca kiểm thử nằm tại [testing.md](testing.md).

**Ca tự động tiêu biểu** — [Danh sách lịch theo người gọi và thứ tự active trước paused](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/SchedulesListIT.java#L50) · [Tick kèm tín dụng idempotent theo khung giờ](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/ScheduleTickCreditsIT.java#L82).
