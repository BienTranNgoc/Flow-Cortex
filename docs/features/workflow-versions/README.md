# Phiên bản workflow

Chủ sở hữu lưu, tạo sửa nóng, đổi ghi chú, khôi phục bản nháp, chọn phiên bản phát hành và so sánh các phiên bản của workflow. Thành viên khác xem được workflow thì ghim một phiên bản đã phát hành để chạy ổn định. Giao diện dùng các API dưới `/api/v1/workflows/{id}/versions`, `/diff`, `/hotfix`, `/published-version` và `/pin`.

Bảng điều khiển là thành phần `VersionsPanel` trong `frontend/src/features/workflow/versions/`. Vị trí gắn vào trang chi tiết workflow (`VersionsSlot` sau biểu mẫu bắt đầu) được gắn qua `WorkflowAfterStart`.

## UC-WF-VER-01 — Xem danh sách phiên bản

- **Tác nhân** — Chủ sở hữu workflow, Thành viên khác xem được workflow (trừ workflow Ad Video).
- **Điều kiện trước** — Người gọi đã đăng nhập và có quyền xem workflow.
- **Luồng chính** — Mở bảng **Versions**. Giao diện gửi `GET /versions?limit=50`, hiển thị phiên bản mới nhất trước với số phiên bản, ghi chú, nhãn nguồn (`manual`, `publish`, `rollback`, `hotfix`), thời điểm phát hành và dấu phiên bản đang phát hành. Khi `nextBeforeVersion` khác `null`, nút **Load more** gửi `beforeVersion` bằng con trỏ đó và nối thêm hàng.
- **Luồng thay thế** — Đang tải hiện khung chờ; danh sách rỗng hiện trạng thái rỗng; người không sở hữu chỉ thấy phiên bản đã phát hành (`releasedAt != null`).
- **Ngoại lệ** — `limit` bằng `0` hoặc vượt `100` trả `400`; lỗi 5xx hiện khối lỗi có nút **Retry**; `404` hiện khối lỗi không có **Retry** và liên kết về `/workflows`.
- **Kết quả** — Người gọi xem được lịch sử phiên bản theo đúng phạm vi quyền.
- **Kiểm thử** — [WF-VER-IT-02](testing.md#wf-ver-it-02) · [WF-VER-IT-03](testing.md#wf-ver-it-03) · [WF-VER-CT-01](testing.md#wf-ver-ct-01) · [WF-VER-CT-08](testing.md#wf-ver-ct-08)

## UC-WF-VER-02 — Lưu phiên bản mới

- **Tác nhân** — Chủ sở hữu workflow.
- **Điều kiện trước** — Workflow không phải workflow dựng sẵn (Ad Video) và người gọi là chủ sở hữu.
- **Luồng chính** — Chủ sở hữu chọn **Save version**, nhập ghi chú tối đa 200 ký tự và gửi `POST /versions`. Backend khóa workflow, chụp ảnh định nghĩa hiện tại và ghi phiên bản mới có `source = MANUAL`.
- **Luồng thay thế** — Bản nháp không đổi so với bản gần nhất trả `200 OK` với `deduplicated: true`: giao diện hiển thị `"Nothing changed since the last version."` và không thêm hàng mới.
- **Ngoại lệ** — Ghi chú vượt 200 ký tự bị bộ đếm khóa nút gửi ở giao diện hoặc trả `400 errors.changelog`; mất quyền sở hữu trả `403`; workflow dựng sẵn trả `409`.
- **Kết quả** — Phiên bản mới được lưu bất biến và đánh dấu workflow cùng danh sách phiên bản cần làm mới.
- **Kiểm thử** — [WF-VER-IT-01](testing.md#wf-ver-it-01) · [WF-VER-IT-06](testing.md#wf-ver-it-06) · [WF-VER-CT-02](testing.md#wf-ver-ct-02) · [WF-VER-CT-05](testing.md#wf-ver-ct-05)

## UC-WF-VER-03 — So sánh hai phiên bản

- **Tác nhân** — Chủ sở hữu workflow, Thành viên khác xem được workflow.
- **Điều kiện trước** — Người gọi có quyền xem workflow.
- **Luồng chính** — Chọn **Compare versions** để mở hộp thoại có hai ô chọn (`source`, `target`). Mỗi ô có số phiên bản và `published`; riêng chủ sở hữu có thêm `draft`. Chọn **Show differences** gửi đúng một yêu cầu `GET /diff?source=…&target=…` và hiển thị danh sách bước thêm, bớt, đổi trong vùng cuộn có `tabindex="0"` và tên truy cập.
- **Luồng thay thế** — Người không sở hữu nhận `skeleton: true`: chỉ thấy tên và loại bước kèm thông báo nội dung cấu hình bị ẩn.
- **Ngoại lệ** — Người không sở hữu yêu cầu `draft` trả `403 draftOwnerOnly` (bỏ lựa chọn `draft`); tham chiếu sai định dạng trả `400`; chưa có phiên bản phát hành trả `404 noneYet`; không thấy workflow trả `404`.
- **Kết quả** — Hiển thị khác biệt về tên, bước và biểu mẫu đầu vào giữa hai mốc.
- **Kiểm thử** — [WF-VER-IT-03](testing.md#wf-ver-it-03) · [WF-VER-IT-08](testing.md#wf-ver-it-08) · [WF-VER-CT-04](testing.md#wf-ver-ct-04)

## UC-WF-VER-04 — Ghim và bỏ ghim phiên bản

- **Tác nhân** — Thành viên không sở hữu workflow.
- **Điều kiện trước** — Thành viên xem được workflow và workflow có ít nhất một phiên bản đã phát hành.
- **Luồng chính** — Chọn **Pin** trên một phiên bản đã phát hành, nhập lý do tùy chọn (tối đa 200 ký tự) và gửi `POST /pin` với `version` và `reason`. Backend upsert bản ghi `WorkflowVersionPin`. Khi đã ghim, biểu ngữ `"You run version N"` hiện kèm nút **Unpin** gửi `DELETE /pin` (trả `204`) để bỏ ghim.
- **Luồng thay thế** — Thành viên ghim sang phiên bản khác cập nhật lại bản ghi ghim hiện có.
- **Ngoại lệ** — Chủ sở hữu tự ghim hoặc ghim phiên bản chưa phát hành trả `422 errors.version`; giao diện thông báo chủ sở hữu luôn chạy bản nháp và ẩn nút ghim.
- **Kết quả** — Các lượt chạy của thành viên này dùng đúng phiên bản đã ghim cho tới khi bỏ ghim.
- **Kiểm thử** — [WF-VER-IT-03](testing.md#wf-ver-it-03) · [WF-VER-IT-07](testing.md#wf-ver-it-07) · [WF-VER-CT-04](testing.md#wf-ver-ct-04)

## UC-WF-VER-05 — Tạo phiên bản sửa nóng

- **Tác nhân** — Chủ sở hữu workflow.
- **Điều kiện trước** — Người gọi là chủ sở hữu workflow tùy chỉnh.
- **Luồng chính** — Chọn **Hotfix**, nhập ghi chú tối đa 200 ký tự và gửi `POST /hotfix`. Backend khóa workflow và ghi phiên bản mới có `source = HOTFIX`.
- **Luồng thay thế** — Bản nháp trùng phiên bản gần nhất trả `200` với `deduplicated: true`.
- **Ngoại lệ** — `400 errors.note` khi ghi chú không hợp lệ; `403` nếu mất quyền sở hữu; `404` nếu không thấy workflow; `409` với workflow dựng sẵn.
- **Kết quả** — Phiên bản sửa nóng được tạo và xuất hiện trên đầu danh sách.
- **Kiểm thử** — [WF-VER-IT-04](testing.md#wf-ver-it-04) · [WF-VER-IT-05](testing.md#wf-ver-it-05) · [WF-VER-CT-02](testing.md#wf-ver-ct-02)

## UC-WF-VER-06 — Đổi ghi chú phiên bản

- **Tác nhân** — Chủ sở hữu workflow.
- **Điều kiện trước** — Phiên bản tồn tại và có nguồn `manual` hoặc `hotfix`.
- **Luồng chính** — Chọn **Rename** trên hàng hợp lệ, nhập ghi chú mới tối đa 200 ký tự và gửi `PATCH /versions/{n}`. Backend cập nhật `changelog` của phiên bản.
- **Luồng thay thế** — Gửi ghi chú rỗng xóa ghi chú về `null`.
- **Ngoại lệ** — Phiên bản có nguồn `publish` hoặc `rollback` trả `422 errors.source` theo ngôn ngữ người gọi; phiên bản không còn trả `404`; thiếu quyền trả `403`; workflow dựng sẵn trả `409`.
- **Kết quả** — Ghi chú phiên bản được cập nhật trong danh sách.
- **Kiểm thử** — [WF-VER-IT-04](testing.md#wf-ver-it-04) · [WF-VER-IT-05](testing.md#wf-ver-it-05) · [WF-VER-IT-06](testing.md#wf-ver-it-06) · [WF-VER-CT-02](testing.md#wf-ver-ct-02)

## UC-WF-VER-07 — Khôi phục bản nháp từ phiên bản

- **Tác nhân** — Chủ sở hữu workflow.
- **Điều kiện trước** — Phiên bản đích thuộc workflow và hợp lệ với quy tắc định nghĩa hiện hành.
- **Luồng chính** — Chọn **Roll back**, xác nhận trong hộp thoại cảnh báo ghi đè bản nháp, giao diện gửi `POST /versions/{n}/rollback`. Backend kiểm tra định nghĩa khôi phục (`validateDefinition`), ghi đè tên, danh sách bước và biểu mẫu đầu vào của bản nháp, rồi ghi thêm phiên bản mới có `source = ROLLBACK` và `restoredFromVersion = n`.
- **Luồng thay thế** — Hủy hoặc nhấn `Escape` ở hộp thoại xác nhận không gửi yêu cầu và trả tiêu điểm về nút **Roll back**. Nếu bản nháp đã trùng phiên bản đích, backend trả `deduplicated: true` và giao diện báo `"The draft already matched this version."`.
- **Ngoại lệ** — Phiên bản không thuộc workflow trả `422 errors.version`; định nghĩa trong snapshot vi phạm lược đồ tham số hiện tại bị từ chối; thiếu quyền trả `403`; workflow dựng sẵn trả `409`.
- **Kết quả** — Bản nháp được khôi phục về trạng thái của phiên bản đích kèm một mục lịch sử khôi phục.
- **Kiểm thử** — [WF-VER-IT-04](testing.md#wf-ver-it-04) · [WF-VER-IT-05](testing.md#wf-ver-it-05) · [WF-VER-CT-03](testing.md#wf-ver-ct-03)

## UC-WF-VER-08 — Đặt phiên bản phát hành

- **Tác nhân** — Chủ sở hữu workflow.
- **Điều kiện trước** — Phiên bản đích tồn tại trong workflow.
- **Luồng chính** — Chọn **Set as published** gửi `PATCH /published-version` với `versionId`. Backend chuyển con trỏ `publishedVersionId` của workflow sang phiên bản đích và đặt `releasedAt` nếu phiên bản chưa từng phát hành.
- **Luồng thay thế** — Nếu phiên bản đã từng phát hành trước đó, thời điểm `releasedAt` ban đầu được giữ nguyên.
- **Ngoại lệ** — `versionId` rỗng hoặc không thuộc workflow trả `422 errors.versionId`; thiếu quyền trả `403`; không thấy workflow trả `404`; workflow dựng sẵn trả `409`.
- **Kết quả** — Thành viên khác thấy và chạy được phiên bản vừa chọn; danh sách phiên bản đánh dấu bản đang phát hành mới.
- **Kiểm thử** — [WF-VER-IT-04](testing.md#wf-ver-it-04) · [WF-VER-IT-05](testing.md#wf-ver-it-05) · [WF-VER-CT-02](testing.md#wf-ver-ct-02)

## Quy tắc xử lý lỗi trên giao diện

- `403` chủ sở hữu đã đổi: tải lại workflow, ẩn các nút ghi.
- `409` workflow dựng sẵn: gỡ bảng phiên bản.
- `404` phiên bản không còn: tải lại danh sách.
- `422` theo trường `errors.source`, `errors.version`, `errors.versionId`; `400` theo `errors.changelog` hoặc `errors.note` hiển thị ngay dưới ô nhập.
- Bảng ánh xạ đầy đủ S2-1 đến S2-14 nằm tại [errorMap.ts](../../../frontend/src/features/workflow/versions/errorMap.ts).

## Sơ đồ use case

![Use case phiên bản workflow](diagrams/images/use-case.svg)

[Nguồn PlantUML](diagrams/source/use-case.puml)

## Sơ đồ hoạt động

![Activity phiên bản workflow](diagrams/images/activity.svg)

[Nguồn PlantUML](diagrams/source/activity.puml)

## Sơ đồ tuần tự

![Sequence phiên bản workflow](diagrams/images/sequence.svg)

[Nguồn PlantUML](diagrams/source/sequence.puml)

## Sơ đồ lớp miền

![Các lớp miền phiên bản workflow](diagrams/images/domain-class.svg)

Sơ đồ mô tả quan hệ giữa `Workflow`, các bước bản nháp `WorkflowStep`, ảnh chụp bất biến `WorkflowVersion` (kèm `WorkflowVersionSource` và con trỏ `publishedVersionId`), cùng lựa chọn ghim `WorkflowVersionPin` của từng thành viên. [Nguồn PlantUML](diagrams/source/domain-class.puml)

## Kiểm thử

Danh mục chi tiết các ca kiểm thử nằm tại [testing.md](testing.md).

**Ca tự động tiêu biểu** — [Lưu trùng lặp trả deduplicated](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/WorkflowVersionEndpointsIT.java#L44) · [Thành viên khác đọc khung và ghim phiên bản](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/WorkflowVersionEndpointsIT.java#L74).
