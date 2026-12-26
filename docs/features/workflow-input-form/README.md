# Biểu mẫu đầu vào của workflow

Chủ workflow khai báo các trường người chạy phải điền. Trang chạy dựng biểu mẫu từ khai báo đó, máy chủ kiểm tra lại từng giá trị, và một bước có thể đọc riêng một trường. Workflow không khai báo trường nào vẫn chạy như cũ: một ô văn bản hoặc một tệp. Không có cờ bật tắt.

## UC-WF-FORM-01 — Khai báo biểu mẫu

- **Tác nhân** — Chủ sở hữu workflow.
- **Điều kiện trước** — Chủ sở hữu đã đăng nhập và mở trình soạn của workflow mình sở hữu.
- **Luồng chính** — Trong trình soạn, chọn **Input form** để mở hộp thoại thêm, sửa, sắp xếp và xóa trường (tối đa 30 trường). Khóa tự sinh từ tên cho tới khi chủ workflow tự gõ. Chọn **Save form** gửi `PUT /api/v1/workflows/{id}/input-form`.
- **Luồng thay thế** — Lưu danh sách rỗng là bỏ biểu mẫu (`workflow.input_form = NULL`).
- **Ngoại lệ** — Người xem được workflow nhưng không sở hữu nhận `403`. Định nghĩa sai trả `422` `INPUT_FORM_DEFINITION_INVALID`, lỗi nằm ở `fields[i].<thuộc tính>` và hiện ngay tại trường. Không xóa được trường mà một bước đang đọc (`{input:khóa}`). Bước ghi `{input:khóa}` với khóa không có trong biểu mẫu bị từ chối khi lưu.
- **Kết quả** — Biểu mẫu được lưu ở `workflow.input_form` và được bảo toàn trong bản chụp phiên bản, khôi phục phiên bản, sao chép, xuất và nhập tệp.
- **Kiểm thử** — [WF-FORM-UT-01](testing.md#wf-form-ut-01) · [WF-FORM-CT-01](testing.md#wf-form-ct-01) · [WF-FORM-IT-02](testing.md#wf-form-it-02)

## UC-WF-FORM-02 — Điền và chạy

- **Tác nhân** — Thành viên xem được workflow.
- **Điều kiện trước** — Workflow đã khai báo biểu mẫu đầu vào và hiển thị với thành viên.
- **Luồng chính** — Trang workflow hiện các trường theo thứ tự và gửi `POST /api/v1/workflows/{id}/runs` với `values`. Backend đọc biểu mẫu của phiên bản đang phục vụ, áp giá trị mặc định cho trường không gửi, kiểm tra từng giá trị và tạo lượt chạy.
- **Luồng thay thế** — Trường gửi rỗng được giữ là rỗng (không điền mặc định). Bước đọc riêng một trường bằng `{input:khóa}`; bước đầu không ghi `inputRef` nhận mọi câu trả lời (một trường là chính giá trị đó, nhiều trường là mỗi trường một dòng kèm tên). Lời gọi lồng (`workflow.call`) trả lời bằng đối tượng JSON; chạy lại giữ nguyên câu trả lời cũ.
- **Ngoại lệ** — `422` `INPUT_FORM_INVALID`, mỗi trường sai một lý do ở `values.<khóa>` và không tạo lượt chạy (gửi văn bản thuần cho workflow có biểu mẫu cũng trả mã này). Gửi `values` cho workflow không có biểu mẫu trả `422` `INPUT_FORM_CHANGED`; giao diện báo và tải lại biểu mẫu mới nhất. Tệp thuộc thành viên khác bị từ chối.
- **Kết quả** — Lượt chạy được khởi tạo với tập câu trả lời hợp lệ đã kiểm tra.
- **Kiểm thử** — [WF-FORM-UT-01](testing.md#wf-form-ut-01) · [WF-FORM-UT-03](testing.md#wf-form-ut-03) · [WF-FORM-CT-01](testing.md#wf-form-ct-01) · [WF-FORM-IT-01](testing.md#wf-form-it-01) · [WF-FORM-IT-04](testing.md#wf-form-it-04) · [WF-FORM-IT-05](testing.md#wf-form-it-05)

## UC-WF-FORM-03 — Chạy hàng loạt, theo lịch và từ trò chuyện

- **Tác nhân** — Thành viên xem được workflow.
- **Điều kiện trước** — Thành viên kích hoạt chạy hàng loạt, đặt lịch hoặc chạy từ thẻ đề xuất trong trò chuyện đối với workflow có biểu mẫu.
- **Luồng chính** — Cả ba đường dùng chung phép kiểm tra với lúc bắt đầu chạy, kể cả giới hạn 100.000 ký tự cho toàn bộ câu trả lời ở dạng lưu trữ:
  - **Hàng loạt** — Dòng đầu ghi khóa hoặc tên trường, mỗi dòng sau là một lượt chạy; hoặc mỗi dòng là một đối tượng JSON. Ô trống ở đầu hoặc cuối dòng vẫn giữ đúng cột.
  - **Lịch** — Lịch giữ câu trả lời đã kiểm tra và chạy với chúng khi đến hạn.
  - **Trò chuyện** — Trợ lý đọc danh sách trường và đề xuất thẻ kèm câu trả lời theo tên trường (lưu cả giá trị mặc định lúc đề xuất để đổi mặc định sau đó không làm sai lệch thẻ); thành viên bấm chạy.
- **Luồng thay thế** — Khi workflow có bước gửi kết quả, chạy lại lô hoặc chạy lại từ bước đã gửi hỏi xác nhận và giữ nguyên câu trả lời.
- **Ngoại lệ** — Vượt giới hạn 100.000 ký tự bị từ chối trước khi lưu (lỗi nằm ở trường dài nhất). Với hàng loạt, một ô sai hoặc dòng dư cột làm cả bảng bị từ chối (`rows[i].values.<khóa>`, tối đa 50 lỗi mỗi lần). Với lịch, nếu biểu mẫu bị bỏ hoặc câu trả lời không còn hợp lệ thì lượt chạy bị từ chối (không chạy như văn bản). Biểu mẫu có trường `file` không tạo được thẻ trò chuyện và phải chạy từ trang workflow.
- **Kết quả** — Mọi kênh khởi chạy áp dụng đồng nhất quy tắc xác thực của biểu mẫu.
- **Kiểm thử** — [WF-FORM-UT-02](testing.md#wf-form-ut-02) · [WF-FORM-UT-03](testing.md#wf-form-ut-03) · [WF-FORM-CT-01](testing.md#wf-form-ct-01) · [WF-FORM-IT-03](testing.md#wf-form-it-03) · [WF-FORM-IT-06](testing.md#wf-form-it-06)

## Quy tắc khai báo

- Tối đa **30 trường**, có thứ tự. Mỗi trường có khóa (`[a-z][a-z0-9_]*`, tối đa 40 ký tự, không trùng), tên (120 ký tự), hướng dẫn (300 ký tự), kiểu, có bắt buộc hay không, giá trị mặc định và giới hạn.
- Kiểu: `short_text`, `long_text`, `number`, `yes_no`, `choice` (tối đa 50 lựa chọn), `date`, `link`, `file`.
- Lưu ở `workflow.input_form`; `NULL` nghĩa là không có biểu mẫu. Bản chụp phiên bản giữ cả biểu mẫu, nên khôi phục phiên bản, sao chép, xuất và nhập tệp đều mang theo.
- Bước đọc một trường bằng `inputRef` dạng `{input:khóa}`. Bước đầu không ghi `inputRef` nhận mọi câu trả lời: một trường thì là chính giá trị đó, nhiều trường thì mỗi trường một dòng kèm tên. Trường `file` chỉ dành cho bước đầu nhận tệp. Danh sách `@` và "Đọc từ" ở bảng bước liệt kê bước đứng trước, mục của kho dữ liệu và các trường không phải tệp.

## Sơ đồ use case

![Use case biểu mẫu đầu vào](diagrams/images/use-case.svg)

[Nguồn PlantUML](diagrams/source/use-case.puml)

## Sơ đồ hoạt động

![Hoạt động khi chạy với biểu mẫu](diagrams/images/activity.svg)

[Nguồn PlantUML](diagrams/source/activity.puml)

## Sơ đồ tuần tự

![Sequence khai báo biểu mẫu và khởi chạy workflow với câu trả lời](diagrams/images/sequence.svg)

[Nguồn PlantUML](diagrams/source/sequence.puml)

## Sơ đồ lớp miền

![Các lớp miền của biểu mẫu đầu vào](diagrams/images/domain-class.svg)

Sơ đồ mô tả khai báo `InputField` lưu trong `Workflow.inputForm`, tham chiếu `{input:khóa}` từ `WorkflowStep` và lượt chạy `WorkflowRun`. [Nguồn PlantUML](diagrams/source/domain-class.puml)

## Kiểm thử

Danh mục chi tiết các ca kiểm thử nằm tại [testing.md](testing.md).

**Ca tự động tiêu biểu** — [Nêu từng câu trả lời bị từ chối và không tạo lượt chạy](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/WorkflowInputFormStartRunIT.java#L64).
