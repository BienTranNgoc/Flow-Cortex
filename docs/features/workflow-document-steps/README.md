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

## UC — Đọc tài liệu rồi xuất kết quả

1. Chủ quy trình đặt `document.read` làm bước 1. Trang chi tiết hiện ô chọn tài liệu (`startInput` = `document`).
2. Thành viên chọn tệp PDF, DOCX hoặc XLSX tối đa 20 MB. Máy chủ kiểm tra loại, dung lượng và các byte đầu của tệp trước khi tạo lượt chạy.
3. Bước đọc trả văn bản. Bước sau đọc `{step:1.text}`, hoặc `{step:1.rows}` khi cần bảng.
4. Bước xuất ghi tệp vào kho; thành viên bấm tải ở trang lượt chạy.

```mermaid
flowchart TD
    A[Chọn tệp] --> B{Đúng loại, dung lượng, nội dung?}
    B -- Không --> R[Từ chối, không tạo lượt chạy]
    B -- Có --> C[document.read]
    C -- Có mật khẩu, hỏng, không có chữ --> E[Bước lỗi, câu báo rõ lý do]
    C -- Đọc được --> D[Các bước xử lý]
    D --> F[Bước xuất]
    F -- Không phải bảng, trống, quá lớn --> E
    F -- Xong --> G[Tải tệp]
```

## Giới hạn và an toàn

- **Đọc**: 50.000 ký tự văn bản, 200 trang PDF, 20 giây; XLSX tối đa 30 MB sau khi giải nén, 1.000 mục zip, 5.000 hàng, 100 cột, 150.000 ký tự ô và tên trang tính, 2 MB phần kiểu dáng, 1.000 trang tính. Vượt giới hạn hàng hoặc ký tự thì `truncated` = `true`; vượt giới hạn giải nén, kiểu dáng hoặc thời gian thì lỗi `document_unreadable`.
- **XLSX**: hàng đầu tiên có dữ liệu đặt tên cột; công thức đọc theo giá trị đã lưu; ngày ghi dạng ISO, đúng cả với tệp đếm ngày từ 1904; chuỗi số có số 0 đứng đầu vẫn là chữ.
- **`rows`** lặp lại tên cột ở mỗi hàng, nên tên cột bị cắt ở 200 ký tự và cả mảng dừng ở 1.500.000 ký tự; bị cắt thì `truncated` = `true`.
- **Tệp có mật khẩu** lỗi `document_encrypted`, tệp `.doc` hoặc `.xls` cũ lỗi `document_old_format`, bản quét không có chữ lỗi `document_no_text`.
- **Mẫu so khớp** của `text.validate` chạy bằng RE2 (thời gian tuyến tính, không quay lui). Khi lưu, bước từ chối nhìn trước/nhìn sau, tham chiếu ngược, lặp chiếm giữ, nhóm nguyên tử và mẫu có số lần lặp nhân lên quá 10.000 trạng thái. Lúc chạy vẫn dừng sau 1 giây với lỗi `text_pattern_too_slow`. Văn bản quá 200.000 ký tự luôn không đạt vì quá dài và không được tìm tiếp.
- **Số trong bảng xuất** dài quá 900 chữ số khi viết đầy đủ (`1e999999999`), hoặc cộng lại quá 2.000.000 chữ số, lỗi `export_too_large`; quy tắc 900 chữ số dùng chung với kho dữ liệu.
- **Lưu mẫu** chỉ chạy được trong lượt chạy của chủ quy trình; người khác nhận `save_template_not_owner`. Mẫu mới chưa cho người khác đọc: chủ quy trình bật ở [Kho dữ liệu](../workflow-data-store/README.md) thì `load_template` trong lượt chạy của họ mới đọc được.
- **CSV và XLSX** nhận mảng các hàng (`[{"cột": giá trị}]`), hoặc đối tượng có `rows` hay `json` chứa mảng đó. Ô chữ bắt đầu bằng `=`, `+`, `-`, `@` được vô hiệu hóa: thêm dấu nháy đơn trong CSV, kiểu "quote prefix" trong XLSX. Ô số giữ nguyên là số.
- **DOCX và PDF** nhận văn bản (nhận diện tiêu đề `#` và gạch đầu dòng) tối đa 10.000 đoạn, hoặc bảng tối đa 2.000 hàng và 20 cột. PDF tối đa 200 trang, nhúng phông Be Vietnam Pro (giấy phép OFL) nên hiện đủ dấu tiếng Việt; ký tự phông không có được thay bằng `?`.
- `document.read` và bốn bước xuất cần kho tệp, nên không chạy được khi media tắt; bảng chọn bước ẩn chúng khi đó.
- **Trò chuyện** không đính kèm được tài liệu: trợ lý báo thành viên chạy quy trình bắt đầu bằng `document.read` từ trang của quy trình.

## Bảng ca kiểm thử

| Ca | Phương thức kiểm thử |
|---|---|
| Chữ cố định, từng điều kiện kiểm tra, mẫu chạy quá lâu, cấu hình sai bị từ chối khi lưu | [TextStepExecutorsTest](../../../backend/modules/workflow/src/test/java/com/flowcortex/workflow/application/TextStepExecutorsTest.java) |
| Dạng mẫu được lưu, người không phải chủ bị từ chối | [SaveTemplateStepExecutorTest](../../../backend/modules/workflow/src/test/java/com/flowcortex/workflow/application/SaveTemplateStepExecutorTest.java) |
| Đọc XLSX, chọn trang tính, zip nở quá mức, tệp hỏng, tệp có mật khẩu, bản quét | [DocumentReadStepExecutorTest](../../../backend/modules/workflow/src/test/java/com/flowcortex/workflow/application/DocumentReadStepExecutorTest.java) |
| XLSX độc hại: nhiều trang tính, một phần được gọi nhiều lần, quá thời gian, kiểu dáng quá lớn, thẻ lồng nhau | [XlsxReaderTest](../../../backend/modules/workflow/src/test/java/com/flowcortex/workflow/application/document/XlsxReaderTest.java) |
| Bốn định dạng xuất đọc lại được, dấu tiếng Việt trong PDF, vô hiệu hóa công thức, giới hạn | [ExportStepExecutorTest](../../../backend/modules/workflow/src/test/java/com/flowcortex/workflow/application/ExportStepExecutorTest.java) |
| Tải tài liệu lên: loại, dung lượng, nội dung | [UploadPurposePolicyTest](../../../backend/modules/media/src/test/java/com/flowcortex/media/application/UploadPurposePolicyTest.java) · [ContentSnifferTest](../../../backend/modules/media/src/test/java/com/flowcortex/media/application/ContentSnifferTest.java) |
| Chạy thật qua HTTP và kho tệp; người khác không tải được tệp xuất, không lưu được mẫu | [DocumentStepsIT](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/DocumentStepsIT.java) |
| Câu báo lỗi hai ngôn ngữ | [stepErrorMessages.test.ts](../../../frontend/src/features/workflow/stepErrorMessages.test.ts) |
