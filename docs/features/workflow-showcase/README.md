# Ảnh bìa và kết quả mẫu của quy trình

Chủ sở hữu chọn một ảnh trong Kho làm ảnh bìa và ghim một lần chạy đã hoàn thành làm kết quả mẫu. Cả hai hiện trên thẻ ở trang Khám phá, trang Quy trình, mục quy trình tương tự và trên trang chi tiết. Không có cờ riêng: chỉ người đã đăng nhập và xem được quy trình mới thấy.

## UC-WF-SC-01 — Chọn ảnh bìa

- **Tác nhân** — Chủ sở hữu quy trình.
- **Điều kiện trước** — Chủ sở hữu đã đăng nhập và có ảnh hợp lệ trong Kho của mình.
- **Luồng chính** — Ở trang chi tiết, nhấn **Chọn ảnh bìa**, tìm và chọn một ảnh trong Kho để gán cho quy trình. Có thể đổi sang ảnh khác hoặc gỡ ảnh bìa.
- **Luồng thay thế** — Ảnh bìa đang dùng tự biến mất khi ảnh gốc vào Thùng rác và tự hiện lại khi ảnh được khôi phục.
- **Ngoại lệ** — Ảnh không thuộc Kho của chủ sở hữu, đã vào Thùng rác hoặc mất tệp trả `404`; người không phải chủ sở hữu bị từ chối.
- **Kết quả** — Quy trình lưu `coverAssetId` và hiển thị ảnh bìa trên thẻ cùng trang chi tiết.
- **Kiểm thử** — [WF-SC-IT-01](testing.md#wf-sc-it-01) · [WF-SC-IT-03](testing.md#wf-sc-it-03) · [WF-SC-CT-01](testing.md#wf-sc-ct-01)

## UC-WF-SC-02 — Ghim kết quả mẫu

- **Tác nhân** — Chủ sở hữu quy trình.
- **Điều kiện trước** — Lượt chạy thuộc quyền sở hữu của chủ quy trình, thuộc đúng quy trình này và đã ở trạng thái hoàn thành (`completed`).
- **Luồng chính** — Mở một lần chạy đã hoàn thành, nhấn **Dùng làm kết quả mẫu**. Hệ thống trả bản xem trước đúng nội dung người khác sẽ thấy kèm mã băm (`contentHash`); chủ sở hữu kiểm tra rồi xác nhận ghim kèm mã băm đó. Ghim lần khác sẽ thay thế lần cũ.
- **Luồng thay thế** — Nếu kết quả đã đổi giữa lúc xem trước và lúc xác nhận, API trả `409` và hộp thoại hiện bản xem trước mới để xác nhận lại. Nếu kết quả bị sửa sau khi đã ghim, kết quả mẫu tự ẩn cho đến khi chủ sở hữu xác nhận lại. Xóa lượt chạy thì kết quả mẫu tự biến mất.
- **Ngoại lệ** — Không phải lần chạy của mình hoặc không thuộc quy trình này trả `404`; chưa hoàn thành trả `409`; bước cuối không có gì hiện được, là tệp tải lên, lặp lại đầu vào hoặc đã đọc mục kho dữ liệu riêng tư trả `422`.
- **Kết quả** — Lưu `sampleRunId` và `sampleContentHash` để hiển thị kết quả mẫu an toàn cho người xem.
- **Kiểm thử** — [WF-SC-UT-01](testing.md#wf-sc-ut-01) · [WF-SC-IT-02](testing.md#wf-sc-it-02) · [WF-SC-IT-03](testing.md#wf-sc-it-03) · [WF-SC-IT-04](testing.md#wf-sc-it-04) · [WF-SC-CT-01](testing.md#wf-sc-ct-01)

## UC-WF-SC-03 — Xem ảnh bìa và kết quả mẫu

- **Tác nhân** — Thành viên xem được quy trình.
- **Điều kiện trước** — Thành viên đã đăng nhập và có quyền xem quy trình.
- **Luồng chính** — Thẻ hiển thị ảnh bìa; nếu không có thì dùng ảnh của kết quả mẫu, sau đó là hình minh họa có sẵn. Trang chi tiết hiển thị đầy đủ kết quả mẫu.
- **Luồng thay thế** — Mã tài sản (`coverAssetId`) và mã lượt chạy (`sampleRunId`) chỉ trả cho chủ sở hữu; người xem khác chỉ nhận liên kết ký sẵn và nội dung hiển thị.
- **Ngoại lệ** — Trang `/w/{khóa}` dành cho người chưa đăng nhập không hiện ảnh bìa và kết quả mẫu; bản sao (`fork`), tệp xuất và bản chụp phiên bản không mang theo hai mục này.
- **Kết quả** — Người xem đánh giá được đầu ra mẫu của quy trình mà không làm lộ dữ liệu đầu vào hay định danh nội bộ.
- **Kiểm thử** — [WF-SC-IT-01](testing.md#wf-sc-it-01) · [WF-SC-IT-02](testing.md#wf-sc-it-02) · [WF-SC-CT-01](testing.md#wf-sc-ct-01)

## Quy tắc an toàn khi ghim và hiển thị kết quả mẫu

- **Sự đồng ý bằng mã băm** — Yêu cầu ghim bắt buộc mang mã băm của bản xem trước (`contentHash`). Kết quả đã đổi trả `409` kèm bản mới; sau khi ghim, mọi thay đổi làm lệch mã băm sẽ tự ẩn kết quả mẫu.
- **Tệp** — Từ chối bước nhận tệp tải lên (`ingest_image`, `ingest_video`) và mọi tệp có nội dung giống hệt một tệp đầu vào của lần chạy. Không so sánh được tệp thì cũng từ chối.
- **Văn bản** — Từ chối khi kết quả trùng toàn bộ đầu vào, hoặc chứa một giá trị đầu vào từ 12 ký tự trở lên. Với lần chạy có biểu mẫu, so sánh riêng từng câu trả lời kể cả tên tệp. Trước khi so sánh, máy chủ giải mã chuỗi JSON, chuẩn hóa Unicode, gộp khoảng trắng và bỏ phân biệt hoa thường. Lớp này không nhận ra nội dung được viết lại, dịch hoặc nằm trong tệp, nên việc xem trước vẫn là lớp bảo vệ chính.
- **Kho dữ liệu** — Từ chối (và tự ẩn khi đang hiện) nếu lần chạy đã đọc một mục của [kho dữ liệu](../workflow-data-store/README.md) chưa mở cho người khác, trực tiếp, qua quy trình được gọi hoặc trong bước dùng lại từ lần chạy trước, không xét nội dung kết quả.

## Sơ đồ use case

![Use case ảnh bìa và kết quả mẫu](diagrams/images/use-case.svg)

[Nguồn PlantUML](diagrams/source/use-case.puml)

## Sơ đồ hoạt động

![Activity ghim kết quả mẫu](diagrams/images/activity-pin-sample.svg)

[Nguồn PlantUML](diagrams/source/activity-pin-sample.puml)

## Sơ đồ tuần tự

![Sequence chọn ảnh bìa, ghim và xem kết quả mẫu](diagrams/images/sequence.svg)

[Nguồn PlantUML](diagrams/source/sequence.puml)

## Sơ đồ lớp miền

Không áp dụng sơ đồ lớp miền riêng: ảnh bìa và kết quả mẫu không tạo thực thể miền độc lập mà chỉ lưu ba cột tham chiếu (`cover_asset_id`, `sample_run_id`, `sample_content_hash`) trên bảng `workflow`, đọc qua projection `WorkflowShowcaseStore.ShowcaseRow` và kiểm tra bằng dịch vụ `WorkflowShowcases`.

## Kiểm thử

Danh mục chi tiết các ca kiểm thử nằm tại [testing.md](testing.md).

**Ca tự động tiêu biểu** — [Mẫu chỉ hiện kết quả và biến mất khi lượt chạy bị xóa](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/WorkflowShowcaseIT.java#L72).
