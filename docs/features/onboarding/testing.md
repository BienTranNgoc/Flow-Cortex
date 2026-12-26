# Kiểm thử hướng dẫn người mới

Danh mục ca kiểm thử tiêu biểu cho [Hướng dẫn người mới](README.md). Liên kết trỏ trực tiếp tới các assertion trong ứng dụng thành viên (`frontend`) và ứng dụng quản trị (`admin`).

## Component test

### ONB-CT-01

- **UC liên quan** — [UC-ONB-01](README.md#uc-onb-01--thực-hiện-hành-trình-giới-thiệu-và-khảo-sát).
- **Mục tiêu** — Xác nhận luồng đi từ lời chào qua giới thiệu đến câu hỏi 1 của khảo sát lưu từng mốc tiến độ, tiếp tục đúng câu hỏi đã lưu, xử lý đúng màn hình Hoàn tất khi từng hoãn khảo sát (cả lúc chưa có và đã có đủ đáp án) và xem lại không ghi đè tiến độ.
- **Điều kiện** — Cờ `onboarding: true`, API `/api/v1/onboarding/status` trả trạng thái tương ứng.
- **Dữ liệu** — `progress: {}`, `progress: { v: 2, step: 'quiz', question: 4 }`, `surveyDeferredAt`, bộ đáp án đầy đủ `ANSWERED`.
- **Các bước** — Đi từ Welcome -> Tour -> Survey intro -> Question 1; mở lại với câu hỏi 4 đã lưu; mở lại màn hình Done bị hoãn và bấm **Back**; kích hoạt `requestReplay()` sau khi hoàn tất.
- **Kết quả mong đợi** — Ghi lần lượt `tour:home`, `survey-intro`, `{ step: 'quiz', question: 1 }`; mở đúng câu hỏi 4; khi đã hoãn và chưa trả lời thì ẩn dòng hoàn thành khảo sát và **Back** mở giới thiệu khảo sát; khi đã đủ đáp án thì hiện dòng hoàn thành khảo sát; xem lại không gọi `POST /progress`.
- **Liên kết kiểm thử** — [Lưu tiến độ từng bước](../../../frontend/src/features/onboarding/OnboardingFlow.test.tsx#L127) · [Tiếp tục câu hỏi](../../../frontend/src/features/onboarding/OnboardingFlow.test.tsx#L151) · [Quay lại khảo sát đã hoãn](../../../frontend/src/features/onboarding/OnboardingFlow.test.tsx#L163) · [Done khi đã có đủ đáp án](../../../frontend/src/features/onboarding/OnboardingFlow.test.tsx#L179) · [Xem lại không ghi tiến độ](../../../frontend/src/features/onboarding/OnboardingFlow.test.tsx#L350)

### ONB-CT-02

- **UC liên quan** — [UC-ONB-01](README.md#uc-onb-01--thực-hiện-hành-trình-giới-thiệu-và-khảo-sát).
- **Mục tiêu** — Xác nhận hành vi gửi đáp án khảo sát (rỗng gửi `null`, chọn nhiều gửi mảng, câu cuối gửi `finished: true`), xử lý lỗi lưu `500` kèm nút **Retry**, `Escape` đóng không ghi, **Skip** ghi `{ finished: true }`, xung đột `409` đóng êm, và không gọi API khi cờ `onboarding` tắt.
- **Điều kiện** — Cờ `onboarding` bật hoặc tắt; phản hồi `PATCH /quiz` và `POST /progress` theo từng kịch bản.
- **Dữ liệu** — Câu hỏi 2 (bỏ trống), câu hỏi 3 (chọn 1 và giả lập lỗi `500`), câu hỏi 4 (chọn nhiều `Technology`, `Marketing`), câu hỏi 6 (chọn `My team`), phản hồi `409`.
- **Các bước** — Thao tác `Escape`, `Skip`, trả lời câu 2..6, thử lại sau lỗi `500`, và kiểm tra khi `onboarding: false`.
- **Kết quả mong đợi** — `PATCH /quiz` gửi đúng payload; khi `500` giữ nguyên câu hỏi và đáp án đã chọn kèm nút **Retry**; `409` đóng hộp thoại không hiện alert; khi cờ tắt không phát sinh yêu cầu `/api/v1/onboarding/*`.
- **Liên kết kiểm thử** — [Đóng bằng Escape không ghi](../../../frontend/src/features/onboarding/OnboardingFlow.test.tsx#L194) · [Bỏ qua kết thúc bằng 1 lần ghi](../../../frontend/src/features/onboarding/OnboardingFlow.test.tsx#L205) · [Xung đột 409 đóng êm](../../../frontend/src/features/onboarding/OnboardingFlow.test.tsx#L216) · [Lưu đáp án đơn và đa chọn](../../../frontend/src/features/onboarding/OnboardingFlow.test.tsx#L228) · [Giữ câu hỏi và Retry khi 500](../../../frontend/src/features/onboarding/OnboardingFlow.test.tsx#L261) · [Hoàn tất câu cuối](../../../frontend/src/features/onboarding/OnboardingFlow.test.tsx#L285) · [Không gửi gì khi cờ tắt](../../../frontend/src/features/onboarding/OnboardingFlow.test.tsx#L342)

### ONB-CT-03

- **UC liên quan** — [UC-ONB-01](README.md#uc-onb-01--thực-hiện-hành-trình-giới-thiệu-và-khảo-sát).
- **Mục tiêu** — Xác nhận ghi nhận kết quả chạy đầu tiên (`POST /api/v1/me/first-result/claim`) chỉ gọi một lần khi `firstResult: 'pending'`, làm mới trạng thái khi `200`, bỏ qua êm khi `500`, và giữ màn hình Hoàn tất sử dụng được sau khi đóng lúc đang ghi thử mẫu.
- **Điều kiện** — Trạng thái có `firstResult: 'pending'` hoặc có `sampleWorkflow`.
- **Dữ liệu** — Phản hồi `200` / `500` cho `/me/first-result/claim`; mẫu `wf-1` (`Release notes`) với lệnh ghi tiến độ bị trễ.
- **Các bước** — Khởi tạo luồng ở hai kịch bản `claim` và bấm thử mẫu rồi nhấn `Escape` trước khi yêu cầu ghi hoàn tất rồi xem lại.
- **Kết quả mong đợi** — `claim` chỉ gọi 1 lần và không hiện lỗi khi `500`; sau khi xem lại, các nút trên màn hình Done không bị khóa kẹt.
- **Liên kết kiểm thử** — [Ghi nhận kết quả đầu tiên](../../../frontend/src/features/onboarding/OnboardingFlow.test.tsx#L307) · [Bỏ qua êm khi claim lỗi 500](../../../frontend/src/features/onboarding/OnboardingFlow.test.tsx#L325) · [Giữ màn hình Done dùng được khi đóng lúc đang ghi mẫu](../../../frontend/src/features/onboarding/OnboardingFlow.test.tsx#L377)

### ONB-CT-04

- **UC liên quan** — [UC-ONB-02](README.md#uc-onb-02--xem-và-cập-nhật-quy-trình-mẫu-hướng-dẫn).
- **Mục tiêu** — Xác nhận trang `/onboarding-sample` hiển thị ở chế độ chỉ đọc cho tài khoản chỉ có `platform.setting.view` và mở đầy đủ điều khiển lưu/xóa/bản dịch cho tài khoản có `platform.setting.update`.
- **Điều kiện** — Tài khoản `CUSTOMER_SUPPORT` chỉ có `platform.setting.view` hoặc quản trị viên có `platform.setting.update`.
- **Dữ liệu** — `AdminOnboardingSample` với `workflowId: "wf-1"`, `sampleInput: "Summarise the changelog"`, `sourceLocale: "en"`, bản dịch `vi`.
- **Các bước** — Mở `/onboarding-sample` với từng vai trò; với quản trị viên có quyền cập nhật, bấm **Save**.
- **Kết quả mong đợi** — Tài khoản chỉ xem có mọi trường ở trạng thái `readonly`/`disabled` và ẩn nút lưu/xóa/lưu bản dịch; tài khoản có quyền sửa gửi `PUT /api/v1/admin/onboarding/sample` đúng payload.
- **Liên kết kiểm thử** — [Quản trị chỉ đọc](../../../admin/src/features/onboarding/OnboardingSamplePage.test.tsx#L33) · [Quản trị có quyền cập nhật](../../../admin/src/features/onboarding/OnboardingSamplePage.test.tsx#L54)

## Nghiệm thu thủ công

### ONB-AC-01

- **UC liên quan** — [UC-ONB-01](README.md#uc-onb-01--thực-hiện-hành-trình-giới-thiệu-và-khảo-sát), [UC-ONB-02](README.md#uc-onb-02--xem-và-cập-nhật-quy-trình-mẫu-hướng-dẫn).
- **Trạng thái** — **Chưa tự động hóa (nghiệm thu thủ công cuối-đến-cuối).**
- **Mục tiêu** — Xác nhận khi quản trị viên đổi quy trình mẫu và bản dịch tiếng Việt tại `/onboarding-sample`, tài khoản thành viên mới mở màn hình Hoàn tất sẽ thấy đúng mẫu mới theo ngôn ngữ đang chọn và chạy thử được quy trình đó.
- **Điều kiện** — Môi trường chạy đủ backend, admin và frontend với cờ `onboarding` bật.
- **Các bước** — Cập nhật mẫu ở `/onboarding-sample`, đăng ký tài khoản thành viên mới, đi hết hành trình và bấm chạy thử mẫu.
- **Kết quả mong đợi** — Mẫu hiển thị đúng tên và đầu vào theo ngôn ngữ đang dùng; bấm chạy thử mở đúng quy trình với đầu vào điền sẵn.
