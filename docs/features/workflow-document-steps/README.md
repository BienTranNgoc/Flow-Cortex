# Bước văn bản, đọc tài liệu và xuất tệp

Tám loại bước chạy ngay trong backend, không gọi nhà cung cấp và miễn phí (`capability_pricing` = `free`, migration `V2026.12.23.100` và `.101`). Lược đồ cấu hình của cả tám đều **đóng**.

| Loại bước | Cấu hình | Đầu ra |
|---|---|---|
| `fixed.text` | `text` (bắt buộc, tối đa 32.000 ký tự) | Đúng văn bản đã nhập, bỏ qua đầu vào |
| `text.validate` | `minLength`, `maxLength`, `required[]`, `forbidden[]`, `pattern`; cần ít nhất một điều kiện | Văn bản đầu vào giữ nguyên khi đạt; không đạt thì bước lỗi và nêu từng điều kiện |
| `save_template` | `key` (bắt buộc) | `{"template","sizeBytes"}`; ghi mục loại `template` vào kho dữ liệu của quy trình cho `load_template` đọc |
| `document.read` | `sheet` (chỉ với XLSX) | `{"fileType","text","truncated"}`; XLSX có thêm `sheet` và `rows` |
| `xlsx.export` | `fileName`, `sheetName` | `{"file","mime","bytes"}` và tệp tải về |
| `docx.export`, `pdf.export` | `fileName`, `title` | Như trên |
| `csv.export` | `fileName` | Như trên |

## UC-WF-DOC-01 — Xử lý văn bản và kiểm tra điều kiện

