# Kiểm thử biểu mẫu đầu vào của workflow

Danh mục ca tiêu biểu cho [UC-WF-FORM-01](README.md#uc-wf-form-01--khai-báo-biểu-mẫu), [UC-WF-FORM-02](README.md#uc-wf-form-02--điền-và-chạy) và [UC-WF-FORM-03](README.md#uc-wf-form-03--chạy-hàng-loạt-theo-lịch-và-từ-trò-chuyện). Ghi kết quả thực tế theo [hướng dẫn kiểm thử](../../TESTING.md).

## Unit test

### WF-FORM-UT-01

- **UC** — UC-WF-FORM-01, UC-WF-FORM-02
- **Mục tiêu** — Kiểm tra quy tắc khai báo `InputForm` (tối đa 30 trường, khóa, nhãn, giới hạn theo kiểu, giá trị mặc định) và kiểm tra từng kiểu câu trả lời `InputAnswers`.
- **Điều kiện & Dữ liệu** — Các khai báo `InputField` hợp lệ/lỗi và giá trị ứng với 8 kiểu (`short_text`, `long_text`, `number`, `yes_no`, `choice`, `date`, `link`, `file`).
- **Bước** — Gọi `InputForm.faults` và `InputAnswers.fault` cho từng trường hợp ranh giới.
- **Kết quả mong đợi** — Trả đúng đường dẫn lỗi `fields[i].<thuộc tính>` và từ chối giá trị vượt giới hạn hoặc sai kiểu.
- **Bằng chứng** — [InputAnswersTest](../../../backend/modules/workflow/src/test/java/com/flowcortex/workflow/application/InputAnswersTest.java) · [InputFormTest](../../../backend/modules/workflow/src/test/java/com/flowcortex/workflow/application/InputFormTest.java)

### WF-FORM-UT-02

- **UC** — UC-WF-FORM-03
- **Mục tiêu** — Xác minh thẻ trò chuyện mang câu trả lời đã kiểm tra (kể cả giá trị mặc định tại thời điểm đề xuất); câu trả lời sai hoặc biểu mẫu có trường `file` không tạo thẻ.
- **Điều kiện & Dữ liệu** — Công cụ trò chuyện `ChatTools` với workflow có biểu mẫu văn bản và workflow có trường tệp.
- **Bước** — Chạy các ca đề xuất thẻ trong `ChatToolsTest`.
- **Kết quả mong đợi** — Lưu đúng thẻ khi hợp lệ và không tạo thẻ khi sai câu trả lời hoặc cần tệp.
- **Bằng chứng** — [ChatToolsTest](../../../backend/modules/chat/src/test/java/com/flowcortex/chat/tools/ChatToolsTest.java)

### WF-FORM-UT-03

- **UC** — UC-WF-FORM-02, UC-WF-FORM-03
- **Mục tiêu** — Xác minh bảng hàng loạt giữ đúng cột (kể cả ô trống đầu/cuối), lịch từ chối câu trả lời quá dài 100.000 ký tự, lịch hỏng không che danh sách và câu trả lời cùng các bước thuộc đúng một phiên bản.
- **Điều kiện & Dữ liệu** — Dữ liệu bảng CSV/JSON, lịch lưu câu trả lời và workflow đa phiên bản.
- **Bước** — Chạy `BatchFormTableTest`, `ScheduleFormAnswersTest` và `StartFromOneVersionTest`.
- **Kết quả mong đợi** — Khớp chính xác cột, từ chối vượt trần và giữ nhất quán phiên bản.
- **Bằng chứng** — [BatchFormTableTest](../../../backend/modules/workflow/src/test/java/com/flowcortex/workflow/application/BatchFormTableTest.java) · [ScheduleFormAnswersTest](../../../backend/modules/workflow/src/test/java/com/flowcortex/workflow/application/ScheduleFormAnswersTest.java) · [StartFromOneVersionTest](../../../backend/modules/workflow/src/test/java/com/flowcortex/workflow/application/StartFromOneVersionTest.java)

## Component test

### WF-FORM-CT-01

- **UC** — UC-WF-FORM-01, UC-WF-FORM-02, UC-WF-FORM-03
- **Mục tiêu** — Kiểm tra giao diện khai báo biểu mẫu, trang điền và chạy, hộp thoại chạy hàng loạt và bảng lịch với workflow có biểu mẫu.
- **Điều kiện & Dữ liệu** — Các component `InputFormDialog`, `FieldsStartForm`, `BatchStartDialog`, `SchedulePanel`.
- **Bước** — Thêm/sửa/xóa trường, điền biểu mẫu, nhập bảng hàng loạt và đặt lịch.
- **Kết quả mong đợi** — Hiển thị đúng trường, gửi đúng payload `values` và báo lỗi đúng vị trí.
- **Bằng chứng** — [InputFormDialog.test.tsx](../../../frontend/src/features/workflowBuilder/InputFormDialog.test.tsx) · [FieldsStartForm.test.tsx](../../../frontend/src/features/workflow/inputForm/FieldsStartForm.test.tsx) · [BatchStartDialog.test.tsx](../../../frontend/src/features/batches/BatchStartDialog.test.tsx) · [SchedulePanel.test.tsx](../../../frontend/src/features/schedules/SchedulePanel.test.tsx)

## Integration test

### WF-FORM-IT-01

- **UC** — UC-WF-FORM-02
- **Mục tiêu** — Bước đọc một câu trả lời theo `{input:khóa}`, trường không gửi lấy mặc định, mỗi câu trả lời sai được nêu tên và không tạo lượt chạy, workflow không có biểu mẫu chạy văn bản và từ chối `values`.
- **Điều kiện & Dữ liệu** — `WorkflowInputFormStartRunIT` trên Spring Boot + PostgreSQL.
- **Bước** — Khởi chạy với giá trị hợp lệ, thiếu trường có mặc định, nhiều trường sai và trên workflow không có biểu mẫu.
- **Kết quả mong đợi** — Trả `422 INPUT_FORM_INVALID` hoặc `INPUT_FORM_CHANGED` đúng trường; tạo lượt chạy khi hợp lệ.
- **Bằng chứng** — [WorkflowInputFormStartRunIT](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/WorkflowInputFormStartRunIT.java#L64)

### WF-FORM-IT-02

- **UC** — UC-WF-FORM-01
- **Mục tiêu** — Chỉ chủ sở hữu được đặt biểu mẫu, khóa lạ bị từ chối, trường đang dùng không xóa được; khôi phục phiên bản, sao chép và xuất/nhập tệp giữ nguyên biểu mẫu.
- **Điều kiện & Dữ liệu** — Chủ sở hữu, thành viên khác, workflow có bước đọc `{input:khóa}`.
- **Bước** — Gửi `PUT /input-form` từ người không sở hữu, thử xóa trường đang dùng, rollback, fork và export/import.
- **Kết quả mong đợi** — `403` với người không sở hữu, `422` khi xóa trường đang dùng, bảo toàn biểu mẫu qua các thao tác phiên bản và chuyển đổi.
- **Bằng chứng** — [WorkflowInputFormStartRunIT](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/WorkflowInputFormStartRunIT.java)

### WF-FORM-IT-03

- **UC** — UC-WF-FORM-03
- **Mục tiêu** — Chạy hàng loạt đọc cột theo khóa/tên trường và từ chối cả bảng khi một ô sai; lịch chạy bằng câu trả lời đã lưu và từ chối khi biểu mẫu bị xóa.
- **Điều kiện & Dữ liệu** — Workflow có biểu mẫu kèm lô hàng loạt và lịch chạy.
- **Bước** — Tạo lô có một ô lỗi; kích hoạt lịch trước và sau khi xóa biểu mẫu.
- **Kết quả mong đợi** — Lô trả lỗi ở `rows[i].values.<khóa>`; lịch bị từ chối khi biểu mẫu không còn thay vì chạy như văn bản.
- **Bằng chứng** — [WorkflowInputFormStartRunIT](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/WorkflowInputFormStartRunIT.java)

### WF-FORM-IT-04

- **UC** — UC-WF-FORM-02
- **Mục tiêu** — Tệp của thành viên khác bị từ chối và không tạo lượt chạy; lời gọi quy trình con (`workflow.call`) trả lời bằng đối tượng JSON; chạy lại giữ nguyên câu trả lời.
- **Điều kiện & Dữ liệu** — Tệp thuộc người dùng khác, workflow lồng và lượt chạy cũ.
- **Bước** — Khởi chạy với tệp người khác, gọi lồng và thử chạy lại.
- **Kết quả mong đợi** — Chặn tệp không thuộc quyền sở hữu; gọi lồng và chạy lại dùng đúng câu trả lời.
- **Bằng chứng** — [WorkflowInputFormStartRunIT](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/WorkflowInputFormStartRunIT.java)

### WF-FORM-IT-05

- **UC** — UC-WF-FORM-02
- **Mục tiêu** — Các bước đọc đồng thời câu trả lời `{input:khóa}`, mục kho dữ liệu `{data:KHÓA}` và đầu ra bước trước; tham chiếu nằm bên trong giá trị được giữ như văn bản thường; fork/import chỉ mang mục đã bật.
- **Điều kiện & Dữ liệu** — Workflow kết hợp biểu mẫu và kho dữ liệu.
- **Bước** — Chạy workflow có giá trị chứa chuỗi giống tham chiếu, sau đó fork và export/import.
- **Kết quả mong đợi** — Không nội suy kép và giữ đúng cấu hình khi sao chép/nhập.
- **Bằng chứng** — [WorkflowInputFormStartRunIT](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/WorkflowInputFormStartRunIT.java)

### WF-FORM-IT-06

- **UC** — UC-WF-FORM-02, UC-WF-FORM-03
- **Mục tiêu** — Workflow có biểu mẫu và bước gửi kết quả: chạy lại lô hoặc chạy lại từ bước đã gửi đều yêu cầu xác nhận gửi lại và giữ nguyên câu trả lời.
- **Điều kiện & Dữ liệu** — `DeliveryStepsIT` với workflow kết hợp biểu mẫu và bước gửi.
- **Bước** — Chạy lại dòng lỗi của lô và chạy lại lượt chạy từ bước gửi.
- **Kết quả mong đợi** — Yêu cầu xác nhận rõ ràng trước khi gửi lại và giữ nguyên giá trị biểu mẫu.
- **Bằng chứng** — [DeliveryStepsIT](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/DeliveryStepsIT.java)
