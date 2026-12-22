# Trò chuyện: sửa tin, hàng đợi, nháp và đánh giá

Trong một cuộc trò chuyện (`/chat/:conversationId`), thành viên sửa tin đã gửi để hỏi lại từ đó, viết tiếp trong lúc trợ lý đang trả lời, giữ nháp đang soạn và chấm điểm câu trả lời. Các thao tác này không có cờ riêng: chúng theo công tắc trò chuyện sẵn có (`flowcortex.chat.enabled` và công tắc trong trang quản trị). Đánh giá vẫn dùng được khi việc gửi tin đang tạm tắt.

![Use case](diagrams/images/use-case.svg)

[Nguồn PlantUML](diagrams/source/use-case.puml)

## UC-CHAT-01 — Đánh giá câu trả lời

- **Tác nhân** — Chủ cuộc trò chuyện. Cuộc trò chuyện của người khác trả `404`.
- **Luồng chính** — Nút "Câu trả lời tốt" hoặc "Câu trả lời chưa tốt" dưới một câu trả lời đã xong hoặc đã dừng lưu ngay (`PUT .../messages/{messageId}/feedback`). Sau đó thành viên có thể thêm lý do, tối đa 500 ký tự.
- **Đổi và bỏ** — Bấm nút còn lại đổi đánh giá và bỏ lý do cũ. Bấm lại nút đang chọn xóa đánh giá (`DELETE`, gọi lặp lại vẫn trả `204`). Mỗi thành viên có đúng một đánh giá cho mỗi tin.
- **Từ chối** — `409` `chat-message-not-rateable` khi tin không phải câu trả lời dạng văn bản, chưa xong, bị lỗi hoặc đã bị thay thế.
- **Phạm vi** — Quản trị viên chỉ thấy đánh giá khi đọc một cuộc trò chuyện theo [UC-CHAT-04](#uc-chat-04--quản-trị-viên-đọc-cuộc-trò-chuyện-có-kiểm-soát); chưa có báo cáo tổng hợp đánh giá.

## UC-CHAT-02 — Sửa tin đã gửi

- **Luồng chính** — "Sửa" trên tin của mình mở ô soạn tại chỗ. Gửi lại (`POST .../messages/{messageId}/edit`, cần `Idempotency-Key`) lưu một tin mới, đánh dấu tin cũ và mọi tin phía sau là đã thay thế (`superseded_at`), rồi bắt đầu câu trả lời mới. Lượt sửa tính vào hạn mức như một lần gửi. Ảnh đính kèm của tin cũ được gửi lại nguyên vẹn.
- **Tin đã thay thế** — Vẫn nằm trong cơ sở dữ liệu nhưng không xuất hiện trong luồng tin, dòng xem trước, tìm kiếm, ngữ cảnh gửi cho mô hình và phần Nodi học để ghi nhớ. Điều Nodi đã học trước lúc sửa không bị thu hồi. Lượt chạy đã bắt đầu từ một thẻ bị ẩn vẫn tiếp tục và xem được ở `/runs`.
- **Từ chối** — `409` `chat-turn-in-progress` khi đang có câu trả lời chạy; `409` `chat-message-not-editable` khi tin là của trợ lý hoặc đã bị thay thế; `429` khi hết hạn mức. Mọi từ chối giữ nguyên luồng tin.

## UC-CHAT-03 — Hàng đợi tin và nháp

- **Xếp hàng** — Khi trợ lý đang trả lời, nút gửi đổi thành "Xếp hàng". Hàng đợi giữ tối đa 5 tin, mỗi tin bỏ được cho tới khi bắt đầu gửi.
- **Gửi lần lượt** — Câu trả lời xong hoặc bị dừng thì tin đầu tiên được gửi; tin kế tiếp chờ câu trả lời của tin đó.
- **Giữ lại** — Câu trả lời lỗi, hoặc máy chủ từ chối một tin trong hàng, thì hàng đợi dừng và hiện lý do. "Gửi tiếp" gửi tin đầu tiên; thử lại câu trả lời lỗi thành công cũng cho hàng đợi chạy tiếp.
- **Nháp** — Ô soạn giữ nháp riêng cho từng cuộc trò chuyện và cho cuộc trò chuyện mới, và xóa nháp khi gửi. Ảnh đang đính kèm không nằm trong nháp.
- **Nơi lưu** — `sessionStorage` của thẻ trình duyệt: còn sau khi tải lại trang, mất khi đóng thẻ, và bị xóa khi đăng xuất hoặc đổi tài khoản. Hàng đợi chỉ gửi khi cuộc trò chuyện đang mở. Mỗi tin mang sẵn `Idempotency-Key`, nên tải lại giữa lúc gửi không tạo lượt trùng.

![Hoạt động](diagrams/images/activity.svg)

[Nguồn PlantUML](diagrams/source/activity.puml) · [Kiểm thử](testing.md)

## UC-CHAT-04 — Quản trị viên đọc cuộc trò chuyện có kiểm soát

- **Điều kiện** — Cờ `FLOWCORTEX_CHAT_ADMIN_LOG_ENABLED` bật (mặc định tắt; khi tắt API trả `503` `chat-log-disabled`) và người gọi có quyền `chat.conversation.view`. Quyền này không được gán sẵn cho vai trò nào; vai trò quản trị tối cao có mọi quyền nên vẫn đọc được khi cờ bật.
- **Tìm** — Trang **Trò chuyện > Nhật ký hội thoại** (`/chat/conversations`) nhận đúng email, ID thành viên hoặc ID hội thoại. Không tìm theo nội dung; kết quả không hiện tiêu đề.
- **Đọc** — Nhập lý do từ 10 đến 500 ký tự. Dòng audit `chat_conversation.read` (ai đọc, của ai, cuộc nào, lý do) được ghi trước; ghi lỗi thì trả `503` và không trả nội dung. Mỗi lần mở là một dòng audit.
- **Hiển thị** — Tin đã thay thế và đánh giá có nhãn riêng. Chỉ đọc, không có nút xuất.

![Đọc có kiểm soát](diagrams/images/admin-log-activity.svg)

[Nguồn PlantUML](diagrams/source/admin-log-activity.puml)
