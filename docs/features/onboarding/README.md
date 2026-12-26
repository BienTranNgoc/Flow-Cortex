# Hướng dẫn người mới

## UC-ONB-01 — Thực hiện hành trình giới thiệu và khảo sát

- **Tác nhân** — Thành viên.
- **Điều kiện trước** — Thành viên đã đăng nhập và cờ tính năng `onboarding` trong `GET /api/v1/features` đang bật.
- **Luồng chính** — Giao diện đọc `GET /api/v1/onboarding/status`. Thành viên đi lần lượt từ Lời chào, phần Giới thiệu đến phần Khảo sát (6 câu hỏi) rồi tới màn hình Hoàn tất. Hệ thống lưu tiến độ sau mỗi bước qua `POST /api/v1/onboarding/progress` và lưu từng câu trả lời (đơn chọn, đa chọn hoặc `null` khi bỏ trống) qua `PATCH /api/v1/onboarding/quiz` để có thể tiếp tục đúng vị trí khi mở lại. Câu hỏi cuối gửi `finished: true`.
- **Luồng thay thế** — Nếu đã lưu câu hỏi đang làm dở, hành trình mở thẳng tại câu hỏi đó. Nếu từng hoãn khảo sát (`surveyDeferredAt`), màn hình Hoàn tất xét các đáp án đã lưu (ẩn dòng đã làm khảo sát nếu chưa đủ đáp án và cho bấm **Back** quay về giới thiệu khảo sát; hiện dòng đã làm khảo sát nếu đủ đáp án). Bấm **Skip** kết thúc hành trình bằng một lần ghi `{ finished: true }`. Nhấn `Escape` đóng hộp thoại cho phiên hiện tại mà không ghi. Khi đã hoàn tất, thành viên có thể kích hoạt xem lại (Lời chào -> Giới thiệu -> Hoàn tất) mà không ghi đè tiến độ, hoặc bấm chạy thử quy trình mẫu trên màn hình Hoàn tất. Nếu `firstResult` là `pending`, giao diện tự gọi `POST /api/v1/me/first-result/claim` một lần và làm mới trạng thái khi `200`.
- **Ngoại lệ** — Khi cờ `onboarding` tắt, giao diện không mở hộp thoại và không gọi API onboarding. Khi `PATCH /api/v1/onboarding/quiz` trả lỗi `500`, giao diện giữ nguyên câu hỏi cùng đáp án đã chọn và hiện nút **Retry**. Khi `POST /api/v1/onboarding/progress` trả `409`, hộp thoại đóng êm không hiện thông báo lỗi. Khi `claim` trả `500`, giao diện bỏ qua êm và không thử lại.
- **Kết quả** — Tiến độ, đáp án khảo sát và trạng thái hoàn tất của thành viên được lưu bền vững.
- **Kiểm thử** — [ONB-CT-01](testing.md#onb-ct-01) · [ONB-CT-02](testing.md#onb-ct-02) · [ONB-CT-03](testing.md#onb-ct-03) · [ONB-AC-01](testing.md#onb-ac-01)

## UC-ONB-02 — Xem và cập nhật quy trình mẫu hướng dẫn

- **Tác nhân** — Nhân viên vận hành (`platform.setting.view`), Quản trị viên (`platform.setting.view` và `platform.setting.update`).
- **Điều kiện trước** — Đã đăng nhập ứng dụng quản trị và mở [`/onboarding-sample`](../../../admin/src/app/shell/nav.ts#L181) (yêu cầu `platform.setting.view`).
- **Luồng chính** — Trang tải cấu hình quy trình mẫu hiện tại từ `GET /api/v1/admin/onboarding/sample` gồm quy trình, đầu vào mẫu, ngôn ngữ nguồn và các bản dịch. Quản trị viên có quyền `platform.setting.update` có thể chỉnh `workflowId`, `sampleInput`, `sourceLocale`, bản dịch theo ngôn ngữ hoặc xóa cấu hình và lưu qua `PUT /api/v1/admin/onboarding/sample`.
- **Luồng thay thế** — Người dùng chỉ có quyền `platform.setting.view` xem toàn bộ trường ở chế độ chỉ đọc (`readonly`/`disabled`) và không thấy các nút **Save**, **Clear**, **Save translation**.
- **Ngoại lệ** — Thiếu quyền xem không vào được trang; thay đổi mẫu dùng API quản trị tách biệt hoàn toàn với API tiến độ cá nhân của thành viên.
- **Kết quả** — Cấu hình mẫu hướng dẫn và bản dịch mới được lưu và trả về cho thành viên trong `/api/v1/onboarding/status`.
- **Kiểm thử** — [ONB-CT-04](testing.md#onb-ct-04) · [ONB-AC-01](testing.md#onb-ac-01)

## Quy tắc nghiệp vụ và API liên quan

- Trong menu quản trị, [`/onboarding-sample`](../../../admin/src/app/shell/nav.ts#L181) cần `platform.setting.view`. Thay đổi mẫu và tiến độ cá nhân dùng các API riêng.
- API chính:
  - [`/api/v1/onboarding/status`](../../openapi.yaml#L13389)
  - [`/api/v1/onboarding/progress`](../../openapi.yaml#L5418)
  - [`/api/v1/onboarding/quiz`](../../openapi.yaml#L5359)
  - [`/api/v1/admin/onboarding/sample`](../../openapi.yaml#L2146)

## Sơ đồ use case

![Use case hướng dẫn người mới](diagrams/images/use-case.svg)

Hành trình giới thiệu, khảo sát, xem lại, chạy thử mẫu của thành viên và quản trị mẫu hướng dẫn theo quyền. [Nguồn PlantUML](diagrams/source/use-case.puml)

## Sơ đồ hoạt động

![Activity hướng dẫn người mới](diagrams/images/activity.svg)

Luồng khôi phục bước/câu hỏi đã lưu, xử lý bỏ qua, Escape, lỗi `500`/`409` và ghi nhận kết quả đầu tiên. [Nguồn PlantUML](diagrams/source/activity.puml)

## Sơ đồ tuần tự

![Sequence hướng dẫn người mới](diagrams/images/sequence.svg)

Tương tác giữa giao diện thành viên, giao diện quản trị và backend qua các API tiến độ, khảo sát, ghi nhận kết quả đầu tiên và cấu hình mẫu. [Nguồn PlantUML](diagrams/source/sequence.puml)

## Sơ đồ lớp miền

Không áp dụng sơ đồ lớp miền riêng: nhóm chỉ lưu hồ sơ tiến độ/khảo sát phẳng cho mỗi thành viên và một bản ghi cấu hình quy trình mẫu phía quản trị, không có đồ thị quan hệ giữa nhiều thực thể miền.

## Kiểm thử

Danh mục ca kiểm thử chi tiết nằm tại [testing.md](testing.md):

- [ONB-CT-01](testing.md#onb-ct-01) — Lưu tiến độ từng bước, tiếp tục câu hỏi và quay lại khảo sát đã hoãn ([OnboardingFlow.test.tsx](../../../frontend/src/features/onboarding/OnboardingFlow.test.tsx#L127)).
- [ONB-CT-02](testing.md#onb-ct-02) — Lưu đáp án khảo sát, xử lý `Escape`, `Skip`, `409`, `500` và cờ tắt ([OnboardingFlow.test.tsx](../../../frontend/src/features/onboarding/OnboardingFlow.test.tsx#L194)).
- [ONB-CT-03](testing.md#onb-ct-03) — Ghi nhận kết quả đầu tiên và an toàn trạng thái khi đóng lúc đang ghi mẫu ([OnboardingFlow.test.tsx](../../../frontend/src/features/onboarding/OnboardingFlow.test.tsx#L307)).
- [ONB-CT-04](testing.md#onb-ct-04) — Chế độ chỉ đọc và cập nhật mẫu hướng dẫn phía quản trị ([OnboardingSamplePage.test.tsx](../../../admin/src/features/onboarding/OnboardingSamplePage.test.tsx#L33)).