- **Tác nhân** — Chủ sở hữu quy trình, Thành viên chạy quy trình.
- **Điều kiện trước** — Quy trình chứa bước `fixed.text` hoặc `text.validate` với cấu hình hợp lệ theo lược đồ đóng.
- **Luồng chính** — `fixed.text` trả nguyên văn chuỗi cấu hình `text` (tối đa 32.000 ký tự) bỏ qua đầu vào. `text.validate` kiểm tra văn bản đầu vào (hoặc trường `text` của phản hồi AI) theo các điều kiện `minLength`, `maxLength`, `required[]`, `forbidden[]`, `pattern` (chạy bằng RE2 thời gian tuyến tính) và trả nguyên văn đầu vào khi đạt.
- **Luồng thay thế** — Độ dài đếm theo Unicode code point; so khớp từ hỗ trợ chuỗi tổ hợp tiếng Việt.
- **Ngoại lệ** — Không đạt điều kiện báo lỗi `text_validation_failed` nêu từng điều kiện trên từng dòng; mẫu `pattern` nguy hiểm bị từ chối lúc lưu; vượt 1 giây lúc chạy báo `text_pattern_too_slow`; văn bản quá 200.000 ký tự luôn không đạt.
- **Kết quả** — Luồng dữ liệu văn bản được cố định hoặc sàng lọc an toàn trước các bước tiếp theo.
- **Kiểm thử** — [WF-DOC-UT-01](testing.md#wf-doc-ut-01) · [WF-DOC-CT-01](testing.md#wf-doc-ct-01)

## UC-WF-DOC-02 — Lưu mẫu văn bản vào kho dữ liệu

- **Tác nhân** — Chủ sở hữu quy trình.
- **Điều kiện trước** — Lượt chạy do chính chủ sở hữu quy trình khởi chạy; bước `save_template` có khóa `key`.
- **Luồng chính** — Bước ghi dữ liệu đầu vào thành mục loại `template` vào [Kho dữ liệu](../workflow-data-store/README.md) của quy trình và trả `{"template","sizeBytes"}` để bước `load_template` đọc về sau.
- **Luồng thay thế** — Mẫu mới mặc định tắt quyền đọc của người khác; chủ quy trình bật công tắc trong Kho dữ liệu khi muốn lượt chạy người khác dùng `load_template` đọc được.
- **Ngoại lệ** — Người chạy không phải chủ quy trình bị từ chối với lỗi `save_template_not_owner`.
- **Kết quả** — Mẫu văn bản được lưu bền vững vào kho dữ liệu quy trình.
- **Kiểm thử** — [WF-DOC-UT-02](testing.md#wf-doc-ut-02) · [WF-DOC-IT-01](testing.md#wf-doc-it-01)

## UC-WF-DOC-03 — Tải và đọc tài liệu PDF, DOCX, XLSX

- **Tác nhân** — Chủ sở hữu quy trình, Thành viên chạy quy trình.
- **Điều kiện trước** — Dịch vụ media đang bật; quy trình đặt `document.read` làm bước 1 (`startInput = document`).
- **Luồng chính** — Thành viên chọn tệp PDF, DOCX hoặc XLSX tối đa 20 MB; máy chủ kiểm tra loại, dung lượng và magic bytes trước khi tạo lượt chạy. Bước `document.read` trích xuất văn bản (và `sheet`, `rows` với XLSX) để các bước sau đọc qua `{step:1.text}` hoặc `{step:1.rows}`.
- **Luồng thay thế** — Vượt giới hạn hàng hoặc ký tự vẫn hoàn tất với cờ `truncated = true`.
- **Ngoại lệ** — Tệp sai định dạng/dung lượng bị chặn trước khi tạo lượt chạy; tệp có mật khẩu lỗi `document_encrypted`; `.doc`/`.xls` cũ lỗi `document_old_format`; bản quét không chữ lỗi `document_no_text`; tệp hỏng, zip nở quá mức, kiểu dáng quá lớn hoặc quá 20 giây lỗi `document_unreadable`. Khi media tắt, bước bị ẩn khỏi bảng chọn và không chạy được. Trò chuyện không đính kèm được tài liệu, trợ lý hướng dẫn mở trang quy trình.
- **Kết quả** — Trả `{"fileType","text","truncated"}` (kèm `sheet`, `rows` cho XLSX) an toàn trong ranh giới tài nguyên.
- **Kiểm thử** — [WF-DOC-UT-03](testing.md#wf-doc-ut-03) · [WF-DOC-UT-05](testing.md#wf-doc-ut-05) · [WF-DOC-CT-01](testing.md#wf-doc-ct-01) · [WF-DOC-IT-01](testing.md#wf-doc-it-01)

## UC-WF-DOC-04 — Xuất kết quả ra tệp XLSX, DOCX, PDF, CSV

- **Tác nhân** — Thành viên chạy quy trình.
- **Điều kiện trước** — Dịch vụ media đang bật; bước trước cung cấp văn bản hoặc mảng dữ liệu bảng phù hợp.
- **Luồng chính** — Bước `xlsx.export`, `docx.export`, `pdf.export` hoặc `csv.export` tạo tệp trong backend, lưu vào kho tệp và trả `{"file","mime","bytes"}`; thành viên tải tệp trên trang lượt chạy.
- **Luồng thay thế** — CSV và XLSX nhận mảng hàng hoặc đối tượng có `rows`/`json`; DOCX và PDF nhận văn bản (nhận diện tiêu đề `#`, gạch đầu dòng) hoặc bảng. Ô chữ bắt đầu bằng `=`, `+`, `-`, `@` được vô hiệu hóa công thức (giữ nguyên ô số); PDF nhúng phông Be Vietnam Pro (OFL) hiển thị đủ dấu tiếng Việt.
- **Ngoại lệ** — Đầu vào trống, sai định dạng bảng, vượt giới hạn đoạn/hàng/cột/trang hoặc số vượt 900 chữ số / tổng vượt 2.000.000 chữ số lỗi `export_too_large`; thành viên khác không tải được tệp xuất của lượt chạy.
- **Kết quả** — Tệp kết quả hợp lệ được lưu vào kho tệp và tải về được chỉ bởi chủ lượt chạy.
- **Kiểm thử** — [WF-DOC-UT-04](testing.md#wf-doc-ut-04) · [WF-DOC-CT-01](testing.md#wf-doc-ct-01) · [WF-DOC-IT-01](testing.md#wf-doc-it-01)

## Giới hạn và an toàn

- **Đọc**: 50.000 ký tự văn bản, 200 trang PDF, 20 giây; XLSX tối đa 30 MB sau khi giải nén, 1.000 mục zip, 5.000 hàng, 100 cột, 150.000 ký tự ô và tên trang tính, 2 MB phần kiểu dáng, 1.000 trang tính. Vượt giới hạn hàng hoặc ký tự thì `truncated = true`; vượt giới hạn giải nén, kiểu dáng hoặc thời gian thì lỗi `document_unreadable`.
- **XLSX**: hàng đầu tiên có dữ liệu đặt tên cột; công thức đọc theo giá trị đã lưu; ngày ghi dạng ISO, đúng cả với tệp đếm ngày từ 1904; chuỗi số có số 0 đứng đầu vẫn là chữ.
- **`rows`**: tên cột cắt ở 200 ký tự và cả mảng dừng ở 1.500.000 ký tự (khi bị cắt thì `truncated = true`).
- **Mẫu so khớp RE2**: `text.validate` chạy thời gian tuyến tính, không quay lui; khi lưu từ chối nhìn trước/nhìn sau, tham chiếu ngược, lặp chiếm giữ, nhóm nguyên tử và mẫu nhân quá 10.000 trạng thái; dừng sau 1 giây với `text_pattern_too_slow`.
- **Số trong bảng xuất**: dài quá 900 chữ số hoặc cộng lại quá 2.000.000 chữ số báo `export_too_large` (quy tắc 900 chữ số dùng chung với kho dữ liệu).
- **CSV / XLSX / DOCX / PDF**: CSV thêm dấu nháy đơn và XLSX dùng quote prefix cho ô chữ bắt đầu bằng `=`, `+`, `-`, `@`; DOCX/PDF nhận tối đa 10.000 đoạn hoặc bảng tối đa 2.000 hàng × 20 cột; PDF tối đa 200 trang, ký tự ngoài phông Be Vietnam Pro thay bằng `?`.
- **Phụ thuộc kho tệp**: `document.read` và bốn bước xuất cần kho tệp nên ẩn khi media tắt.

## Sơ đồ use case

![Use case bước văn bản, đọc tài liệu và xuất tệp](diagrams/images/use-case.svg)

[Nguồn PlantUML](diagrams/source/use-case.puml)

## Sơ đồ hoạt động

![Activity đọc tài liệu, kiểm tra văn bản và xuất tệp](diagrams/images/activity.svg)

[Nguồn PlantUML](diagrams/source/activity.puml)

## Sơ đồ tuần tự

![Sequence tải tài liệu, chạy bước đọc/kiểm tra/lưu mẫu và xuất tệp](diagrams/images/sequence.svg)

[Nguồn PlantUML](diagrams/source/sequence.puml)

## Sơ đồ lớp miền

Không áp dụng sơ đồ lớp miền riêng: cả tám loại bước (`fixed.text`, `text.validate`, `save_template`, `document.read`, `xlsx.export`, `docx.export`, `pdf.export`, `csv.export`) đều là các `StepExecutor` chạy nội tuyến trong backend, không sinh thực thể miền hay bảng dữ liệu mới mà chỉ tái sử dụng kho tệp `MediaJobs` và kho dữ liệu `WorkflowDataStore`.

## Kiểm thử

Danh mục chi tiết các ca kiểm thử nằm tại [testing.md](testing.md).

**Ca tự động tiêu biểu** — [Văn bản đạt mọi điều kiện được trả nguyên vẹn](../../../backend/modules/workflow/src/test/java/com/flowcortex/workflow/application/TextStepExecutorsTest.java#L50) · [Chạy thật qua HTTP và kho tệp](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/DocumentStepsIT.java).
