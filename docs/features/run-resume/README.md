# Thử lại và chạy tiếp lượt chạy

Thành viên chữa một lượt chạy lỗi mà không phải bắt đầu lại từ đầu. Giao diện dùng các tuyến đã có (`POST /runs/{id}/steps/{stepId}/retry`, `.../reset`, `.../execute`, `POST /runs/{id}/retry`); backend bổ sung kiểm tra tín dụng cho thử lại và thực thi một bước, và gắn một `code` máy đọc được vào mỗi từ chối 404 hoặc 409.

## UC-RUN-RES-01 — Thử lại, đặt lại và thực thi một bước lỗi

- **Tác nhân** — Chủ của lượt chạy.
- **Điều kiện trước** — Bước ở trạng thái `error` và `failure.retryable` là `true` (Thử lại cần thêm `failure.recovery` là `retry`); hoặc bước đang `pending` ngay sau bước đã hoàn tất của một lượt chạy lỗi (Thực thi). Bước người duyệt và lượt chạy Product Video không có các nút này.
- **Luồng chính** — Thử lại đưa bước về hàng đợi như một lần thử mới. Đặt lại đưa bước về `pending` và lượt chạy vẫn lỗi; sau đó bước đó có đúng một nút Thực thi. Câu trả lời của máy chủ thay thế lượt chạy trong bộ nhớ đệm `['runs', id]` và số dư tín dụng được đọc lại. Trong lúc chờ, cả ba nút bị khóa (`aria-busy`) và không gửi yêu cầu thứ hai.
- **Luồng thay thế** — Mỗi từ chối có thông báo riêng theo `code` (hàng S5-1 đến S5-19 của bảng lỗi): bước không còn lỗi hoặc lượt chạy đã đổi trạng thái thì đọc lại lượt chạy; bước không thể thử lại thì ẩn Thử lại và giữ Đặt lại; hết lượt thử thì ẩn cả hai; tệp đầu vào đã hết hạn thì mời bắt đầu lượt chạy mới; lượt chạy hoặc workflow đã mất thì hiện khối lỗi.
- **Kết quả** — Bước thử lại mang `attempt` tăng một; bước đặt lại ở `pending`.

## UC-RUN-RES-02 — Kiểm tra tín dụng trước khi thử lại hoặc thực thi

Máy chủ gọi `RunStartGuards.checkDefs` cho đúng một bước, sau các từ chối về trạng thái và trước khi xếp lại hàng đợi. Đặt lại không bị kiểm tra.

- Số dư không dương: `402 INSUFFICIENT_CREDITS`, bước giữ nguyên, thân `acknowledgeCost` không đổi được kết quả. Giao diện hiện liên kết nạp tín dụng tới `/profile`.
- Số dư nhỏ hơn giá của bước: `402` kèm số thiếu. Giao diện hiện nút "Run anyway", chỉ khi bấm nút đó mới gửi thân `{"acknowledgeCost": true}`; khi đó bước được xếp lại.
- Tính năng tín dụng tắt: thân tùy chọn được chấp nhận và không có tác dụng.

## UC-RUN-RES-03 — Thử lại cả lượt chạy từ một bước

Nút "Retry run" cạnh nút dừng của trang lượt chạy, chỉ hiện với lượt chạy đã kết thúc và không phải Product Video. Danh sách "From step" chỉ gồm các bước mà mọi bước trước đã hoàn tất. Thành công thì mở lượt chạy mới tại `/workflows/{id}/runs/{newId}`; `WORKFLOW_RETRY_FROM_INVALID` hiện ngay dưới danh sách chọn.

## Mã máy đọc được của các từ chối

Quyết định ngày 2026-12-04: giao diện không suy luận 409 từ trạng thái đệm. `ConflictException` và `NotFoundException` có thêm `code` tùy chọn; mã là khóa thông báo, ví dụ `workflow.run.notFailed`, `workflow.runStep.notFound`, `workflow.notFound`. Bảng lỗi ở giao diện đọc `code`, dùng trạng thái HTTP và tuyến làm dự phòng, và dùng `problemDetailOf` cho mã lạ.

[Kiểm thử](testing.md)
