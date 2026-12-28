# Trò chuyện: sửa tin, hàng đợi, nháp, đánh giá, chỉ dẫn, ghi nhớ, lượt chạy và kịch bản video

Trong một cuộc trò chuyện (`/chat/:conversationId`), thành viên sửa tin đã gửi để hỏi lại từ đó, viết tiếp trong lúc trợ lý đang trả lời, giữ nháp đang soạn, chấm điểm câu trả lời, theo dõi lượt chạy và chạy lại bước lỗi. Ở `/chat/profile` họ xem mọi thứ Nodi biết về mình và viết chỉ dẫn riêng; ở `/chat/memory` họ quản lý những điều Nodi nhớ. Các thao tác này không có cờ riêng: chúng theo công tắc trò chuyện sẵn có (`flowcortex.chat.enabled` và công tắc trong trang quản trị). Đánh giá vẫn dùng được khi việc gửi tin đang tạm tắt.

![Use case](diagrams/images/use-case.svg)

[Nguồn PlantUML](diagrams/source/use-case.puml)

## UC-CHAT-01 — Đánh giá câu trả lời

- **Tác nhân** — Chủ cuộc trò chuyện. Cuộc trò chuyện của người khác trả `404`.
- **Luồng chính** — Nút "Câu trả lời tốt" hoặc "Câu trả lời chưa tốt" dưới một câu trả lời đã xong hoặc đã dừng lưu ngay (`PUT .../messages/{messageId}/feedback`). Sau đó thành viên có thể thêm lý do, tối đa 500 ký tự.
- **Đổi và bỏ** — Bấm nút còn lại đổi đánh giá và bỏ lý do cũ. Bấm lại nút đang chọn xóa đánh giá (`DELETE`, gọi lặp lại vẫn trả `204`). Mỗi thành viên có đúng một đánh giá cho mỗi tin.
- **Từ chối** — `409` `chat-message-not-rateable` khi tin không phải câu trả lời dạng văn bản, chưa xong, bị lỗi hoặc đã bị thay thế.
- **Phạm vi** — Quản trị viên chỉ thấy đánh giá khi đọc một cuộc trò chuyện theo [UC-CHAT-07](#uc-chat-07--quản-trị-viên-đọc-cuộc-trò-chuyện-có-kiểm-soát); chưa có báo cáo tổng hợp đánh giá.

## UC-CHAT-02 — Sửa tin đã gửi

- **Luồng chính** — "Sửa" trên tin của mình mở ô soạn tại chỗ. Gửi lại (`POST .../messages/{messageId}/edit`, cần `Idempotency-Key`) lưu một tin mới, đánh dấu tin cũ và mọi tin phía sau là đã thay thế (`superseded_at`), rồi bắt đầu câu trả lời mới. Lượt sửa tính vào hạn mức như một lần gửi. Ảnh đính kèm của tin cũ được gửi lại nguyên vẹn.
- **Tin đã thay thế** — Vẫn nằm trong cơ sở dữ liệu nhưng không xuất hiện trong luồng tin, dòng xem trước, tìm kiếm, ngữ cảnh gửi cho mô hình và phần Nodi học để ghi nhớ. Điều Nodi đã học trước lúc sửa không bị thu hồi. Lượt chạy đã bắt đầu từ một thẻ bị ẩn vẫn tiếp tục và xem được ở `/runs`.
- **Thẻ chạy đã thay thế** — Không xác nhận, sửa hay bắt đầu được nữa (`404`), kể cả khi lượt sửa tin và lượt xác nhận diễn ra cùng lúc. Nếu lượt sửa đến sau khi việc xác nhận đã được chấp nhận, lượt chạy vẫn bắt đầu và chỉ hiện ở `/runs`.
- **Tiêu đề** — Sửa tin đầu tiên thì tiêu đề tự đặt đổi theo nội dung mới. Tiêu đề do thành viên tự đặt được giữ nguyên.
- **Từ chối** — `409` `chat-turn-in-progress` khi đang có câu trả lời chạy; `409` `chat-message-not-editable` khi tin là của trợ lý hoặc đã bị thay thế; `429` khi hết hạn mức. Mọi từ chối giữ nguyên luồng tin.

## UC-CHAT-03 — Hàng đợi tin và nháp

- **Xếp hàng** — Khi trợ lý đang trả lời, nút gửi đổi thành "Xếp hàng". Hàng đợi giữ tối đa 5 tin, mỗi tin bỏ được cho tới khi bắt đầu gửi.
- **Gửi lần lượt** — Câu trả lời xong hoặc bị dừng thì tin đầu tiên được gửi; tin kế tiếp chờ câu trả lời của tin đó.
- **Giữ lại** — Câu trả lời lỗi, hoặc máy chủ từ chối một tin trong hàng, thì hàng đợi dừng và hiện lý do. "Gửi tiếp" gửi tin đầu tiên; thử lại câu trả lời lỗi thành công cũng cho hàng đợi chạy tiếp.
- **Nháp** — Ô soạn giữ nháp riêng cho từng cuộc trò chuyện và cho cuộc trò chuyện mới, và xóa nháp khi gửi. Ảnh đang đính kèm không nằm trong nháp.
- **Nơi lưu** — `sessionStorage` của thẻ trình duyệt, theo từng tài khoản: còn sau khi tải lại trang, mất khi đóng thẻ, và bị xóa khi đăng xuất hoặc đổi tài khoản. Hàng đợi chỉ gửi khi cuộc trò chuyện đang mở. Mỗi tin mang sẵn `Idempotency-Key`, nên tải lại giữa lúc gửi không tạo lượt trùng. Hàng đợi và nháp gắn với tài khoản đã tạo ra chúng: đăng xuất hoặc đổi tài khoản giữa lúc gửi thì phần còn lại không được gửi và không được lưu cho tài khoản mới.

![Hoạt động](diagrams/images/activity.svg)

[Nguồn PlantUML](diagrams/source/activity.puml)

## UC-CHAT-04 — Nodi biết gì về bạn

- **Trang** — `/chat/profile` liệt kê mọi thông tin về thành viên mà Nodi dùng khi trả lời: chỉ dẫn riêng, câu trả lời lúc bắt đầu, giai đoạn sử dụng và những điều được nhớ. Mỗi phần có chỗ sửa; giai đoạn được suy ra từ phần bắt đầu và các lần chạy nên trang chỉ dẫn tới `/runs`.
- **Chỉ dẫn riêng** — Tối đa 1500 ký tự (`PUT /api/v1/chat/profile/instructions`), có hiệu lực từ câu trả lời tiếp theo. Lưu ô trống là xóa. Chữ gõ thêm trong lúc đang lưu được giữ lại để lưu lần sau.
- **Điều đang dùng** — Mỗi câu trả lời chỉ dùng những điều thay đổi gần đây nhất (`flowcortex.chat.memory.facts-per-turn`, mặc định 50; API trả về ở `factsPerTurn`). Khi có nhiều hơn, trang tách riêng phần đang dùng và phần vẫn nhớ nhưng chưa dùng.
- **Đổi tài khoản** — Khi một tài khoản khác được dùng trên cùng thẻ trình duyệt, trang này và `/chat/memory` bắt đầu lại từ đầu; chữ đang gõ và hộp xác nhận của người trước không còn.
- **An toàn** — Chỉ dẫn vào prompt dưới dạng dữ liệu của thành viên, nằm giữa hai dấu phân cách, không phải quy tắc hệ thống. Dấu phân cách do thành viên tự gõ bị loại bỏ. Nội dung không được ghi vào log.
- **Công tắc ghi nhớ** — Không ảnh hưởng tới chỉ dẫn và câu trả lời lúc bắt đầu, chỉ ảnh hưởng tới những điều được nhớ.

## UC-CHAT-05 — Quản lý những điều Nodi nhớ

Phần học chạy khi `flowcortex.chat.memory.enabled` bật (mặc định tắt). Trang `/chat/memory` xem và sửa được cả khi công tắc này tắt.

- **Chủ đề** — Thương hiệu, khán giả, phong cách, nội dung, cách làm việc và khác. Mô hình xếp chủ đề khi học. Khi học lại, Nodi chỉ điền chủ đề cho điều đang ở nhóm "Khác", không chuyển nhóm đã có.
- **Sửa** — Tên tối đa 80 ký tự, nội dung tối đa 300 ký tự. Email và số điện thoại bị từ chối, giống như khi Nodi tự học. Tin nhắn cũ hơn lần sửa hoặc khôi phục gần nhất không bao giờ ghi đè hay xóa điều đó, dù lượt học chạy muộn hơn; tin nhắn mới hơn vẫn có thể cập nhật. Lượt học gặp cả hai loại tin thì dừng ở thời điểm sửa và học phần sau trong lượt kế tiếp.
- **Bản trước** — Mỗi lần nội dung thay đổi, bản cũ được giữ lại, tối đa 20 bản gần nhất. Khôi phục một bản cũng giữ lại bản vừa bị thay.
- **Xóa** — Xóa một điều là xóa luôn mọi bản trước của nó. Các tin nhắn đã gửi trước lúc xóa không được học lại.
- **Tải về** — `GET /api/v1/chat/memory/export` trả tệp JSON gồm mọi điều được nhớ và các bản trước.
- **Công tắc của thành viên** — Khi tắt, Nodi ngừng học và ngừng dùng những điều đã nhớ, kể cả ở các tính năng khác đọc qua `MemberMemory`. Những điều đã có được giữ nguyên. Lượt học đang chạy bị bỏ kết quả, và những gì nói trong lúc tắt không được học lại khi bật.
- **Quyền** — Điều hoặc bản trước của người khác trả `404`, giống như không tồn tại.

![Hoạt động ghi nhớ](diagrams/images/memory-activity.svg)

[Nguồn PlantUML](diagrams/source/memory-activity.puml)

## UC-CHAT-06 — Theo dõi lượt chạy và chạy lại bước lỗi

- **Theo dõi** — Thẻ lượt chạy hiện trạng thái từng bước và cập nhật theo sự kiện `run.updated`. Bước lỗi hiện lý do và gợi ý xử lý. Liên kết tới trang lượt chạy luôn có.
- **Lượt đã kết thúc** — Thẻ chỉ hiện trạng thái, lấy từ một lần đọc lịch sử chạy cho cả cuộc trò chuyện. Các bước chỉ tải khi bấm "Xem các bước". Lượt không có trong kết quả đó, hoặc khi không đọc được lịch sử, thì tải các bước ngay.
- **Chạy lại bước** — "Chạy lại bước này" hiện giá ước tính và chờ xác nhận. Khi xác nhận, giá được đọc lại: nếu đã đổi thì thẻ hiện giá mới và chờ bấm lần nữa. Sau đó thẻ gọi `POST /api/v1/runs/{id}/steps/{stepId}/retry`. Thiếu Credit thì hiện từ chối, kèm "Vẫn chạy" nếu số dư còn dương.
- **Khi không có nút** — Lỗi mà chạy lại không khắc phục được, bước chờ người duyệt, lượt đã hủy, và lượt Ad Video (theo cùng quy tắc với trang lượt chạy).
- **Thẻ đã thay thế** — Sửa tin làm thẻ lượt chạy phía sau biến mất khỏi luồng tin cùng mọi thao tác của nó; lượt chạy vẫn xem được ở `/runs`.

![Hoạt động lượt chạy](diagrams/images/run-activity.svg)

[Nguồn PlantUML](diagrams/source/run-activity.puml) · [Kiểm thử](testing.md)

## Thẻ chạy do trợ lý đề xuất

- **Ảnh được dùng** — Ảnh của tin đang được trả lời; tin đó không có ảnh thì lấy ảnh của tin mới nhất có ảnh mà thành viên đã gửi, trong 20 tin gần nhất mô hình nhìn thấy. Thành viên trả lời thêm bằng chữ không phải đính kèm lại. Tin đã thay thế và cuộc trò chuyện khác không được dùng.
- **Số ảnh** — Ad Video nhận 1 đến 3 ảnh, quy trình ảnh khác nhận 1 đến 10. Nút "Chạy" chỉ bật khi đủ ảnh.
- **Ad Video MC** — Chưa bắt đầu được từ trò chuyện. Trợ lý nói rõ và chỉ thành viên tới trang của quy trình. Thẻ MC đã lưu từ trước bị từ chối với `409` `chat-card-expired`, không tạo lượt chạy và không trừ Credit; "Hỏi lại" đưa thành viên về câu trả lời đó.

## UC-CHAT-08 — Soạn kịch bản video

Thành viên nhờ làm một video; trợ lý viết kịch bản từ lời và ảnh của họ rồi đưa ra một **thẻ kịch bản** để đọc, sửa, xem giá và chạy. Soạn kịch bản và xem giá không tạo lượt chạy và không trừ Credit; chỉ nút chạy trên thẻ mới bắt đầu lượt chạy, trợ lý không tự chạy.

- **Điều kiện** — Chỉ có khi `FLOWCORTEX_COMPOSED_VIDEO_ENABLED` bật (mặc định tắt), cùng công tắc workflow và media ([video theo kịch bản cảnh](../composed-video/README.md)). Khi tắt, trợ lý không có công cụ này và trò chuyện hoạt động như cũ.
- **Hỏi lại** — Chỉ khi chưa biết video nói về gì, và chỉ một câu. Thiếu tên, giá hay chi tiết thì vẫn soạn.
- **Giới hạn** — 1 đến 6 cảnh, tên 1 đến 120 ký tự, lời đọc tối đa 300 ký tự mỗi cảnh, thẻ chứa tối đa 10 ảnh. Kịch bản của mô hình sai giới hạn được gọi lại một lần; vẫn sai thì báo lỗi. Cả hai lần gọi nằm trong 120 giây.
- **Điều tự giả định** — Thẻ liệt kê những gì trợ lý tự giả định, và với video kinh doanh thêm mọi con số trong lời đọc không có trong tin của thành viên. Đây là cảnh báo, không cần đánh dấu. Mục biến mất khi lời đọc không còn chữ đó, trở lại khi chữ trở lại (ví dụ hoàn tác xoá cảnh), và theo sang bản mới nếu bản mới còn giữ chữ đó. Mã nguồn không phát hiện được thông tin bịa không phải con số, nên thẻ luôn nhắc kiểm tra giá, địa chỉ, giờ mở cửa và ưu đãi.
- **Chưa làm được** — Nhạc nền, phụ đề, clip AI và khung ngang được ghi rõ trên thẻ khi thành viên yêu cầu; xin quá 6 cảnh cũng vậy.
- **Sửa trên thẻ** — Tên, giọng đọc, lời, nguồn hình, mô tả ảnh, ảnh, thứ tự, thêm, xoá và khôi phục cảnh vừa xoá. Thẻ tự lưu 800 ms sau lần sửa cuối (`PUT .../cards/{messageId}/script`) và nhận cả bản chưa xong. Bản lưu dựa trên phiên bản cũ, hoặc thẻ không còn mở, bị từ chối với `409` `chat-card-changed`; không có gì bị ghi đè.
- **Đổi bằng lời** — Trợ lý viết bản mới từ thẻ hiện tại, gồm cả chỗ thành viên đã sửa. Mỗi cuộc trò chuyện có nhiều nhất một thẻ kịch bản đang mở; thẻ cũ gập thành một dòng. Sửa chính tin đã nhờ đổi thì bản mới bị thay cùng tin đó và thẻ trước mở lại, còn nguyên chỗ đã sửa.
- **Gác lại** — "Để sau" và "Mở lại" (`PUT .../cards/{messageId}/parked`). Mở lại một thẻ sẽ gập thẻ đang mở. Trợ lý không nhắc lại thẻ đã gác trừ khi thành viên nói tới video.
- **Xem giá** — `POST .../cards/{messageId}/price` trả tổng và giá từng bước của đúng bản đã lưu (`revision`). Kịch bản chưa chạy được bị từ chối với `400` `chat-card-invalid`, nêu `title`, `scenes` hoặc `card`. Khi có bước chưa định được giá, cả xem giá lẫn chạy đều bị từ chối ở `card` và không đưa ra tổng nào. Thẻ không còn mở hoặc phiên bản cũ nhận `409` `chat-card-changed`.
- **Chạy** — `POST .../cards/{messageId}/confirm` cần `revision` và `agreedCredits` (tổng thành viên đã đồng ý), và chạy từ thẻ đã lưu. Bấm nhiều lần, kể cả cùng lúc, chỉ có một lượt chạy và một tin lượt chạy. Giá đã đổi thì trả `409` `chat-card-estimate-changed` kèm giá mới. Ảnh không còn hoặc của người khác thì trả `409` `chat-card-images-expired`; thẻ vẫn mở để đổi ảnh. Thiếu Credit xử lý như thẻ chạy khác. Cả ba trường hợp không tạo lượt chạy và không trừ Credit. Trong lúc bắt đầu, thẻ được giữ (`starting`): không sửa, gác lại hay thay được, nên kịch bản trên thẻ luôn đúng với video. Nếu lần bắt đầu đứt giữa chừng, thẻ vẫn được giữ và bấm Chạy lần nữa sẽ nhận đúng lượt chạy đó, không trừ Credit hai lần.
- **Sau khi chạy** — Thẻ giữ đúng kịch bản đã chạy, không sửa, gác lại hay bị bản mới gập được nữa. Video không lời bỏ mọi lời đọc còn ghi trên thẻ; mỗi cảnh chỉ dùng nguồn hình đang chọn.
- **Chờ, lỗi, dừng** — Luồng tin ghi "Đang soạn kịch bản…", kể cả sau khi tải lại trang. Lỗi thì ghi rõ chưa trừ Credit, hoàn hạn mức tin và có "Thử lại". "Dừng" không để lại thẻ nào.
- **Mô hình** — `FLOWCORTEX_CHAT_SCRIPT_MODELS` (danh sách, mô hình sau dự phòng cho mô hình trước) và `FLOWCORTEX_CHAT_SCRIPT_CALL_TIMEOUT` (mặc định 40 giây).
- **Đủ 10 ảnh** — Thẻ nói rõ và cho bỏ ảnh đang chọn để đính kèm ảnh khác. Ảnh mới gửi trong trò chuyện thay những ảnh cũ mà không cảnh nào dùng.
- **Ảnh xem trước** — Chỉ ảnh vừa đính trên thẻ trong lần mở trang này hiện hình; ảnh khác hiện biểu tượng và tên tệp.

![Hoạt động soạn kịch bản video](diagrams/images/script-activity.svg)

[Nguồn PlantUML](diagrams/source/script-activity.puml) · [Kiểm thử](testing.md)

## UC-CHAT-07 — Quản trị viên đọc cuộc trò chuyện có kiểm soát

- **Điều kiện** — Cờ `FLOWCORTEX_CHAT_ADMIN_LOG_ENABLED` bật (mặc định tắt; khi tắt API trả `503` `chat-log-disabled`) và người gọi có quyền `chat.conversation.view`. Quyền này không được gán sẵn cho vai trò nào; vai trò quản trị tối cao có mọi quyền nên vẫn đọc được khi cờ bật.
- **Tìm** — Trang **Trò chuyện > Nhật ký hội thoại** (`/chat/conversations`) nhận đúng email, ID thành viên hoặc ID hội thoại. Không tìm theo nội dung; kết quả không hiện tiêu đề. Người đọc thiếu quyền `user.account.view_pii` vẫn tìm được bằng đúng email nhưng chỉ thấy email đã che, cả trong kết quả lẫn khi mở hội thoại. Từ khóa tìm và lý do đọc đi trong thân `POST`, không nằm trên địa chỉ, nên không vào log truy cập của máy chủ web.
- **Đọc** — Nhập lý do từ 10 đến 500 ký tự. Dòng audit `chat_conversation.read` (ai đọc, của ai, cuộc nào, lý do) được ghi trước; ghi lỗi thì trả `503` và không trả nội dung. Mỗi lần mở là một dòng audit.
- **Từng trang** — Nội dung trả 50 tin mỗi trang. Trang sau cần mã của lần đọc đã ghi, đúng người đọc và đúng cuộc trò chuyện, trong vòng một giờ; thiếu một trong các điều đó trả `404` `chat-log-read-ended` và phải nhập lý do lại.
- **Hiển thị** — Tin đã thay thế và đánh giá có nhãn riêng. Chỉ đọc, không có nút xuất.

![Đọc có kiểm soát](diagrams/images/admin-log-activity.svg)

[Nguồn PlantUML](diagrams/source/admin-log-activity.puml)
