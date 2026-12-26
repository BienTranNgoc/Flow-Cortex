# Kiểm thử bước văn bản, đọc tài liệu và xuất tệp

Danh mục ca tiêu biểu cho [UC-WF-DOC-01](README.md#uc-wf-doc-01--xử-lý-văn-bản-và-kiểm-tra-điều-kiện) đến [UC-WF-DOC-04](README.md#uc-wf-doc-04--xuất-kết-quả-ra-tệp-xlsx-docx-pdf-csv). Ghi kết quả thực tế theo [hướng dẫn kiểm thử](../../TESTING.md).

## Unit test

### WF-DOC-UT-01

- **UC** — UC-WF-DOC-01
- **Mục tiêu** — Xác minh `fixed.text` trả đúng chuỗi cố định bất kể đầu vào và `text.validate` kiểm tra độ dài theo code point, từ khóa bắt buộc/cấm, mẫu RE2 tuyến tính (dừng tối đa 1 giây) và từ chối cấu hình sai khi lưu.
- **Điều kiện & Dữ liệu** — `TextStepExecutorsTest` với văn bản tiếng Việt tổ hợp, emoji và biểu thức chính quy có nguy cơ quay lui.
- **Bước** — Thực thi `FixedTextStepExecutor`, `TextValidateStepExecutor` và kiểm tra lỗi lưu cấu hình.
- **Kết quả mong đợi** — Văn bản đạt giữ nguyên; văn bản lỗi liệt kê từng điều kiện chưa đạt; mẫu nguy hiểm không gây treo.
- **Bằng chứng** — [TextStepExecutorsTest](../../../backend/modules/workflow/src/test/java/com/flowcortex/workflow/application/TextStepExecutorsTest.java#L50)

### WF-DOC-UT-02

- **UC** — UC-WF-DOC-02
- **Mục tiêu** — Xác minh `save_template` lưu mục loại `template` vào kho dữ liệu và từ chối người chạy không phải chủ quy trình với `save_template_not_owner`.
- **Điều kiện & Dữ liệu** — `SaveTemplateStepExecutorTest`.
- **Bước** — Chạy bước với chủ sở hữu và thành viên khác.
- **Kết quả mong đợi** — Trả `{"template","sizeBytes"}` cho chủ quy trình và lỗi quyền cho người khác.
- **Bằng chứng** — [SaveTemplateStepExecutorTest](../../../backend/modules/workflow/src/test/java/com/flowcortex/workflow/application/SaveTemplateStepExecutorTest.java)

### WF-DOC-UT-03

- **UC** — UC-WF-DOC-03
- **Mục tiêu** — Xác minh `document.read` đọc XLSX/PDF/DOCX, chọn trang tính, đặt cờ `truncated`, chặn tệp có mật khẩu (`document_encrypted`), định dạng cũ (`document_old_format`), bản quét không chữ (`document_no_text`), zip bomb và tệp hỏng.
- **Điều kiện & Dữ liệu** — `DocumentReadStepExecutorTest` và `XlsxReaderTest` (nhiều trang tính, kiểu dáng quá lớn, thẻ lồng nhau, quá thời gian).
- **Bước** — Chạy bộ đọc trên các tệp hợp lệ và độc hại.
- **Kết quả mong đợi** — Trả đúng `text`/`rows` và chặn mọi tệp vượt giới hạn an toàn.
- **Bằng chứng** — [DocumentReadStepExecutorTest](../../../backend/modules/workflow/src/test/java/com/flowcortex/workflow/application/DocumentReadStepExecutorTest.java) · [XlsxReaderTest](../../../backend/modules/workflow/src/test/java/com/flowcortex/workflow/application/document/XlsxReaderTest.java)

### WF-DOC-UT-04

- **UC** — UC-WF-DOC-04
- **Mục tiêu** — Xác minh bốn định dạng xuất (`xlsx.export`, `docx.export`, `pdf.export`, `csv.export`) đọc lại được, PDF hiện đủ dấu tiếng Việt (Be Vietnam Pro), vô hiệu hóa công thức bắt đầu bằng `=`, `+`, `-`, `@` và chặn số vượt giới hạn chữ số (`export_too_large`).
- **Điều kiện & Dữ liệu** — `ExportStepExecutorTest`.
- **Bước** — Xuất từng định dạng với dữ liệu văn bản, bảng, tiếng Việt và công thức.
- **Kết quả mong đợi** — Tệp xuất mở đọc lại chính xác, công thức bị vô hiệu hóa, giữ nguyên ô số.
- **Bằng chứng** — [ExportStepExecutorTest](../../../backend/modules/workflow/src/test/java/com/flowcortex/workflow/application/ExportStepExecutorTest.java)

### WF-DOC-UT-05

- **UC** — UC-WF-DOC-03
- **Mục tiêu** — Xác minh chính sách tải tài liệu lên kiểm tra đúng loại, dung lượng (≤ 20 MB) và nội dung byte đầu tệp.
- **Điều kiện & Dữ liệu** — `UploadPurposePolicyTest` và `ContentSnifferTest`.
- **Bước** — Kiểm tra các tệp hợp lệ, giả mạo phần mở rộng và quá dung lượng.
- **Kết quả mong đợi** — Chấp nhận đúng PDF/DOCX/XLSX thật và từ chối phần còn lại.
- **Bằng chứng** — [UploadPurposePolicyTest](../../../backend/modules/media/src/test/java/com/flowcortex/media/application/UploadPurposePolicyTest.java) · [ContentSnifferTest](../../../backend/modules/media/src/test/java/com/flowcortex/media/application/ContentSnifferTest.java)

## Component test

### WF-DOC-CT-01

- **UC** — UC-WF-DOC-01 đến UC-WF-DOC-04
- **Mục tiêu** — Xác minh câu báo lỗi của các bước văn bản, đọc tài liệu và xuất tệp được dịch đầy đủ hai ngôn ngữ trên giao diện.
- **Điều kiện & Dữ liệu** — `stepErrorMessages.test.ts` với tập mã lỗi `document_*`, `text_*`, `save_template_*`, `export_*`.
- **Bước** — Tra cứu bản dịch lỗi cho cả tiếng Anh và tiếng Việt.
- **Kết quả mong đợi** — Mọi mã lỗi đều có thông báo rõ ràng ở cả hai ngôn ngữ.
- **Bằng chứng** — [stepErrorMessages.test.ts](../../../frontend/src/features/workflow/stepErrorMessages.test.ts)

## Integration test

### WF-DOC-IT-01

- **UC** — UC-WF-DOC-02, UC-WF-DOC-03, UC-WF-DOC-04
- **Mục tiêu** — Chạy thật qua HTTP và kho tệp: đọc tài liệu, xuất tệp tải về được; người khác không tải được tệp xuất và không lưu được mẫu.
- **Điều kiện & Dữ liệu** — `DocumentStepsIT` trên Spring Boot + PostgreSQL + kho tệp.
- **Bước** — Tải tài liệu, chạy quy trình có đọc/xuất/lưu mẫu và kiểm tra truy cập chéo giữa hai thành viên.
- **Kết quả mong đợi** — Chủ lượt chạy tải được tệp xuất; thành viên khác bị chặn tải tệp và chặn lưu mẫu.
- **Bằng chứng** — [DocumentStepsIT](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/DocumentStepsIT.java)
