# Lưu và sao chép workflow

Thành viên lưu workflow để quay lại nhanh và sao chép workflow người khác đã mở cho phép chép thành bản nháp của mình. Giao diện dùng các API `PUT /api/v1/workflows/{id}/bookmark` và `POST /api/v1/workflows/{id}/fork`; backend bổ sung trường `bookmarked` vào `WorkflowResponse`.

## UC-WF-BF-01 — Lưu hoặc bỏ lưu workflow

- **Tác nhân** — Thành viên đã đăng nhập.
- **Điều kiện trước** — Workflow hiển thị với thành viên. Chủ sở hữu cũng được lưu workflow của chính mình.
- **Luồng chính** — Thành viên nhấn nút lưu trên thẻ workflow, dòng trong danh sách hoặc vùng đầu trang chi tiết (`WorkflowHeaderActions`). Giao diện đổi `aria-pressed` ngay (cập nhật lạc quan), gửi một yêu cầu `PUT /api/v1/workflows/{id}/bookmark` (idempotent) rồi làm mới danh sách. Nhấn lần hai khi yêu cầu chưa xong không gửi thêm yêu cầu.
- **Luồng thay thế** — Bấm lại nút đang lưu sẽ bỏ lưu workflow; danh sách đã lưu sắp xếp mới nhất trước.
- **Ngoại lệ** — Lỗi 5xx hoặc mạng: hoàn tác và hiện thông báo không lưu được. `404`: hoàn tác, bỏ workflow khỏi danh sách đệm và báo không còn khả dụng.
- **Kết quả** — `GET /workflows` và `GET /workflows/{id}` trả `bookmarked` đúng với từng thành viên mà không phát sinh truy vấn N+1.
- **Kiểm thử** — [WF-BF-IT-01](testing.md#wf-bf-it-01) đến [WF-BF-IT-04](testing.md#wf-bf-it-04) · [WF-BF-CT-01](testing.md#wf-bf-ct-01) · [WF-BF-CT-04](testing.md#wf-bf-ct-04)

Hook `useBookmark` dùng chung yêu cầu `PUT` với hook của chợ workflow; cập nhật lạc quan, hoàn tác và xử lý `404` nằm riêng trong `useBookmark`.

## UC-WF-BF-02 — Lọc danh sách Đã lưu

- **Tác nhân** — Thành viên đã đăng nhập.
- **Điều kiện trước** — Đang mở danh sách `/workflows`.
- **Luồng chính** — Bấm nút **Saved only** để lọc danh sách phía client theo `bookmarked` mà không gửi yêu cầu HTTP mới.
- **Luồng thay thế** — Khi chưa lưu workflow nào, trang hiện trạng thái rỗng `filterEmpty`; khi bỏ lưu dòng cuối cùng trong chế độ lọc, tiêu điểm chuyển về tiêu đề trang.
- **Ngoại lệ** — Không áp dụng (thao tác lọc thuần trên dữ liệu đã tải).
- **Kết quả** — Chỉ hiển thị các workflow thành viên đang lưu.
- **Kiểm thử** — [WF-BF-CT-02](testing.md#wf-bf-ct-02)

## UC-WF-BF-03 — Sao chép workflow thành bản nháp

- **Tác nhân** — Thành viên đã đăng nhập.
- **Điều kiện trước** — Nút **Sao chép** (`ForkButton`) chỉ hiện khi workflow không thuộc thành viên, chủ sở hữu bật `allowFork` và đó không phải workflow Ad Video.
- **Luồng chính** — Nhấn nút Sao chép, nút đặt `aria-busy` khóa trong lúc chờ, gửi `POST /api/v1/workflows/{id}/fork`, nhận `201 Created` rồi điều hướng tới `/workflows/{id mới}`.
- **Luồng thay thế** — Thành viên có thể mở lại workflow gốc qua liên kết **"Forked from"** ở vùng đầu trang của bản nháp mới.
- **Ngoại lệ** — `403` chủ sở hữu tắt chép (tải lại workflow); `404` không còn khả dụng (ẩn nút, liên kết về `/workflows`); `409` workflow dựng sẵn (ẩn nút); `422` `CANNOT_FORK_OWN` (tải lại workflow), `CANNOT_FORK_CONNECTOR_STEP`, `FORK_REFERENCE_UNRESOLVED` (kèm một dòng cho mỗi bước); lỗi 5xx hoặc mạng giữ nút để thử lại. Mọi thông báo lỗi theo ngôn ngữ `Accept-Language`.
- **Kết quả** — Bản nháp mới thuộc quyền sở hữu của thành viên, giữ bước/biểu mẫu đã sao chép và mang liên kết **"Forked from"** tới workflow gốc.
- **Kiểm thử** — [WF-BF-IT-05](testing.md#wf-bf-it-05) · [WF-BF-IT-06](testing.md#wf-bf-it-06) · [WF-BF-IT-07](testing.md#wf-bf-it-07) · [WF-BF-CT-03](testing.md#wf-bf-ct-03) · [WF-BF-CT-04](testing.md#wf-bf-ct-04)

## Sơ đồ use case

![Use case lưu và sao chép workflow](diagrams/images/use-case.svg)

[Nguồn PlantUML](diagrams/source/use-case.puml)

## Sơ đồ hoạt động

![Activity lưu và sao chép workflow](diagrams/images/activity.svg)

[Nguồn PlantUML](diagrams/source/activity.puml)

## Sơ đồ tuần tự

![Sequence lưu, bỏ lưu và sao chép workflow](diagrams/images/sequence.svg)

[Nguồn PlantUML](diagrams/source/sequence.puml)

## Sơ đồ lớp miền

![Các lớp miền lưu và sao chép workflow](diagrams/images/domain-class.svg)

Sơ đồ mô tả bản ghi lưu `WorkflowBookmark` theo cặp `(userId, workflowId)` và quan hệ sao chép `forkedFromId` cùng cờ `allowFork`, bộ đếm `forkCount` trên `Workflow`. [Nguồn PlantUML](diagrams/source/domain-class.puml)

## Kiểm thử

Danh mục chi tiết các ca kiểm thử nằm tại [testing.md](testing.md).

**Ca tự động tiêu biểu** — [Lưu workflow idempotent](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/WorkflowBookmarkEndpointsIT.java#L45) · [Sao chép workflow thành bản nháp](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/WorkflowForkEndpointsIT.java#L33).
