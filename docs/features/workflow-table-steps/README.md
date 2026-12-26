# Tính toán trên bảng và vẽ biểu đồ

Hai loại bước chạy trong backend, miễn phí (`V2026.12.23.111`), lược đồ đóng. Đầu vào là bảng: mảng các hàng `[{"cột": giá trị}]`, hoặc đối tượng có `rows` hay `json` chứa mảng đó, như `document.read` trả về từ XLSX.

| Loại bước | Cấu hình | Đầu ra |
|---|---|---|
| `table.compute` | `filters[]`, `computed`, `groupBy[]`, `aggregates[]`, `sort[]`, `limit` | Mảng các hàng; bước xuất tệp và bước bảng khác đọc tiếp được |
| `table.chart` | `type` (`bar`, `line`, `pie`), `label`, `values[]` (tối đa 4 cột; `pie` một cột), `title` | `{"chart":{…},"rows":[…]}`; trang lượt chạy vẽ hình, bước sau đọc `rows` như bảng |

## UC-WF-TBL-01 — Tính toán trên bảng

- **Tác nhân** — Chủ sở hữu quy trình (cấu hình), Thành viên (chạy quy trình).
- **Điều kiện trước** — Bước trước trả dữ liệu bảng hợp lệ (tối đa 2.000.000 ký tự, 5.000 hàng, 100 cột).
- **Luồng chính** — Bước `table.compute` xử lý dữ liệu bảng theo đúng năm công đoạn: **lọc (`filters`) → cột tính toán (`computed`) → nhóm và tổng hợp (`groupBy`/`aggregates`) → sắp xếp (`sort`) → giới hạn số hàng (`limit`)**, rồi trả mảng hàng JSON cho bước tiếp theo hoặc bước xuất tệp.
- **Luồng thay thế** — Khi không đặt `groupBy` nhưng có `aggregates`, cả bảng được gộp thành một nhóm; ô trống hoặc chia cho 0 trong công thức trả giá trị trống.
- **Ngoại lệ** — Công thức sai cú pháp, quá 500 ký tự hoặc sâu hơn 50 lớp ngoặc bị từ chối khi lưu kèm vị trí ký tự; ô chữ trong phép tính báo lỗi `table_not_a_number` nêu tên cột và hàng; số dài hơn 900 chữ số bị từ chối (`PlainNumbers`); vượt 20 giây hoặc 1.500.000 ký tự báo lỗi `table_too_large`.
- **Kết quả** — Trả mảng hàng JSON đã biến đổi chính xác để các bước sau hoặc bước xuất tệp sử dụng tiếp.
- **Kiểm thử** — [WF-TBL-UT-01](testing.md#wf-tbl-ut-01) · [WF-TBL-UT-02](testing.md#wf-tbl-ut-02) · [WF-TBL-UT-03](testing.md#wf-tbl-ut-03) · [WF-TBL-IT-01](testing.md#wf-tbl-it-01)

## UC-WF-TBL-02 — Tạo cấu hình biểu đồ từ bảng

- **Tác nhân** — Chủ sở hữu quy trình (cấu hình), Thành viên (chạy quy trình).
- **Điều kiện trước** — Đầu vào là dữ liệu bảng có cột nhãn và ít nhất một cột giá trị số.
- **Luồng chính** — Bước `table.chart` nhận `type` (`bar`, `line`, `pie`), `label`, `values[]` (tối đa 4 cột; `pie` chỉ 1 cột) và `title`, rồi trả `{"chart":{…},"rows":[…]}`.
- **Luồng thay thế** — Các bước đứng sau vẫn có thể đọc `rows` của đầu ra `table.chart` như một bảng bình thường.
- **Ngoại lệ** — Cấu hình sai cột/vượt giới hạn số cột bị từ chối khi lưu; đầu ra biểu đồ vượt 150.000 ký tự hoặc hết thời gian tính báo lỗi `table_too_large`.
- **Kết quả** — Sinh dữ liệu biểu đồ chuẩn hóa kèm dữ liệu gốc `rows`.
- **Kiểm thử** — [WF-TBL-UT-01](testing.md#wf-tbl-ut-01) · [WF-TBL-UT-03](testing.md#wf-tbl-ut-03) · [WF-TBL-IT-01](testing.md#wf-tbl-it-01)

## UC-WF-TBL-03 — Xem biểu đồ và bảng số liệu trên trang lượt chạy

- **Tác nhân** — Thành viên xem trang kết quả lượt chạy.
- **Điều kiện trước** — Lượt chạy có bước `table.chart` hoàn tất.
- **Luồng chính** — Trang lượt chạy dựng biểu đồ từ đầu ra `chart` và `rows`: biểu đồ cột luôn bắt đầu từ 0 (tối đa 60 hàng đầu), đường ngắt ở ô trống (tối đa 500 hàng đầu), hình tròn giữ 5 phần lớn nhất và gộp phần còn lại (có đánh số phần). Bấm **"Xem số liệu dạng bảng"** mở đúng các con số đó thành bảng (tối đa 500 hàng đầu theo thứ tự đang chọn) cho bàn phím và trình đọc màn hình.
- **Luồng thay thế** — Biểu đồ tròn có số âm tự động vẽ dạng cột; chuỗi dữ liệu phân biệt bằng cả màu và kiểu nét; khi vượt ngưỡng số hàng vẽ, trang ghi rõ có phần chưa vẽ.
- **Ngoại lệ** — Dữ liệu không đúng dạng biểu đồ rơi về hiển thị văn bản/JSON thông thường mà không làm lỗi trang.
- **Kết quả** — Thành viên đọc trực quan biểu đồ và truy cập đầy đủ số liệu bảng đảm bảo trợ năng.
- **Kiểm thử** — [WF-TBL-UT-04](testing.md#wf-tbl-ut-04) · [WF-TBL-CT-01](testing.md#wf-tbl-ct-01)

## Quy tắc tính toán và giới hạn

- **Bộ lọc**: `eq`, `neq`, `gt`, `gte`, `lt`, `lte`, `contains`, `empty`, `not_empty`; hàng phải thỏa mọi điều kiện. Hai số so theo số, hai chữ so theo chữ; ô trống chỉ thỏa `empty` và `neq`.
- **Công thức**: tối đa 500 ký tự, 50 lớp ngoặc; chỉ gồm số, `[Tên cột]` hoặc tên một từ, `+ - * /`, dấu trừ đứng trước và ngoặc tròn. Bộ phân tích tự viết trong dự án, không gọi trình thông dịch ngoài.
- **Số**: phép tính chính xác thập phân, phép chia giữ 34 chữ số; chuỗi viết như số thường được tính là số, nhưng chuỗi có số `0` đứng đầu là mã nên giữ kiểu chữ; số dài quá 900 chữ số bị từ chối theo quy tắc chung `PlainNumbers`.
- **Tổng hợp**: `sum`, `average`, `count`, `min`, `max` bỏ qua ô trống; `count` không ghi cột thì đếm số hàng.
- **Sắp xếp**: số trước chữ, chữ theo thứ tự tiếng Việt, ô trống luôn ở cuối.
- **Giới hạn**: đầu vào 2.000.000 ký tự, 5.000 hàng, 100 cột; ngân sách 20 giây và 1.500.000 ký tự (biểu đồ 150.000 ký tự) kiểm tra xuyên suốt quá trình tính.

## Sơ đồ use case

![Use case tính toán trên bảng và vẽ biểu đồ](diagrams/images/use-case.svg)

[Nguồn PlantUML](diagrams/source/use-case.puml)

## Sơ đồ hoạt động

![Activity xử lý bảng và vẽ biểu đồ](diagrams/images/activity.svg)

[Nguồn PlantUML](diagrams/source/activity.puml)

## Sơ đồ tuần tự

![Sequence lưu cấu hình bảng, thực thi bước và hiển thị biểu đồ](diagrams/images/sequence.svg)

[Nguồn PlantUML](diagrams/source/sequence.puml)

## Sơ đồ lớp miền

Không áp dụng sơ đồ lớp miền riêng: cả hai loại bước `table.compute` và `table.chart` đều thực thi thuần trong bộ nhớ qua `TableStepExecutor`, `TableData`, `Expression` và `ComputeBudget` mà không tạo thực thể hay bảng dữ liệu miền mới.

## Kiểm thử

Danh mục chi tiết các ca kiểm thử nằm tại [testing.md](testing.md).

**Ca tự động tiêu biểu** — [So sánh cột số theo giá trị số và yêu cầu mọi bộ lọc cùng đạt](../../../backend/modules/workflow/src/test/java/com/flowcortex/workflow/application/TableStepExecutorTest.java#L36) · [Chạy thật qua HTTP](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/TableStepsIT.java).
