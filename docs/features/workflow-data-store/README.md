# Kho dữ liệu của quy trình

Mỗi quy trình có một kho khóa và giá trị giữ lại giữa các lần chạy. Chủ quy trình xem và sửa kho ở trang chi tiết; bước đọc một mục bằng tham chiếu `{data:KHÓA}` và ghi một mục bằng bước `data_store.set`. Không có cờ riêng. Quy trình Ad Video dựng sẵn không có kho.

## UC-WF-DS-01 — Quản lý mục

- **Tác nhân** — Chủ sở hữu quy trình.
- **Điều kiện trước** — Chủ sở hữu đã đăng nhập và mở trang chi tiết quy trình tùy chỉnh.
- **Luồng chính** — Mở bảng **Kho dữ liệu** (API trả toàn bộ danh sách tối đa 100 mục, tìm kiếm ngay trên danh sách) để thêm, sửa hoặc xóa mục (xóa luôn yêu cầu xác nhận). Loại **Văn bản** giữ nguyên nội dung đã gõ; loại **JSON** và **Mẫu** phải là JSON hợp lệ (số dài gửi bằng `valueText` để không mất chữ số). Mỗi lần lưu hoặc xóa gửi kèm `expectedUpdatedAt` (là `null` khi thêm mới).
- **Luồng thay thế** — Chủ quy trình có thể bật/tắt công tắc **Lần chạy của người khác được đọc mục này** (`readable_by_runners`, mặc định tắt). Lời gọi API không gửi `expectedUpdatedAt` vẫn ghi đè trực tiếp.
- **Ngoại lệ** — Người không phải chủ quy trình bị chặn gọi API quản lý kho. Mục đã bị sửa ở tab khác hoặc bởi bước chạy trả `409 DATA_STORE_CONFLICT` và không ghi gì; giao diện giữ nguyên nội dung đang gõ và mời bấm **Tải bản hiện tại**. Vượt 100 khóa, khóa sai định dạng hoặc giá trị quá 512 KB bị từ chối.
- **Kết quả** — Mục được lưu nguyên vẹn vào `workflow_data_store` với kích thước và thời điểm cập nhật chính xác.
- **Kiểm thử** — [WF-DS-IT-03](testing.md#wf-ds-it-03) · [WF-DS-IT-04](testing.md#wf-ds-it-04) · [WF-DS-CT-01](testing.md#wf-ds-ct-01)

## UC-WF-DS-02 — Bước đọc một mục

- **Tác nhân** — Chủ sở hữu quy trình, Người chạy khác chủ.
- **Điều kiện trước** — Quy trình có bước tham chiếu `{data:KHÓA}` hoặc bước `load_template`.
- **Luồng chính** — Trong trình soạn, ô **Tham chiếu đầu vào** gợi ý các khóa sau các bước đứng trước, kể cả ở bước 1. Lúc chạy, hệ thống đọc nguyên vẹn mục: chuỗi thành văn bản, giá trị khác thành JSON gọn.
- **Luồng thay thế** — Khóa chưa có không chặn lưu hay chạy: bảng **Sẵn sàng chạy** hiện cảnh báo (`warnings` của `GET /readiness`) và bản xem trước nhập tệp hiện lưu ý `data_store_key_missing`; khóa do bước đứng trước ghi được coi là đã có. Người chạy khác chủ chỉ đọc được mục đã bật `readable_by_runners` (và các mục `template` cũ có từ trước khi có công tắc).
- **Ngoại lệ** — Lúc chạy, khóa không có hoặc chưa bật `readable_by_runners` đối với người chạy khác chủ đều làm bước lỗi cùng một mã `data_store_key_not_found` (nêu tên khóa), tránh dò khóa riêng tư. Lượt chạy đã đọc mục đang tắt không ghim được làm kết quả mẫu (`422`).
- **Kết quả** — Bước nhận đúng giá trị của mục trong phạm vi quyền đọc cho phép.
- **Kiểm thử** — [WF-DS-UT-01](testing.md#wf-ds-ut-01) · [WF-DS-UT-03](testing.md#wf-ds-ut-03) · [WF-DS-UT-04](testing.md#wf-ds-ut-04) · [WF-DS-CT-02](testing.md#wf-ds-ct-02) · [WF-DS-IT-01](testing.md#wf-ds-it-01) · [WF-DS-IT-05](testing.md#wf-ds-it-05) · [WF-DS-IT-06](testing.md#wf-ds-it-06) · [WF-DS-IT-07](testing.md#wf-ds-it-07)

## UC-WF-DS-03 — Bước ghi một mục

- **Tác nhân** — Chủ sở hữu quy trình (người chạy lượt chạy).
- **Điều kiện trước** — Quy trình chứa bước `data_store.set` (miễn phí) có cấu hình `key` và tùy chọn `text` (tối đa 32.000 ký tự).
- **Luồng chính** — Khi bước `data_store.set` chạy, hệ thống xác minh người chạy là chủ quy trình, lấy giá trị từ `text` (hoặc đầu vào của bước nếu không có `text`), xác định loại `json` cho đối tượng/danh sách JSON và `text` cho phần còn lại, khóa dòng quy trình, ghi cả giá trị (giữ nguyên công tắc `readable_by_runners` hiện có) và trả đầu ra `{key, dataType, sizeBytes}`.
- **Luồng thay thế** — Nhiều lượt chạy ghi cùng khóa xếp hàng tuần tự theo khóa dòng quy trình: lần ghi sau thắng, không có giá trị nửa vời.
- **Ngoại lệ** — Người chạy không phải chủ quy trình lỗi `data_store_set_not_owner` (kể cả với mục đang bật đọc); thiếu giá trị hoặc vượt giới hạn lỗi `data_store_set_invalid` kèm lý do.
- **Kết quả** — Mục kho dữ liệu được tạo mới hoặc cập nhật trọn vẹn và sẵn sàng cho các bước sau hoặc lượt chạy kế tiếp đọc.
- **Kiểm thử** — [WF-DS-UT-02](testing.md#wf-ds-ut-02) · [WF-DS-CT-03](testing.md#wf-ds-ct-03) · [WF-DS-IT-02](testing.md#wf-ds-it-02)

## Quy tắc quyền dữ liệu và giới hạn

- **Dữ liệu của ai** — Kho thuộc về quy trình; chỉ chủ quy trình gọi được API và thấy bảng kho. Lần chạy do người khác bắt đầu chỉ đọc được mục đã bật `readable_by_runners` (mặc định tắt) và không bao giờ ghi được (áp dụng cho cả `{data:KHÓA}` và `load_template`). Mục chưa bật và mục không tồn tại báo cùng một lỗi.
- **Sao chép, xuất/nhập và văn bản bước ghi** — Bản sao, tệp xuất và quy trình tạo từ tệp chỉ mang theo mục đã bật (ở bản mới bắt đầu ở trạng thái tắt để chủ mới tự quyết định). Văn bản viết trong `config.text` của `data_store.set` là một phần định nghĩa bước nên đi theo bản sao và tệp xuất kể cả khi mục đang tắt; trình soạn ghi rõ điều này cạnh ô nhập.
- **Kết quả mẫu** — Lần chạy đã đọc mục đang tắt không ghim được làm kết quả mẫu công khai (`422`), tính cả mục đọc trong quy trình con ở mọi cấp và trong bước dùng lại (`run_step.reused_from_step_id`). Bật mục thì ghim được; tắt lại hoặc xóa mục thì kết quả mẫu tự ẩn. Mục chỉ ghi mà không đọc thì không tính. Mục loại `template` có từ trước khi có công tắc được bật sẵn.
- **Giới hạn** — Tối đa **100 khóa** mỗi quy trình; mỗi giá trị tối đa **512 KB** ở dạng JSON gọn; khóa 1–100 ký tự `A-Z a-z 0-9 . _ -`; loại 1–32 ký tự thường.

## Sơ đồ use case

![Use case kho dữ liệu của quy trình](diagrams/images/use-case.svg)

[Nguồn PlantUML](diagrams/source/use-case.puml)

## Sơ đồ hoạt động

![Activity đọc và ghi kho dữ liệu của quy trình](diagrams/images/activity.svg)

[Nguồn PlantUML](diagrams/source/activity.puml)

## Sơ đồ tuần tự

![Sequence quản lý mục và thực thi bước data_store.set](diagrams/images/sequence.svg)

[Nguồn PlantUML](diagrams/source/sequence.puml)

## Sơ đồ lớp miền

![Các lớp miền kho dữ liệu của quy trình](diagrams/images/domain-class.svg)

Sơ đồ mô tả quan hệ thành phần giữa `Workflow`, tối đa 100 mục `WorkflowDataEntry` và tham chiếu đọc/ghi từ `WorkflowStep`. [Nguồn PlantUML](diagrams/source/domain-class.puml)

## Kiểm thử

Danh mục chi tiết các ca kiểm thử nằm tại [testing.md](testing.md).

**Ca tự động tiêu biểu** — [Người khác không thể phân biệt khóa riêng tư với khóa không tồn tại](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/WorkflowDataStoreRunIT.java#L45).
