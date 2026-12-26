# Kiểm thử lịch chạy workflow

Danh mục ca tiêu biểu cho [UC-WF-SCH-01](README.md#uc-wf-sch-01--đặt-lịch-cho-workflow) đến [UC-WF-SCH-06](README.md#uc-wf-sch-06--tạm-dừng-lịch-bị-từ-chối-và-thông-báo). Ghi kết quả thực tế theo [hướng dẫn kiểm thử](../../TESTING.md).

## Integration test

### WF-SCH-IT-01

- **UC** — UC-WF-SCH-04
- **Mục tiêu** — `GET /api/v1/schedules` chỉ trả lịch của người gọi, sắp `active` theo lần chạy tới sớm nhất rồi `paused` kèm tên workflow; lọc `status` đếm đúng tổng; phân trang mang tổng mọi dòng.
- **Điều kiện & Dữ liệu** — Nhiều lịch `active`/`paused` của nhiều thành viên trong `SchedulesListIT`.
- **Bước** — Gọi `GET /api/v1/schedules` có và không có bộ lọc `status` và phân trang.
- **Kết quả mong đợi** — Thứ tự và tổng số dòng chính xác cho từng thành viên.
- **Bằng chứng** — [listsOnlyTheCallersRowsActiveBySoonestFireThenPausedWithTheWorkflowName](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/SchedulesListIT.java#L50) · [theStatusFilterListsOnlyThatStatusAndCountsOnlyIt](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/SchedulesListIT.java#L80) · [pagesCarryTheTotalOfAllListedRows](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/SchedulesListIT.java#L171)

### WF-SCH-IT-02

- **UC** — UC-WF-SCH-04
- **Mục tiêu** — `status` sai, `size` vượt 100 và `page` âm trả `400` nêu đúng tham số theo ngôn ngữ người gọi; thiếu token trả `401`.
- **Điều kiện & Dữ liệu** — Tham số truy vấn không hợp lệ và yêu cầu không JWT.
- **Bước** — Gửi `GET /api/v1/schedules` với từng tham số lỗi và không có token.
- **Kết quả mong đợi** — `400` với khóa trường tương ứng và `401` khi ẩn danh.
- **Bằng chứng** — [aBadStatusIs400NamingStatusInTheCallersLanguage](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/SchedulesListIT.java#L100) · [aSizeOver100AndANegativePageAre400NamingTheParameter](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/SchedulesListIT.java#L116) · [withoutATokenTheAnswerIs401](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/SchedulesListIT.java#L196)

### WF-SCH-IT-03

- **UC** — UC-WF-SCH-04
- **Mục tiêu** — Workflow chuyển riêng tư hoặc bị xóa biến mất khỏi danh sách và tổng (quay lại khi hiển thị lại); người chưa có lịch nhận trang rỗng.
- **Điều kiện & Dữ liệu** — Lịch gắn với workflow thay đổi visibility và trạng thái xóa.
- **Bước** — Đổi visibility/xóa workflow rồi đọc danh sách lịch.
- **Kết quả mong đợi** — Ẩn lịch tương ứng khỏi danh sách và tổng mà không mất bản ghi khi mở lại.
- **Bằng chứng** — [aWorkflowMadePrivateDisappearsFromTheListAndTheTotalThenReturns](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/SchedulesListIT.java#L132) · [aDeletedWorkflowDisappearsFromTheListAndTheTotal](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/SchedulesListIT.java#L153) · [aMemberWithNoScheduleGetsAnEmptyPage](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/SchedulesListIT.java#L187)

### WF-SCH-IT-04

- **UC** — UC-WF-SCH-04
- **Mục tiêu** — Truy vấn `findPageVisible` sắp đúng thứ tự, đếm tổng chính xác và không bao giờ trả lịch của thành viên khác.
- **Điều kiện & Dữ liệu** — `WorkflowScheduleRepositoryIT` trên PostgreSQL.
- **Bước** — Chạy truy vấn phân trang cho nhiều chủ lịch trên cùng workflow.
- **Kết quả mong đợi** — Cách ly tuyệt đối lịch giữa các thành viên.
- **Bằng chứng** — [pageVisibleOrdersActiveBySoonestFireThenPausedAndCountsTheTotal](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/WorkflowScheduleRepositoryIT.java#L461) · [pageVisibleNeverReturnsAnotherMembersScheduleEvenOnAWorkflowTheCallerOwns](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/WorkflowScheduleRepositoryIT.java#L487)

### WF-SCH-IT-05

- **UC** — UC-WF-SCH-01 đến UC-WF-SCH-04 (cờ `schedules`)
- **Mục tiêu** — Khi cờ `schedules` tắt, mọi tuyến hợp lệ trả `503` kể cả danh sách người chưa có lịch; khi bật, `/api/v1/features` trả `schedules: true` ở cuối thân.
- **Điều kiện & Dữ liệu** — `SchedulesSwitchOffIT` và `FeaturesEndpointIT`.
- **Bước** — Gọi các tuyến lịch khi cờ tắt và đọc `/api/v1/features` khi cờ bật.
- **Kết quả mong đợi** — `503 feature.turnedOff` không lộ dữ liệu khi tắt; trả `schedules: true` khi bật.
- **Bằng chứng** — [switchOffAnswers503OnEveryWellFormedRouteAndStoresNothing](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/SchedulesSwitchOffIT.java#L33) · [aMemberWithNoScheduleGets503OnTheListNeverAnEmptyPage](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/SchedulesSwitchOffIT.java#L60) · [theSchedulesSwitchReadsTrueAndComesLast](../../../backend/boot/app/src/test/java/com/flowcortex/app/features/FeaturesEndpointIT.java#L168)

### WF-SCH-IT-06

- **UC** — UC-WF-SCH-01, UC-WF-SCH-02, UC-WF-SCH-03
- **Mục tiêu** — Đặt/thay lịch, từ chối lỗi theo trường `400`, chặn workflow nhận tệp `422 textInputOnly`, tạm dừng/tiếp tục idempotent, xóa `204` giữ lịch sử, chạy ngay giữ nguyên lịch và lịch sử mới nhất trước.
- **Điều kiện & Dữ liệu** — `SchedulesEndpointsIT`.
- **Bước** — Thực hiện đầy đủ vòng đời CRUD, pause/resume, run-now, delete và đọc lịch sử.
- **Kết quả mong đợi** — Mọi tuyến tuân thủ hợp đồng và không để sót dữ liệu sai.
- **Bằng chứng** — [putCreatesThenReplacesOneSchedule](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/SchedulesEndpointsIT.java#L62) · [offGridTimeMissingDayUnknownZoneAndUnknownFrequencyAre400KeyedByFieldWithNothingStored](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/SchedulesEndpointsIT.java#L122) · [mediaFirstWorkflowIs422TextInputOnly](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/SchedulesEndpointsIT.java#L161) · [pauseAndResumeAreIdempotentAndRecomputeNextRun](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/SchedulesEndpointsIT.java#L259) · [deleteIs204KeepsHistoryAndWorksAfterWorkflowDeleted](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/SchedulesEndpointsIT.java#L326) · [runNowStartsTheScheduleInputAndKeepsStatusAndNextRun](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/SchedulesEndpointsIT.java#L357) · [historyIsNewestFirstAndOwnOnly](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/SchedulesEndpointsIT.java#L400)

### WF-SCH-IT-07

- **UC** — UC-WF-SCH-02
- **Mục tiêu** — Chạy ngay khi số dư 0 trả `402` và ghi một dòng kích hoạt thất bại.
- **Điều kiện & Dữ liệu** — `SchedulesCreditsIT` với số dư credit 0.
- **Bước** — Gọi `POST /schedule/run-now`.
- **Kết quả mong đợi** — `402 Payment Required` và có dòng `ScheduleFire` trạng thái `failed`.
- **Bằng chứng** — [runNowWithZeroBalanceIs402AndRecordsAFailedFire](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/SchedulesCreditsIT.java#L35)

### WF-SCH-IT-08

- **UC** — UC-WF-SCH-05
- **Mục tiêu** — `ScheduleTickJob` xử lý lịch trễ một lần rồi nhảy qua các khung đã lỡ, chống chạy trùng khi hai lượt cùng quét, bỏ qua chủ lịch bị khóa hoặc đang xóa tài khoản, và đăng ký chu kỳ 1 phút / thuê 5 phút.
- **Điều kiện & Dữ liệu** — `ScheduleTickIT`.
- **Bước** — Chạy các kịch bản tick đơn, song song và chủ lịch không đủ điều kiện chạy nền.
- **Kết quả mong đợi** — Mỗi khung giờ tạo tối đa một lượt chạy; con trỏ tiến đúng quy định.
- **Bằng chứng** — [ScheduleTickIT](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/ScheduleTickIT.java)

### WF-SCH-IT-09

- **UC** — UC-WF-SCH-06
- **Mục tiêu** — Từ chối vĩnh viễn (workflow chuyển riêng tư, chưa hoàn chỉnh) tự tạm dừng lịch với `pause_reason`, ghi `failed` và gửi một thông báo; người dùng ghi lại sẽ xóa lý do; dòng `starting` quá 10 phút được hồi phục thành `started` hoặc `failed` (`startInterrupted`).
- **Điều kiện & Dữ liệu** — `ScheduleTickIT`.
- **Bước** — Chạy tick gặp từ chối và hồi phục các dòng kích hoạt bị kẹt.
- **Kết quả mong đợi** — Cập nhật đúng `pause_reason`, trạng thái `ScheduleFire` và số lượng thông báo.
- **Bằng chứng** — [ScheduleTickIT](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/ScheduleTickIT.java)

### WF-SCH-IT-10

- **UC** — UC-WF-SCH-05, UC-WF-SCH-06
- **Mục tiêu** — Xác minh lược đồ DB (ràng buộc `pause_reason`, chỉ mục duy nhất `(schedule_id, scheduled_at)`) và các truy vấn `findDue`, `claim`, `pauseRefused`, `failStale`, `healStarted`.
- **Điều kiện & Dữ liệu** — `ScheduleTickSchemaIT` và `WorkflowScheduleTickRepositoryIT`.
- **Bước** — Kiểm tra ràng buộc DB và chạy từng phương thức repository.
- **Kết quả mong đợi** — CSDL chặn trùng khung giờ và các câu lệnh nguyên tử chạy đúng.
- **Bằng chứng** — [ScheduleTickSchemaIT](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/ScheduleTickSchemaIT.java) · [WorkflowScheduleTickRepositoryIT](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/WorkflowScheduleTickRepositoryIT.java#L47)

### WF-SCH-IT-11

- **UC** — UC-WF-SCH-05
- **Mục tiêu** — Cổng `BackgroundWorkGate` cho phép tài khoản hoạt động và chặn tài khoản bị khóa, đang xóa hoặc không tồn tại.
- **Điều kiện & Dữ liệu** — `BackgroundWorkGateIT`.
- **Bước** — Gọi `BackgroundWorkGate` với các trạng thái người dùng khác nhau.
- **Kết quả mong đợi** — Phân biệt chính xác tài khoản được phép chạy nền.
- **Bằng chứng** — [BackgroundWorkGateIT](../../../backend/boot/app/src/test/java/com/flowcortex/app/user/BackgroundWorkGateIT.java)

### WF-SCH-IT-12

- **UC** — UC-WF-SCH-05, UC-WF-SCH-06
- **Mục tiêu** — Tick kèm tín dụng: số dư 0 ghi `failed` (`INSUFFICIENT_CREDITS`), giữ `active` và gửi 1 chuông; số dư dương tạo lượt chạy, trừ credit thật, khớp `chargedCredits` và idempotent khi chạy lại khung giờ.
- **Điều kiện & Dữ liệu** — `ScheduleTickCreditsIT`.
- **Bước** — Chạy tick ở số dư 0 và số dư dương, sau đó chạy lại cùng khung giờ.
- **Kết quả mong đợi** — Trừ credit chính xác một lần duy nhất mỗi khung giờ.
- **Bằng chứng** — [zeroBalanceFailsTheFireKeepsTheScheduleAndRingsOneBell](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/ScheduleTickCreditsIT.java#L55) · [positiveBalanceStartsOneRunDeductsCreditsAndStaysIdempotentOnRepeatSlotTick](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/ScheduleTickCreditsIT.java#L82)

### WF-SCH-IT-13

- **UC** — UC-WF-SCH-01, UC-WF-SCH-02, UC-WF-SCH-05
- **Mục tiêu** — Giới hạn clip H3 trên lịch chạy: chạm giới hạn ngày ghi `failed` (`CLIP_DAILY_LIMIT`), giữ lịch `active` và gửi 1 thông báo; tạo/tiếp tục/chạy ngay từ khu vực bị chặn trả `403 CLIP_REGION_BLOCKED`.
- **Điều kiện & Dữ liệu** — `ScheduleClipGuardIT`.
- **Bước** — Kích hoạt tick vượt giới hạn ngày và gọi API từ IP thuộc khu vực bị chặn.
- **Kết quả mong đợi** — Không tạo lượt chạy khi chạm giới hạn và chặn tương tác từ khu vực cấm.
- **Bằng chứng** — [scheduledTickAtDailyClipLimitFailsFireKeepsScheduleActiveAndEmitsOneNotification](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/ScheduleClipGuardIT.java#L56) · [interactiveScheduleCreateResumeAndRunNowFromBlockedRegionReturn403ClipRegionBlocked](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/ScheduleClipGuardIT.java#L83)

## Component test

### WF-SCH-CT-01

- **UC** — UC-WF-SCH-01, UC-WF-SCH-02, UC-WF-SCH-03
- **Mục tiêu** — `SchedulePanel` hiện đúng theo loại workflow/cờ, biểu mẫu trống khi 404, lọc trường theo tần suất, chặn 10001 ký tự, `aria-busy`, điều hướng Run now và hộp thoại xóa giữ lịch sử.
- **Điều kiện & Dữ liệu** — `SchedulePanel.test.tsx`.
- **Bước** — Thao tác lưu, tạm dừng, tiếp tục, chạy ngay và xóa lịch.
- **Kết quả mong đợi** — Đúng payload, tiêu điểm và trạng thái giao diện.
- **Bằng chứng** — [SchedulePanel.test.tsx](../../../frontend/src/features/schedules/SchedulePanel.test.tsx)

### WF-SCH-CT-02

- **UC** — UC-WF-SCH-01, UC-WF-SCH-02
- **Mục tiêu** — Phản ứng trên `SchedulePanel` khi máy chủ từ chối: lỗi trường 400, nút bật xác nhận chi phí (402 số dư > 0), liên kết nạp credit (số dư 0), ẩn biểu mẫu `textInputOnly`, bước lỗi đầu tiên, 404 tải lại, 503 gỡ bảng và đọc lại cờ.
- **Điều kiện & Dữ liệu** — `SchedulePanelRefusals.test.tsx`.
- **Bước** — Mô phỏng từng phản hồi lỗi trên bảng điều khiển.
- **Kết quả mong đợi** — Thực hiện đúng hành động hồi phục của từng dòng lỗi.
- **Bằng chứng** — [SchedulePanelRefusals.test.tsx](../../../frontend/src/features/schedules/SchedulePanelRefusals.test.tsx)

### WF-SCH-CT-03

- **UC** — UC-WF-SCH-03
- **Mục tiêu** — Danh sách lịch sử kích hoạt có khung chờ riêng, nút "Retry" chỉ tải lại lịch sử khi 500, trạng thái rỗng và dòng thất bại không có liên kết lượt chạy.
- **Điều kiện & Dữ liệu** — `ScheduleFires.test.tsx`.
- **Bước** — Render các trạng thái loading, lỗi 500, rỗng và có dữ liệu.
- **Kết quả mong đợi** — Lỗi lịch sử không che bản tóm tắt lịch.
- **Bằng chứng** — [ScheduleFires.test.tsx](../../../frontend/src/features/schedules/ScheduleFires.test.tsx)

### WF-SCH-CT-04

- **UC** — UC-WF-SCH-01 đến UC-WF-SCH-04
- **Mục tiêu** — Kiểm tra bảng ánh xạ lỗi S3-1 đến S3-13 bằng cả tiếng Anh và tiếng Việt.
- **Điều kiện & Dữ liệu** — `errorMap.test.ts`.
- **Bước** — Chạy ánh xạ lỗi cho từng mã phản hồi.
- **Kết quả mong đợi** — Đủ bản dịch hai ngôn ngữ và đúng hành động xử lý.
- **Bằng chứng** — [errorMap.test.ts](../../../frontend/src/features/schedules/errorMap.test.ts)

### WF-SCH-CT-05

- **UC** — UC-WF-SCH-01
- **Mục tiêu** — Quy tắc biểu mẫu: thân yêu cầu theo tần suất, lưới 15 phút, ngày 1–28, trần 10000 ký tự và múi giờ mặc định `Asia/Ho_Chi_Minh`.
- **Điều kiện & Dữ liệu** — `schedulePanelRules.test.ts`.
- **Bước** — Kiểm tra tạo payload và xác thực biểu mẫu.
- **Kết quả mong đợi** — Bỏ trường không áp dụng và chặn giá trị ngoài giới hạn.
- **Bằng chứng** — [schedulePanelRules.test.ts](../../../frontend/src/features/schedules/schedulePanelRules.test.ts)

### WF-SCH-CT-06

- **UC** — UC-WF-SCH-03
- **Mục tiêu** — Hook `useSchedules` không gửi yêu cầu khi cờ tắt/chưa đọc xong, coi 404 là chưa có lịch và tự đọc lại lịch sử đúng mốc 15000 ms (không ở 14999 ms).
- **Điều kiện & Dữ liệu** — `useSchedules.test.ts` với đồng hồ giả.
- **Bước** — Chạy hook theo trạng thái cờ và bước nhảy thời gian.
- **Kết quả mong đợi** — Đúng nhịp làm mới 15 giây và tuân thủ cổng cờ.
- **Bằng chứng** — [useSchedules.test.ts](../../../frontend/src/features/schedules/useSchedules.test.ts)

### WF-SCH-CT-07

- **UC** — UC-WF-SCH-04
- **Mục tiêu** — `SchedulesFeatureGate` chuyển về `/runs` khi cờ tắt, không hiển thị gì khi đang tải cờ và mở trang khi cờ bật.
- **Điều kiện & Dữ liệu** — `SchedulesFeatureGate.test.tsx`.
- **Bước** — Render cổng cờ ở ba trạng thái.
- **Kết quả mong đợi** — Chặn truy cập trực tiếp `/runs/schedules` khi cờ tắt.
- **Bằng chứng** — [SchedulesFeatureGate.test.tsx](../../../frontend/src/features/schedules/SchedulesFeatureGate.test.tsx)

### WF-SCH-CT-08

- **UC** — UC-WF-SCH-04
- **Mục tiêu** — Trang `/runs/schedules` xử lý đang tải, lỗi có "Retry", rỗng, lọc `status=paused`, tạm dừng theo dòng và chỉ hiện tab Lịch chạy khi cờ bật.
- **Điều kiện & Dữ liệu** — `SchedulesPage.test.tsx` và `RunHistorySchedulesLink.test.tsx`.
- **Bước** — Render trang danh sách và thanh điều hướng ở hai trạng thái cờ.
- **Kết quả mong đợi** — Đúng bộ lọc, thao tác và hiển thị tab theo cờ.
- **Bằng chứng** — [SchedulesPage.test.tsx](../../../frontend/src/features/schedules/SchedulesPage.test.tsx) · [RunHistorySchedulesLink.test.tsx](../../../frontend/src/features/schedules/RunHistorySchedulesLink.test.tsx#L28)

### WF-SCH-CT-09

- **UC** — UC-WF-SCH-01 đến UC-WF-SCH-04
- **Mục tiêu** — Kiểm tra trợ năng: vùng lịch sử `aria-live="polite"`, nhãn cho mọi ô chọn, kích thước mục tiêu chạm và bố cục CSS.
- **Điều kiện & Dữ liệu** — `schedulesA11y.test.tsx`.
- **Bước** — Kiểm tra thuộc tính truy cập và bố cục.
- **Kết quả mong đợi** — Đạt đầy đủ tiêu chuẩn trợ năng.
- **Bằng chứng** — [schedulesA11y.test.tsx](../../../frontend/src/features/schedules/schedulesA11y.test.tsx)

### WF-SCH-CT-10

- **UC** — UC-WF-SCH-01, cờ `schedules`
- **Mục tiêu** — Cờ `schedules` mặc định tắt trong `useFeatures` và hiện hàng chỉ đọc trên trang admin Feature Switches.
- **Điều kiện & Dữ liệu** — `useFeatures.test.ts` và `FeatureSwitchesPage.test.tsx`.
- **Bước** — Kiểm tra giá trị mặc định frontend và hàng hiển thị admin.
- **Kết quả mong đợi** — Khớp thiết kế cổng cờ và chỉ đọc ở admin.
- **Bằng chứng** — [useFeatures.test.ts](../../../frontend/src/app/useFeatures.test.ts) · [FeatureSwitchesPage.test.tsx](../../../admin/src/features/featureSwitches/FeatureSwitchesPage.test.tsx)

### WF-SCH-CT-11

- **UC** — UC-WF-SCH-06
- **Mục tiêu** — Hiển thị dòng lý do tạm dừng của hệ thống (không hiện với tạm dừng thủ công, rơi về câu chung với lý do lạ) ở cả `SchedulePanel` và `SchedulesPage` bằng tiếng Anh và tiếng Việt.
- **Điều kiện & Dữ liệu** — `SchedulePanel.test.tsx` và `SchedulesPage.test.tsx`.
- **Bước** — Render lịch có và không có `pauseReason`.
- **Kết quả mong đợi** — Hiện đúng thông điệp bản địa hóa.
- **Bằng chứng** — [SchedulePanel.test.tsx](../../../frontend/src/features/schedules/SchedulePanel.test.tsx) · [SchedulesPage.test.tsx](../../../frontend/src/features/schedules/SchedulesPage.test.tsx)

### WF-SCH-CT-12

- **UC** — UC-WF-SCH-01 đến UC-WF-SCH-04
- **Mục tiêu** — Luồng liên trang giữa `SchedulePanel` và `SchedulesPage`: tạo lịch kèm `acknowledgeCost`, đồng bộ trạng thái `active`/`paused` và `nextRunLocal` hai chiều, `aria-busy`, tiêu điểm hộp thoại xóa, chạy ngay và phục hồi qua "Retry".
- **Điều kiện & Dữ liệu** — `ScheduleFlow.test.tsx`.
- **Bước** — Chạy hành trình xuyên hai màn hình.
- **Kết quả mong đợi** — Dữ liệu đồng bộ nhất quán giữa bảng chi tiết và trang danh sách.
- **Bằng chứng** — [ScheduleFlow.test.tsx](../../../frontend/src/features/schedules/ScheduleFlow.test.tsx)

## Nghiệm thu thủ công

### WF-SCH-MT-01

- **UC** — UC-WF-SCH-01 đến UC-WF-SCH-04
- **Trạng thái** — Chưa tự động hóa (nghiệm thu thủ công trên trình duyệt).
- **Mục tiêu** — Kiểm tra `SchedulePanel` và trang `/runs/schedules` ở độ rộng 375 px và 1920 px.
- **Điều kiện** — Môi trường bật `FLOWCORTEX_WORKFLOW_SCHEDULES_ENABLED=true`.
- **Bước** — Mở trang chi tiết workflow và `/runs/schedules` ở hai kích thước màn hình.
- **Kết quả mong đợi** — Không cuộn ngang trang, nút cao tối thiểu 44 px, danh sách lịch sử cuộn gọn trong vùng của nó.
