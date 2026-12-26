# Trò chuyện: sửa tin, hàng đợi, nháp, đánh giá, chỉ dẫn, ghi nhớ, lượt chạy và kịch bản video

Trong một cuộc trò chuyện (`/chat/:conversationId`), thành viên sửa tin đã gửi để hỏi lại từ đó, viết tiếp trong lúc trợ lý đang trả lời, giữ nháp đang soạn, chấm điểm câu trả lời, theo dõi lượt chạy, chạy lại bước lỗi và soạn kịch bản video. Ở `/chat/profile` họ xem mọi thứ Nodi biết về mình và viết chỉ dẫn riêng; ở `/chat/memory` họ quản lý những điều Nodi nhớ. Các thao tác này không có cờ riêng (ngoại trừ công tắc ghi nhớ, công tắc video theo kịch bản và công tắc nhật ký quản trị): chúng theo công tắc trò chuyện sẵn có (`flowcortex.chat.enabled` và công tắc trong trang quản trị). Đánh giá vẫn dùng được khi việc gửi tin đang tạm tắt.

## UC-CHAT-01 — Đánh giá câu trả lời

- **Tác nhân** — Thành viên là chủ cuộc trò chuyện.
- **Điều kiện trước** — Thành viên đã đăng nhập, là chủ cuộc trò chuyện và câu trả lời dạng văn bản của trợ lý đã hoàn tất (`done`) hoặc đã dừng (`stopped`). Đánh giá vẫn hoạt động ngay cả khi gửi tin nhắn tạm tắt.
- **Luồng chính** — Thành viên bấm "Câu trả lời tốt" (`up`) hoặc "Câu trả lời chưa tốt" (`down`) dưới câu trả lời. Giao diện lưu ngay qua `PUT .../messages/{messageId}/feedback`, sau đó cho phép bổ sung lý do (tối đa 500 ký tự, tự cắt khoảng trắng đầu/cuối).
- **Luồng thay thế** — Bấm nút đánh giá còn lại sẽ đổi `verdict` và xóa lý do cũ. Bấm lại nút đang chọn sẽ gỡ đánh giá (`DELETE`, gọi lặp lại vẫn trả `204`). Mỗi thành viên có đúng một đánh giá cho mỗi tin nhắn.
- **Ngoại lệ** — Cuộc trò chuyện của người khác trả `404`. Tin không phải câu trả lời dạng văn bản, chưa xong, bị lỗi hoặc đã bị thay thế trả `409` (`chat-message-not-rateable`). Lý do dài quá 500 ký tự hoặc `verdict` không hợp lệ bị từ chối `400` đúng trường. Quản trị viên chỉ thấy đánh giá khi mở hội thoại theo [UC-CHAT-07](#uc-chat-07--quản-trị-viên-đọc-cuộc-trò-chuyện-có-kiểm-soát); chưa có báo cáo tổng hợp đánh giá.
- **Kết quả** — Đánh giá và lý do (nếu có) được lưu bền vững trong `chat_message_feedback`.
- **Kiểm thử liên quan** — [CHAT-UT-01](testing.md#chat-ut-01), [CHAT-IT-01](testing.md#chat-it-01), [CHAT-CT-01](testing.md#chat-ct-01).

## UC-CHAT-02 — Sửa tin đã gửi

- **Tác nhân** — Thành viên là chủ cuộc trò chuyện.
- **Điều kiện trước** — Công tắc trò chuyện đang bật, không có câu trả lời nào đang phát (`streaming`), tin mục tiêu là tin của chính thành viên và chưa bị thay thế.
- **Luồng chính** — Thành viên bấm **Sửa** trên tin của mình để mở ô soạn tại chỗ rồi gửi lại qua `POST .../messages/{messageId}/edit` kèm `Idempotency-Key`. Máy chủ lưu tin mới (giữ nguyên ảnh đính kèm của tin cũ), đánh dấu tin cũ và toàn bộ tin phía sau là đã thay thế (`superseded_at`), tính vào hạn mức như một lần gửi và bắt đầu lượt trả lời mới.
- **Luồng thay thế** — Nếu sửa tin đầu tiên của cuộc trò chuyện, tiêu đề tự đặt sẽ đổi theo nội dung mới, còn tiêu đề thành viên tự đặt được giữ nguyên. Gửi lặp với cùng `Idempotency-Key` không tạo lượt trùng. Lượt chạy đã khởi chạy từ một thẻ bị ẩn trước lúc sửa vẫn chạy tiếp và xem được tại `/runs`.
- **Ngoại lệ** — Đang có câu trả lời chạy trả `409` (`chat-turn-in-progress`); tin của trợ lý hoặc đã bị thay thế trả `409` (`chat-message-not-editable`); hết hạn mức trả `429`. Mọi từ chối giữ nguyên luồng tin. Hai lượt sửa đồng thời chỉ có một lượt thắng. Tin đã thay thế ẩn khỏi luồng tin, dòng xem trước, tìm kiếm, ngữ cảnh gửi mô hình và phần học ghi nhớ (không thu hồi điều đã học trước đó). Thẻ chạy đã thay thế không đọc, sửa hay xác nhận được (`404`), kể cả khi chạy đua.
- **Kết quả** — Cuộc trò chuyện phân nhánh sạch từ tin đã sửa và sinh câu trả lời mới dựa trên ngữ cảnh mới.
- **Kiểm thử liên quan** — [CHAT-UT-02](testing.md#chat-ut-02), [CHAT-UT-03](testing.md#chat-ut-03), [CHAT-IT-02](testing.md#chat-it-02) đến [CHAT-IT-05](testing.md#chat-it-05), [CHAT-CT-01](testing.md#chat-ct-01).

## UC-CHAT-03 — Quản lý hàng đợi tin và bản nháp

- **Tác nhân** — Thành viên đang mở cuộc trò chuyện.
- **Điều kiện trước** — Thành viên đăng nhập và mở cuộc trò chuyện (hoặc màn tạo hội thoại mới).
- **Luồng chính** —
  - Khi trợ lý đang trả lời, nút gửi đổi thành **Xếp hàng**. Thành viên xếp tối đa 5 tin vào hàng đợi (mỗi tin gắn sẵn một `Idempotency-Key` để chống gửi trùng khi tải lại trang) và có thể bỏ từng tin cho tới lúc tin đó bắt đầu gửi.
  - Khi câu trả lời hiện tại kết thúc (`done` hoặc `stopped`), trình duyệt tự gửi tin đầu hàng đợi và tiếp tục lần lượt khi cuộc trò chuyện đang mở.
  - Ô soạn giữ nháp văn bản riêng cho từng cuộc trò chuyện và cho cuộc trò chuyện mới trong `sessionStorage` theo tài khoản, xóa nháp sau khi gửi (ảnh đính kèm không lưu vào nháp).
- **Luồng thay thế** — Nếu câu trả lời bị lỗi hoặc máy chủ từ chối một tin trong hàng, hàng đợi tạm giữ lại và hiển thị lý do; thành viên có thể bấm **Gửi tiếp** hoặc thử lại câu trả lời lỗi thành công để hàng đợi tiếp tục chạy.
- **Ngoại lệ** — Dữ liệu `sessionStorage` hỏng được đọc an toàn như trạng thái rỗng. Khi đăng xuất hoặc đổi tài khoản (kể cả giữa lúc đang gửi), toàn bộ nháp và hàng đợi của tài khoản cũ bị xóa sạch, không gửi tiếp và không lưu sang tài khoản mới.
- **Kết quả** — Thành viên viết tiếp liền mạch mà không mất nội dung đang soạn hay tạo lượt gửi trùng lặp.
- **Kiểm thử liên quan** — [CHAT-CT-02](testing.md#chat-ct-02), [CHAT-CT-03](testing.md#chat-ct-03), [CHAT-CT-04](testing.md#chat-ct-04), [CHAT-MT-01](testing.md#chat-mt-01).

## UC-CHAT-04 — Xem hồ sơ Nodi biết về mình

- **Tác nhân** — Thành viên đã đăng nhập.
- **Điều kiện trước** — Thành viên mở trang `/chat/profile`.
- **Luồng chính** — Trang liệt kê đầy đủ dữ liệu Nodi dùng khi trả lời: chỉ dẫn riêng, câu trả lời lúc bắt đầu, giai đoạn sử dụng (suy ra từ bước bắt đầu và các lượt chạy, kèm liên kết tới `/runs`) và danh sách điều đã nhớ (tách rõ phần đang được nạp vào mỗi lượt theo `flowcortex.chat.memory.facts-per-turn`, mặc định 50, và phần vẫn nhớ nhưng chưa dùng). Thành viên có thể sửa chỉ dẫn riêng (tối đa 1.500 ký tự qua `PUT /api/v1/chat/profile/instructions`, có hiệu lực từ câu trả lời tiếp theo) hoặc sửa câu trả lời lúc bắt đầu.
- **Luồng thay thế** — Lưu ô chỉ dẫn trống sẽ xóa chỉ dẫn riêng. Chữ gõ thêm trong lúc yêu cầu lưu đang chạy được giữ lại để lưu lần sau. Công tắc ghi nhớ không ảnh hưởng tới chỉ dẫn riêng và câu trả lời lúc bắt đầu.
- **Ngoại lệ** — Chỉ dẫn vượt quá 1.500 ký tự bị từ chối. Dấu phân cách do thành viên tự gõ bị loại bỏ để chỉ dẫn luôn vào prompt như dữ liệu thành viên chứ không thành chỉ thị hệ thống; nội dung chỉ dẫn không được ghi log. Đổi tài khoản trên cùng tab trình duyệt sẽ xóa sạch chữ đang gõ và hộp xác nhận của tài khoản trước. Khách chưa đăng nhập bị từ chối.
- **Kết quả** — Thành viên kiểm soát minh bạch toàn bộ hồ sơ cá nhân hóa mà trợ lý sử dụng.
- **Kiểm thử liên quan** — [CHAT-UT-04](testing.md#chat-ut-04), [CHAT-IT-06](testing.md#chat-it-06), [CHAT-CT-05](testing.md#chat-ct-05), [CHAT-MT-01](testing.md#chat-mt-01).

## UC-CHAT-05 — Quản lý những điều Nodi nhớ

- **Tác nhân** — Thành viên đã đăng nhập.
- **Điều kiện trước** — Thành viên mở `/chat/memory` (xem và sửa được kể cả khi công tắc học tự động `flowcortex.chat.memory.enabled` đang tắt).
- **Luồng chính** —
  1. Thành viên xem các điều được nhớ nhóm theo 6 chủ đề (`brand`, `audience`, `style`, `content`, `work`, `other`).
  2. Thành viên sửa tên (tối đa 80 ký tự), nội dung (tối đa 300 ký tự) hoặc chủ đề; mỗi lần nội dung thay đổi, bản cũ được lưu vào `chat_memory_fact_version` (giữ tối đa 20 bản gần nhất).
  3. Thành viên có thể xem lịch sử, khôi phục một bản trước (vẫn lưu bản vừa bị thay), xóa hẳn một điều cùng mọi bản trước của nó, tải về toàn bộ dữ liệu dạng JSON (`GET /api/v1/chat/memory/export`), hoặc bật/tắt công tắc ghi nhớ của riêng mình.
- **Luồng thay thế** — Khi học lại, Nodi chỉ điền chủ đề cho mục đang ở nhóm "Khác", không tự chuyển nhóm đã gán. Khi thành viên tắt công tắc ghi nhớ, Nodi ngừng cả học lẫn dùng (kể cả qua `MemberMemory` ở tính năng khác) nhưng vẫn giữ các mục đã có; lượt học đang chạy bị hủy kết quả và hội thoại trong thời gian tắt không bị học bù khi bật lại. Tin nhắn cũ hơn thời điểm thành viên sửa hoặc khôi phục không bao giờ ghi đè hay xóa điều đó; lượt học gặp cả tin cũ và tin mới sẽ dừng tại mốc sửa và học phần sau ở lượt kế tiếp.
- **Ngoại lệ** — Email và số điện thoại trong nội dung bị từ chối; tên quá 80 ký tự, nội dung quá 300 ký tự hoặc chủ đề sai bị từ chối đúng trường. Truy cập mục hoặc phiên bản của thành viên khác trả `404`.
- **Kết quả** — Bộ nhớ cá nhân của trợ lý được thành viên kiểm soát hoàn toàn kèm lịch sử phiên bản và quyền xuất/xóa dữ liệu.
- **Kiểm thử liên quan** — [CHAT-UT-05](testing.md#chat-ut-05), [CHAT-UT-06](testing.md#chat-ut-06), [CHAT-UT-07](testing.md#chat-ut-07), [CHAT-IT-07](testing.md#chat-it-07), [CHAT-IT-08](testing.md#chat-it-08), [CHAT-CT-06](testing.md#chat-ct-06), [CHAT-MT-01](testing.md#chat-mt-01).

## UC-CHAT-06 — Theo dõi lượt chạy và chạy lại bước lỗi

- **Tác nhân** — Thành viên là chủ cuộc trò chuyện và lượt chạy.
- **Điều kiện trước** — Trong luồng tin có thẻ lượt chạy được tạo từ trợ lý.
- **Luồng chính** —
  1. Thẻ lượt chạy hiển thị trạng thái từng bước, cập nhật thời gian thực qua sự kiện `run.updated`, kèm liên kết tới trang lượt chạy `/runs/{id}`. Với lượt đã kết thúc, thẻ chỉ hiện trạng thái tổng hợp từ một lần đọc lịch sử chung của cuộc trò chuyện và chỉ tải chi tiết bước khi bấm **Xem các bước**.
  2. Khi có bước lỗi khắc phục được, thành viên bấm **Chạy lại bước này** để xem giá ước tính và xác nhận. Hệ thống đọc lại giá khi xác nhận rồi gọi `POST /api/v1/runs/{id}/steps/{stepId}/retry` và theo dõi tiếp trực tiếp.
- **Luồng thay thế** — Nếu giá đổi giữa lúc chờ xác nhận, thẻ hiển thị giá mới và yêu cầu bấm xác nhận lại. Nếu thiếu credit nhưng số dư vẫn dương, thẻ cho phép chọn **Vẫn chạy** theo quy tắc xác nhận vượt số dư. Nếu không đọc được lịch sử chung, thẻ tự tải danh sách bước ngay.
- **Ngoại lệ** — Không hiển thị nút chạy lại đối với lỗi không khắc phục được bằng chạy lại, bước chờ duyệt, lượt đã hủy và lượt Ad Video. Sửa tin phía trước làm thẻ lượt chạy phía sau biến mất khỏi luồng tin cùng mọi thao tác (nhưng lượt chạy vẫn xem được tại `/runs`).
- **Kết quả** — Thành viên giám sát và phục hồi bước lỗi ngay trong ngữ cảnh cuộc trò chuyện.
- **Kiểm thử liên quan** — [CHAT-CT-07](testing.md#chat-ct-07), [CHAT-CT-08](testing.md#chat-ct-08).

## UC-CHAT-07 — Quản trị viên đọc cuộc trò chuyện có kiểm soát

- **Tác nhân** — Quản trị viên có quyền `chat.conversation.view` (cần thêm `user.account.view_pii` nếu xem email đầy đủ; quyền chưa gán sẵn cho vai trò nào ngoại trừ quản trị tối cao).
- **Điều kiện trước** — Cờ `FLOWCORTEX_CHAT_ADMIN_LOG_ENABLED=true` (mặc định tắt).
- **Luồng chính** —
  1. Quản trị viên mở **Trò chuyện > Nhật ký hội thoại** (`/chat/conversations`), tìm theo đúng email, ID thành viên hoặc ID hội thoại (gửi trong thân `POST` để không lọt vào access log; không tìm theo nội dung và không hiện tiêu đề trong danh sách kết quả).
  2. Để mở đọc một hội thoại, quản trị viên nhập lý do từ 10 đến 500 ký tự. Backend ghi bản ghi audit `chat_conversation.read` (người đọc, chủ hội thoại, mã hội thoại, lý do) và mở bản ghi `chat_log_read` trước khi tải bất kỳ tin nhắn nào.
  3. Nội dung trả 50 tin mỗi trang ở chế độ chỉ đọc (không có nút xuất), gắn nhãn riêng cho tin đã thay thế và đánh giá của thành viên; các trang kế tiếp dùng mã lần đọc đã ghi trong vòng 1 giờ mà không tạo dòng audit thứ hai.
- **Luồng thay thế** — Quản trị viên thiếu `user.account.view_pii` vẫn tìm được bằng đúng email nhưng kết quả và màn hình chi tiết chỉ hiện email đã che.
- **Ngoại lệ** — Khi cờ tắt, API trả `503` (`chat-log-disabled`) và không đọc hay ghi gì. Ghi audit thất bại trả `503` và không trả bất kỳ tin nhắn nào. Lý do ngắn hơn 10 hoặc dài hơn 500 ký tự bị chặn. Truyền email/lý do trên URL không được chấp nhận. Trang sau quá 1 giờ, sai người đọc hoặc sai hội thoại trả `404` (`chat-log-read-ended`) buộc nhập lại lý do. Chủ hội thoại, nhân viên thiếu quyền và khách đều bị từ chối.
- **Kết quả** — Mọi lần quản trị viên xem nội dung hội thoại của thành viên đều có lý do hợp lệ, dấu vết kiểm toán bắt buộc và giới hạn thời gian đọc.
- **Kiểm thử liên quan** — [CHAT-UT-08](testing.md#chat-ut-08), [CHAT-IT-09](testing.md#chat-it-09), [CHAT-CT-09](testing.md#chat-ct-09).

## UC-CHAT-08 — Soạn kịch bản video

- **Tác nhân** — Thành viên đã đăng nhập.
- **Điều kiện trước** — `FLOWCORTEX_COMPOSED_VIDEO_ENABLED=true` (mặc định tắt), cùng công tắc workflow và media ([video theo kịch bản cảnh](../composed-video/README.md)).
- **Luồng chính** —
  1. Thành viên yêu cầu làm video trong cuộc trò chuyện; trợ lý gọi mô hình kịch bản (`FLOWCORTEX_CHAT_SCRIPT_MODELS`, mỗi lần gọi tối đa `FLOWCORTEX_CHAT_SCRIPT_CALL_TIMEOUT` mặc định 40 giây, tổng tối đa 120 giây gồm 1 lần sửa lỗi giới hạn) để tạo **thẻ kịch bản** (1–6 cảnh, tiêu đề 1–120 ký tự, lời tối đa 300 ký tự/cảnh, tối đa 10 ảnh, liệt kê các điều tự giả định và ghi chú giới hạn như nhạc nền/phụ đề/clip AI/khung ngang). Luồng tin hiển thị "Đang soạn kịch bản…" kể cả sau khi tải lại trang.
  2. Thành viên sửa trực tiếp trên thẻ (tên, giọng đọc, lời, nguồn hình, mô tả ảnh, ảnh, thứ tự, thêm/xóa/khôi phục cảnh); thẻ tự lưu sau 800 ms qua `PUT .../cards/{messageId}/script` (chấp nhận cả bản chưa hoàn chỉnh). Thành viên cũng có thể nhờ trợ lý viết bản mới từ chỗ đã sửa, hoặc bấm "Để sau" / "Mở lại" (`PUT .../cards/{messageId}/parked`).
  3. Thành viên bấm xem giá (`POST .../cards/{messageId}/price` với `revision`) để nhận tổng và giá từng bước của đúng bản đã lưu (chưa tạo lượt chạy và chưa trừ credit).
  4. Thành viên bấm **Chạy** (`POST .../cards/{messageId}/confirm` với `revision` và `agreedCredits`). Thẻ chuyển sang `starting` để khóa sửa/gác lại, gọi `ComposedVideos.start` với `requestKey = chat-card:<messageId>` và gắn tin lượt chạy vào hội thoại; sau khi chạy, thẻ đóng băng đúng kịch bản đã chạy.
- **Luồng thay thế** — Trợ lý chỉ hỏi lại một câu nếu hoàn toàn chưa rõ video nói về gì. Mỗi hội thoại có tối đa một thẻ kịch bản mở; thẻ cũ tự gập (và tự mở lại nguyên bản đã sửa nếu sửa tin nhắn đã nhờ đổi). Bấm chạy nhiều lần hoặc bấm lại sau khi lần bắt đầu đứt giữa chừng trả cùng một lượt chạy và không trừ credit hai lần.
- **Ngoại lệ** — Khi công tắc tắt, trợ lý không có công cụ soạn kịch bản. Lưu/xem giá trên phiên bản cũ hoặc thẻ không còn mở trả `409` (`chat-card-changed`). Xem giá bản chưa hợp lệ trả `400` (`chat-card-invalid`); bước chưa có giá bị từ chối ở `card` không đưa tổng. Giá thay đổi khi chạy trả `409` (`chat-card-estimate-changed`) kèm giá mới; ảnh hết hạn/của người khác trả `409` (`chat-card-images-expired`) và giữ thẻ mở để đổi ảnh. Lỗi soạn kịch bản hoàn hạn mức tin và cho **Thử lại**; bấm **Dừng** không để lại thẻ nào.
- **Kết quả** — Thành viên soạn, tinh chỉnh, biết rõ giá trước và khởi chạy đúng một lượt video dọc khớp 100% kịch bản đã duyệt trên thẻ.
- **Kiểm thử liên quan** — [CHAT-UT-11](testing.md#chat-ut-11) đến [CHAT-UT-16](testing.md#chat-ut-16), [CHAT-IT-11](testing.md#chat-it-11), [CHAT-CT-13](testing.md#chat-ct-13) đến [CHAT-CT-16](testing.md#chat-ct-16), [CHAT-MT-02](testing.md#chat-mt-02).

## UC-CHAT-09 — Chạy quy trình từ thẻ do trợ lý đề xuất

- **Tác nhân** — Thành viên.
- **Điều kiện trước** — Trợ lý đã đề xuất thẻ chạy trong cuộc trò chuyện của thành viên.
- **Luồng chính** — Thành viên kiểm tra thông tin và ảnh trên thẻ, chọn **Chạy**. Hệ thống kiểm tra đầu vào rồi tạo lượt chạy hợp lệ.
- **Luồng thay thế** — Nếu tin hiện tại không có ảnh, hệ thống tìm ảnh trước đó theo quy tắc bên dưới.
- **Ngoại lệ** — Khi ảnh không đạt yêu cầu nội dung, thành viên có thể sửa và thử lại. Thẻ đã hết hạn không khởi chạy được.
- **Kết quả** — Lượt chạy được tạo hoặc thẻ hiển thị nguyên nhân từ chối.
- **Ca kiểm thử liên quan** — [Kiểm tra ảnh](testing.md#chat-ut-09), [lỗi trên thẻ](testing.md#chat-ct-10), [tích hợp](testing.md#chat-it-10).

### Quy tắc chọn ảnh và kiểm tra thẻ

- **Ảnh được dùng** — Ảnh của tin đang được trả lời; tin đó không có ảnh thì lấy ảnh của tin mới nhất có ảnh mà thành viên đã gửi trong 20 tin gần nhất mô hình nhìn thấy. Tin đã thay thế và cuộc trò chuyện khác không được dùng. Ảnh có đuôi tệp khác định dạng thật được xin tải lên với đúng đuôi theo nội dung.
- **Số ảnh** — Ad Video nhận 1 đến 3 ảnh, quy trình ảnh khác nhận 1 đến 10. Nút **Chạy** chỉ bật khi đủ ảnh. Ảnh bị từ chối vì nội dung trả `chat-card-invalid` kèm lý do ở `attachments` và giữ nguyên trạng thái thẻ; chỉ ảnh không còn hoặc của người khác mới báo hết hạn.
- **Ad Video MC** — Chưa bắt đầu được từ trò chuyện; trợ lý hướng dẫn sang trang quy trình. Thẻ MC đã lưu từ trước bị từ chối `409` (`chat-card-expired`) trước khi tính giá hay tạo lượt chạy.

## Sơ đồ use case

![Use case trò chuyện thành viên](diagrams/images/use-case.svg)

[Nguồn PlantUML](diagrams/source/use-case.puml)

## Sơ đồ hoạt động

### Sửa tin, hàng đợi và đánh giá

![Hoạt động sửa tin, hàng đợi và đánh giá](diagrams/images/activity.svg)

[Nguồn PlantUML](diagrams/source/activity.puml)

### Quản lý những điều Nodi nhớ

![Hoạt động ghi nhớ](diagrams/images/memory-activity.svg)

[Nguồn PlantUML](diagrams/source/memory-activity.puml)

### Theo dõi lượt chạy và chạy lại bước lỗi

![Hoạt động lượt chạy](diagrams/images/run-activity.svg)

[Nguồn PlantUML](diagrams/source/run-activity.puml)

### Soạn kịch bản video

![Hoạt động soạn kịch bản video](diagrams/images/script-activity.svg)

[Nguồn PlantUML](diagrams/source/script-activity.puml)

### Đọc cuộc trò chuyện có kiểm soát

![Hoạt động đọc có kiểm soát](diagrams/images/admin-log-activity.svg)

[Nguồn PlantUML](diagrams/source/admin-log-activity.puml)

## Sơ đồ tuần tự

![Tuần tự sửa tin, thẻ kịch bản video và đọc nhật ký có kiểm soát](diagrams/images/sequence.svg)

[Nguồn PlantUML](diagrams/source/sequence.puml)

## Sơ đồ lớp miền

![Các lớp miền của trò chuyện thành viên](diagrams/images/domain-class.svg)

Sơ đồ mô tả tin nhắn lưu trữ (`ConversationStore.StoredMessage`), đánh giá (`ConversationStore.Feedback`), phiên đọc kiểm soát (`ConversationLog.OpenRead`), điều ghi nhớ (`MemoryFactStore.Fact`), thẻ kịch bản video (`ScriptCard` và các cảnh `ScriptCard.Scene`). [Nguồn PlantUML](diagrams/source/domain-class.puml) · [ERD](../../ERD.md#tin-nhắn-trò-chuyện-và-đánh-giá-v20261109001-v20261223300--v20261223301-v20261223400)

## Kiểm thử

Danh mục chi tiết từng ca kiểm thử Unit, Integration, Component và Thủ công nằm tại [testing.md](testing.md):

- **Unit test (backend):** [CHAT-UT-01](testing.md#chat-ut-01) đến [CHAT-UT-16](testing.md#chat-ut-16) (tiêu biểu: [Lưu lý do đánh giá đã cắt khoảng trắng và xóa khi gỡ đánh giá](../../../backend/modules/chat/src/test/java/com/flowcortex/chat/web/MessageControllerTest.java#L74)).
- **Integration test (backend):** [CHAT-IT-01](testing.md#chat-it-01) đến [CHAT-IT-11](testing.md#chat-it-11).
- **Component test (frontend & admin):** [CHAT-CT-01](testing.md#chat-ct-01) đến [CHAT-CT-16](testing.md#chat-ct-16).
- **Nghiệm thu thủ công:** [CHAT-MT-01](testing.md#chat-mt-01), [CHAT-MT-02](testing.md#chat-mt-02).
