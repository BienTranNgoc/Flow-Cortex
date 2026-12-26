# Kiểm thử tính toán trên bảng và vẽ biểu đồ

Danh mục ca tiêu biểu cho [UC-WF-TBL-01](README.md#uc-wf-tbl-01--tính-toán-trên-bảng), [UC-WF-TBL-02](README.md#uc-wf-tbl-02--tạo-cấu-hình-biểu-đồ-từ-bảng) và [UC-WF-TBL-03](README.md#uc-wf-tbl-03--xem-biểu-đồ-và-bảng-số-liệu-trên-trang-lượt-chạy). Ghi kết quả thực tế theo [hướng dẫn kiểm thử](../../TESTING.md).

## Unit test

### WF-TBL-UT-01

- **UC** — UC-WF-TBL-01, UC-WF-TBL-02
- **Mục tiêu** — Xác minh `TableStepExecutor`: bộ lọc nhiều điều kiện so sánh số theo số, cột tính toán thập phân chính xác (ô trống trả trống), nhóm & tổng hợp (`sum`, `average`, `count`, `min`, `max`), sắp xếp tiếng Việt (ô trống cuối), đầu ra `table.chart` đọc lại được bằng `TableData.parse`, nêu đúng cột/hàng trong lỗi và từ chối cấu hình sai.
- **Điều kiện & Dữ liệu** — `TableStepExecutorTest` với bảng mẫu có số, chuỗi số, `null` và chữ tiếng Việt.
- **Bước** — Thực thi `table.compute` và `table.chart` cho từng phép biến đổi và đầu vào lỗi.
- **Kết quả mong đợi** — Kết quả đúng thứ tự lọc → tính → nhóm → sắp → cắt; đầu ra nối tiếp được sang bước khác.
- **Bằng chứng** — [TableStepExecutorTest](../../../backend/modules/workflow/src/test/java/com/flowcortex/workflow/application/TableStepExecutorTest.java#L36)

### WF-TBL-UT-02

- **UC** — UC-WF-TBL-01
- **Mục tiêu** — Xác minh bộ phân tích biểu thức `Expression`: thứ tự ưu tiên phép tính, báo đúng vị trí ký tự lỗi, giới hạn độ dài 500 ký tự và độ sâu 50 lớp ngoặc.
- **Điều kiện & Dữ liệu** — `ExpressionTest`.
- **Bước** — Phân tích các biểu thức hợp lệ, lỗi cú pháp và vượt giới hạn.
- **Kết quả mong đợi** — Tính chính xác thứ tự toán tử và từ chối cú pháp/giới hạn sai ngay lúc lưu.
- **Bằng chứng** — [ExpressionTest](../../../backend/modules/workflow/src/test/java/com/flowcortex/workflow/application/compute/ExpressionTest.java)

### WF-TBL-UT-03

- **UC** — UC-WF-TBL-01, UC-WF-TBL-02
- **Mục tiêu** — Xác minh `ComputeBudget` dừng giữa chừng khi hết thời gian (20 giây) hoặc vượt hạn mức ký tự với lỗi `table_too_large`.
- **Điều kiện & Dữ liệu** — `ComputeBudgetTest`.
- **Bước** — Mô phỏng vượt thời gian và vượt ngưỡng ký tự khi đang xử lý bảng.
- **Kết quả mong đợi** — Ném lỗi đúng giới hạn, không tiêu thụ tài nguyên kéo dài.
- **Bằng chứng** — [ComputeBudgetTest](../../../backend/modules/workflow/src/test/java/com/flowcortex/workflow/application/compute/ComputeBudgetTest.java)

### WF-TBL-UT-04

- **UC** — UC-WF-TBL-03
- **Mục tiêu** — Xác minh `chartModel` phía frontend tính trục từ 0, gộp 5 phần lớn nhất của biểu đồ tròn, chuyển sang cột khi có số âm, giới hạn số hàng vẽ và bỏ qua dữ liệu không phải biểu đồ.
- **Điều kiện & Dữ liệu** — `chartModel.test.ts`.
- **Bước** — Chạy hàm chuyển đổi dữ liệu đầu ra thành mô hình biểu đồ.
- **Kết quả mong đợi** — Sinh đúng cấu trúc vẽ cho cột, đường, tròn và cờ báo phần chưa vẽ.
- **Bằng chứng** — [chartModel.test.ts](../../../frontend/src/features/workflow/chartModel.test.ts)

## Component test

### WF-TBL-CT-01

- **UC** — UC-WF-TBL-03
- **Mục tiêu** — Xác minh `StepOutcome` vẽ biểu đồ có tên truy cập, ngắt đường ở ô trống và mở bảng số liệu tương ứng qua nút "Xem số liệu dạng bảng" hỗ trợ bàn phím và trình đọc màn hình.
- **Điều kiện & Dữ liệu** — `StepOutcome.test.tsx`.
- **Bước** — Render đầu ra của `table.chart` và mở chế độ bảng số liệu.
- **Kết quả mong đợi** — Hình vẽ có nhãn truy cập, đường ngắt đúng ô trống và bảng số liệu khớp dữ liệu biểu đồ.
- **Bằng chứng** — [StepOutcome.test.tsx](../../../frontend/src/features/workflow/StepOutcome.test.tsx)

## Integration test

### WF-TBL-IT-01

- **UC** — UC-WF-TBL-01, UC-WF-TBL-02
- **Mục tiêu** — Chạy thật chuỗi bước `table.compute` và `table.chart` qua HTTP trên ứng dụng Spring Boot.
- **Điều kiện & Dữ liệu** — `TableStepsIT`.
- **Bước** — Tạo workflow gồm bước bảng/biểu đồ, khởi chạy và kiểm tra phản hồi lượt chạy.
- **Kết quả mong đợi** — Hoàn tất miễn phí và trả đúng dữ liệu bảng cùng cấu trúc biểu đồ.
- **Bằng chứng** — [TableStepsIT](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/TableStepsIT.java)
