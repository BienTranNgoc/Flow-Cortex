# Tính toán trên bảng và vẽ biểu đồ

Hai loại bước chạy trong backend, miễn phí (`V2026.12.23.111`), lược đồ đóng. Đầu vào là bảng: mảng các hàng `[{"cột": giá trị}]`, hoặc đối tượng có `rows` hay `json` chứa mảng đó, như `document.read` trả về từ XLSX.

| Loại bước | Cấu hình | Đầu ra |
|---|---|---|
| `table.compute` | `filters[]`, `computed`, `groupBy[]`, `aggregates[]`, `sort[]`, `limit` | Mảng các hàng; bước xuất tệp và bước bảng khác đọc tiếp được |
| `table.chart` | `type` (`bar`, `line`, `pie`), `label`, `values[]` (tối đa 4 cột; `pie` một cột), `title` | `{"chart":{…},"rows":[…]}`; trang lượt chạy vẽ hình, bước sau đọc `rows` như bảng |

## UC — Từ bảng tính tới biểu đồ

1. `document.read` đọc tệp XLSX.
2. `table.compute` làm theo thứ tự: **lọc → cột tính toán → nhóm và tổng hợp → sắp xếp → giới hạn số hàng**.
3. `table.chart` chọn cột nhãn và cột số. Trang lượt chạy vẽ biểu đồ; nút "Xem số liệu dạng bảng" mở đúng các số đó thành bảng cho trình đọc màn hình và bàn phím.

```mermaid
flowchart LR
    A[Bảng] --> B[Lọc] --> C[Cột tính toán] --> D[Nhóm, tổng hợp] --> E[Sắp xếp, giới hạn] --> F[Bảng kết quả] --> G[Biểu đồ hoặc tệp xuất]
```

## Quy tắc

- **Bộ lọc**: `eq`, `neq`, `gt`, `gte`, `lt`, `lte`, `contains`, `empty`, `not_empty`; hàng phải thỏa mọi điều kiện. Hai số so theo số, hai chữ so theo chữ; ô trống chỉ thỏa `empty` và `neq`.
- **Công thức** (tối đa 500 ký tự, 50 lớp ngoặc) chỉ có số, `[Tên cột]` hoặc tên một từ, `+ - * /`, dấu trừ đứng trước và ngoặc tròn. Bộ phân tích là mã của dự án, không gọi trình thông dịch nào. Công thức sai bị từ chối khi lưu, kèm vị trí ký tự.
- **Số**: phép tính chính xác thập phân, phép chia giữ 34 chữ số. Chữ viết như số thường được tính là số; số 0 đứng đầu là mã nên vẫn là chữ. Ô trống hoặc chia cho 0 cho kết quả trống. Chữ khác trong phép tính lỗi `table_not_a_number`, nêu cột và hàng. Số dài quá 900 chữ số bị từ chối theo quy tắc chung `PlainNumbers`.
- **Tổng hợp**: `sum`, `average`, `count`, `min`, `max`, bỏ qua ô trống; `count` không có cột thì đếm hàng; không có `groupBy` thì cả bảng là một nhóm.
- **Sắp xếp**: số trước chữ, chữ theo thứ tự tiếng Việt, ô trống luôn ở cuối.
- **Giới hạn**: đầu vào 2.000.000 ký tự, 5.000 hàng, 100 cột. Một hạn thời gian 20 giây và một hạn mức ký tự (1.500.000; biểu đồ 150.000) được kiểm tra trong lúc tính; vượt thì lỗi `table_too_large`.
- **Hình vẽ**: cột luôn bắt đầu từ 0; đường bị ngắt ở ô trống; hình tròn giữ 5 phần lớn nhất và gộp phần còn lại, có số âm thì vẽ thành cột. Chuỗi phân biệt bằng màu cùng kiểu nét, phần hình tròn có đánh số. Biểu đồ cột vẽ 60 hàng đầu, đường 500 hàng; bảng số liệu hiện 500 hàng đầu theo cách sắp xếp đang chọn. Trang nói rõ khi có phần chưa vẽ.

## Bảng ca kiểm thử

| Ca | Phương thức kiểm thử |
|---|---|
| Lọc, cột tính toán, nhóm, sắp xếp, đầu ra đọc lại được, tên cột và hàng trong lỗi, cấu hình sai bị từ chối | [TableStepExecutorTest](../../../backend/modules/workflow/src/test/java/com/flowcortex/workflow/application/TableStepExecutorTest.java) |
| Thứ tự phép tính, vị trí lỗi, độ sâu và độ dài | [ExpressionTest](../../../backend/modules/workflow/src/test/java/com/flowcortex/workflow/application/compute/ExpressionTest.java) |
| Hết giờ và hết hạn mức giữa chừng | [ComputeBudgetTest](../../../backend/modules/workflow/src/test/java/com/flowcortex/workflow/application/compute/ComputeBudgetTest.java) |
| Chạy thật qua HTTP | [TableStepsIT](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/TableStepsIT.java) |
| Trục, phần hình tròn, dữ liệu không phải biểu đồ | [chartModel.test.ts](../../../frontend/src/features/workflow/chartModel.test.ts) |
| Hình có tên, bảng số liệu, đường ngắt ở ô trống | [StepOutcome.test.tsx](../../../frontend/src/features/workflow/StepOutcome.test.tsx) |
