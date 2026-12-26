# Kiểm thử trò chuyện thành viên

Danh mục ca tiêu biểu cho [UC-CHAT-01](README.md#uc-chat-01--đánh-giá-câu-trả-lời) đến [UC-CHAT-08](README.md#uc-chat-08--soạn-kịch-bản-video). Ghi kết quả theo [hướng dẫn kiểm thử](../../TESTING.md).

## Unit test

### CHAT-UT-01

- **Use case:** UC-CHAT-01
- **Mục tiêu:** Cắt khoảng trắng lý do đánh giá, xóa lý do khi gỡ đánh giá và từ chối `verdict` lạ hoặc lý do vượt quá 500 ký tự trên đúng trường.
- **Điều kiện & dữ liệu:** `MessageController` với các yêu cầu `RatingRequest` hợp lệ và biên lỗi.
- **Bước:** Gọi `rate` với lý do có khoảng trắng, lý do trống, `verdict` sai và lý do > 500 ký tự.
- **Kết quả mong đợi:** Lưu đúng giá trị đã cắt, xóa khi rỗng và trả lỗi đúng tên trường vi phạm.
- **Bằng chứng:** [`MessageControllerTest`](../../../backend/modules/chat/src/test/java/com/flowcortex/chat/web/MessageControllerTest.java#L74).

### CHAT-UT-02

- **Use case:** UC-CHAT-02
- **Mục tiêu:** Thứ tự sửa tin thay thế tin cũ cùng các tin phía sau rồi bắt đầu lượt mới tính hạn mức; từ chối khi đang có câu trả lời phát trực tuyến.
- **Điều kiện & dữ liệu:** `TurnService` với hội thoại tĩnh và hội thoại đang `streaming`.
- **Bước:** Chạy `anEditReplacesTheMessageAndEverythingAfterItThenStartsAChargedTurn` và `anEditWhileAnAnswerStreamsIsRefusedAndReplacesNothing`.
- **Kết quả mong đợi:** Luồng sửa đánh dấu thay thế chuẩn xác và từ chối nguyên trạng khi đang trả lời.
- **Bằng chứng:** [`TurnServiceTest`](../../../backend/modules/chat/src/test/java/com/flowcortex/chat/turn/TurnServiceTest.java).

### CHAT-UT-03

- **Use case:** UC-CHAT-02
- **Mục tiêu:** Tin nhắn đã bị thay thế (`superseded_at`) không được gửi cho mô hình học ghi nhớ nhưng con trỏ quét vẫn đi qua được.
- **Điều kiện & dữ liệu:** Lô tin nhắn chứa hàng đã thay thế trong `PassBatchTest`.
- **Bước:** Chạy `rowsAnEditReplacedAreSkippedButExamined`.
- **Kết quả mong đợi:** Bỏ qua nội dung đã thay thế và cập nhật vị trí đã quét.
- **Bằng chứng:** [`PassBatchTest`](../../../backend/modules/chat/src/test/java/com/flowcortex/chat/memory/PassBatchTest.java).

### CHAT-UT-04

- **Use case:** UC-CHAT-04
- **Mục tiêu:** Kiểm soát giới hạn 1.500 ký tự chỉ dẫn riêng và đóng gói khối dữ liệu thành viên trong prompt an toàn trước dấu phân cách giả.
- **Điều kiện & dữ liệu:** Các yêu cầu lưu chỉ dẫn và dữ liệu hồ sơ thành viên.
- **Bước:** Kiểm tra `MemberProfileControllerTest` và `MemberBlockTest`.
- **Kết quả mong đợi:** Chặn chỉ dẫn quá giới hạn và vô hiệu hóa dấu phân cách trong nội dung người dùng.
- **Bằng chứng:** [`MemberProfileControllerTest`](../../../backend/modules/chat/src/test/java/com/flowcortex/chat/web/MemberProfileControllerTest.java) · [`MemberBlockTest`](../../../backend/modules/chat/src/test/java/com/flowcortex/chat/personal/MemberBlockTest.java).

### CHAT-UT-05

- **Use case:** UC-CHAT-05
- **Mục tiêu:** Lưu bản cũ thành phiên bản khi nội dung thay đổi, giữ nguyên chủ đề đã có và không để lượt học cũ ghi đè điều thành viên vừa sửa.
- **Điều kiện & dữ liệu:** `MemoryFactStore` với thay đổi từ lượt học và chỉnh sửa song song của thành viên.
- **Bước:** Chạy `aLearnedChangeKeepsTheOldTextAsAVersionAndTheTopicTheFactAlreadyHas` và `aFactTheMemberRewroteAfterThePassReadItIsLeftAlone`.
- **Kết quả mong đợi:** Bảo toàn lịch sử phiên bản, chủ đề và nội dung thành viên vừa chỉnh sửa.
- **Bằng chứng:** [`MemoryFactStoreTest`](../../../backend/modules/chat/src/test/java/com/flowcortex/chat/memory/MemoryFactStoreTest.java).

### CHAT-UT-06

- **Use case:** UC-CHAT-05
- **Mục tiêu:** Từ chối sửa điều ghi nhớ khi vượt giới hạn độ dài tên (80) / nội dung (300), sai chủ đề hoặc chứa email/số điện thoại.
- **Điều kiện & dữ liệu:** Các mẫu chỉnh sửa hợp lệ và vi phạm trong `FactEditTest`.
- **Bước:** Chạy kiểm tra xác thực `FactEditTest`.
- **Kết quả mong đợi:** Trả lỗi đúng từng trường vi phạm.
- **Bằng chứng:** [`FactEditTest`](../../../backend/modules/chat/src/test/java/com/flowcortex/chat/memory/FactEditTest.java).

### CHAT-UT-07

- **Use case:** UC-CHAT-05
- **Mục tiêu:** Lượt học dừng tại mốc thời điểm thành viên sửa để nhường tin mới hơn cho lượt kế tiếp; chỉ tin mới hơn lần sửa cuối mới cập nhật hoặc xóa được điều đó.
- **Điều kiện & dữ liệu:** Dòng tin nhắn nằm trước và sau mốc sửa của thành viên.
- **Bước:** Kiểm tra `PassBatchTest` và `MemoryFactStoreTest`.
- **Kết quả mong đợi:** Tin cũ không ghi đè chỉnh sửa của thành viên; kết quả học trùng chữ thành viên giữ nguyên `source = member`.
- **Bằng chứng:** [`PassBatchTest`](../../../backend/modules/chat/src/test/java/com/flowcortex/chat/memory/PassBatchTest.java) · [`MemoryFactStoreTest`](../../../backend/modules/chat/src/test/java/com/flowcortex/chat/memory/MemoryFactStoreTest.java).

### CHAT-UT-08

- **Use case:** UC-CHAT-07
- **Mục tiêu:** Ghi bản ghi audit `chat_conversation.read` bắt buộc trước khi tải bất kỳ tin nhắn nào; nếu ghi audit lỗi thì không tải tin; đọc trang tiếp theo yêu cầu phiên đọc hợp lệ và không ghi thêm dòng audit thứ hai.
- **Điều kiện & dữ liệu:** `AdminChatLogController` với mock `AdminReadAudit` và `ConversationLog`.
- **Bước:** Chạy ba ca kiểm thử trong `AdminChatLogControllerTest`.
- **Kết quả mong đợi:** Thứ tự gọi `audit.recordOrRefuse` luôn đi trước `log.page`, lỗi audit chặn đọc hoàn toàn.
- **Bằng chứng:** [`AdminChatLogControllerTest`](../../../backend/modules/chat/src/test/java/com/flowcortex/chat/web/AdminChatLogControllerTest.java#L75).

### CHAT-UT-09

- **Use case:** UC-CHAT-09 — Thẻ chạy đề xuất
- **Mục tiêu:** Ảnh bị từ chối vì nội dung trả `chat-card-invalid` kèm lý do ở `attachments` và giữ nguyên trạng thái thẻ; chỉ ảnh không còn hoặc thuộc người khác mới báo hết hạn.
- **Điều kiện & dữ liệu:** `CardService` với phản hồi từ chối ảnh và lỗi phát hành.
- **Bước:** Chạy các ca xác nhận thẻ ảnh trong `CardServiceTest`.
- **Kết quả mong đợi:** Phân biệt rõ lỗi nội dung ảnh với ảnh hết hạn, giữ trạng thái thẻ an toàn.
- **Bằng chứng:** [`CardServiceTest`](../../../backend/modules/chat/src/test/java/com/flowcortex/chat/cards/CardServiceTest.java).

### CHAT-UT-10

- **Use case:** UC-CHAT-09 — Thẻ chạy đề xuất
- **Mục tiêu:** Trợ lý không đề xuất thẻ Ad Video MC mà hướng dẫn tới trang quy trình; thẻ MC đã lưu trước đó bị từ chối `409 chat-card-expired` trước khi định giá hay khởi chạy; thẻ Ad Video Showroom vẫn chạy bình thường.
- **Điều kiện & dữ liệu:** `ChatTools` và `CardService` với mẫu MC và Showroom.
- **Bước:** Chạy kiểm tra công cụ và xác nhận thẻ trong `ChatToolsTest`, `CardServiceTest`.
- **Kết quả mong đợi:** Chặn hoàn toàn khởi chạy thẻ MC từ chat và bảo toàn luồng Showroom.
- **Bằng chứng:** [`ChatToolsTest`](../../../backend/modules/chat/src/test/java/com/flowcortex/chat/tools/ChatToolsTest.java) · [`CardServiceTest`](../../../backend/modules/chat/src/test/java/com/flowcortex/chat/cards/CardServiceTest.java).

### CHAT-UT-11

- **Use case:** UC-CHAT-08
- **Mục tiêu:** Kiểm tra biên kịch bản trong `VideoScriptWriter`: một lần gọi sửa lỗi giới hạn, phát hiện con số giả định không có trong lời thành viên, dừng/hết giờ cắt cuộc gọi và không gửi mã ảnh cho mô hình.
- **Điều kiện & dữ liệu:** Các phản hồi mô hình biên trong `VideoScriptWriterTest`.
- **Bước:** Chạy bộ kiểm thử `VideoScriptWriterTest`.
- **Kết quả mong đợi:** Áp dụng đúng toàn bộ giới hạn, cơ chế sửa một lần và gắn giả định.
- **Bằng chứng:** [`VideoScriptWriterTest`](../../../backend/modules/chat/src/test/java/com/flowcortex/chat/script/VideoScriptWriterTest.java).

### CHAT-UT-12

- **Use case:** UC-CHAT-08
- **Mục tiêu:** Mỗi lần soạn lưu đúng một thẻ; thiếu chủ đề, lỗi hoặc dừng không lưu thẻ; bản sửa bằng lời bắt đầu từ nội dung thành viên vừa chỉnh trên thẻ.
- **Điều kiện & dữ liệu:** `ScriptTool` với các trạng thái cuộc gọi mô hình và thẻ hiện có.
- **Bước:** Chạy `ScriptToolTest`.
- **Kết quả mong đợi:** Không để lại thẻ rác khi lỗi/dừng và bảo toàn phần thành viên đã sửa.
- **Bằng chứng:** [`ScriptToolTest`](../../../backend/modules/chat/src/test/java/com/flowcortex/chat/tools/ScriptToolTest.java).

### CHAT-UT-13

- **Use case:** UC-CHAT-08
- **Mục tiêu:** Tự lưu chấp nhận bản nháp chưa hoàn chỉnh, từ chối vượt giới hạn cứng đúng trường, trả `409` khi `revision` cũ và thao tác gác lại lũy đẳng.
- **Điều kiện & dữ liệu:** `ScriptCardService` với bản nháp hợp lệ, quá biên và `revision` cũ.
- **Bước:** Chạy kiểm tra lưu và gác lại trong `ScriptCardServiceTest`.
- **Kết quả mong đợi:** Bảo toàn tính nhất quán `revision` và trạng thái thẻ.
- **Bằng chứng:** [`ScriptCardServiceTest`](../../../backend/modules/chat/src/test/java/com/flowcortex/chat/cards/ScriptCardServiceTest.java).

### CHAT-UT-14

- **Use case:** UC-CHAT-08
- **Mục tiêu:** Hiển thị trạng thái "đang soạn kịch bản", hoàn hạn mức tin khi soạn lỗi, kết thúc đúng trạng thái khi bấm dừng hoặc hết giờ và mời thành viên đọc thẻ khi hoàn tất.
- **Điều kiện & dữ liệu:** `TurnRunner` chạy công cụ soạn kịch bản ở các nhánh thành công, lỗi, dừng và timeout.
- **Bước:** Chạy các ca kịch bản trong `TurnRunnerTest`.
- **Kết quả mong đợi:** Trạng thái dòng tin và hoàn hạn mức khớp từng tình huống.
- **Bằng chứng:** [`TurnRunnerTest`](../../../backend/modules/chat/src/test/java/com/flowcortex/chat/turn/TurnRunnerTest.java).

### CHAT-UT-15

- **Use case:** UC-CHAT-08
- **Mục tiêu:** Chuyển đổi thẻ kịch bản sang `ComposedVideoPlan` chuẩn xác cho trường hợp không lời, cảnh dùng ảnh, cảnh vẽ ảnh và nêu đúng trường thiếu khi chưa thể chạy.
- **Điều kiện & dữ liệu:** Các `ScriptCard` hoàn chỉnh và thiếu trường trong `ScriptPlanTest`.
- **Bước:** Gọi `ScriptPlan.of(...)`.
- **Kết quả mong đợi:** Ánh xạ chính xác hoặc báo lỗi đúng trường (`title`, `scenes`, `card`).
- **Bằng chứng:** [`ScriptPlanTest`](../../../backend/modules/chat/src/test/java/com/flowcortex/chat/cards/ScriptPlanTest.java).

### CHAT-UT-16

- **Use case:** UC-CHAT-08
- **Mục tiêu:** Xem giá và chạy thẻ kịch bản: báo giá đúng bản đã lưu, từ chối khi bước thiếu giá/phiên bản cũ/giá đổi, giữ thẻ mở khi ảnh hết hạn, không cho gác lại thẻ đã chạy và bấm lại trả cùng lượt chạy.
- **Điều kiện & dữ liệu:** `ScriptCardService` và `CardService` với các trạng thái `pending`, `parked`, `replaced`, `started`.
- **Bước:** Chạy `ScriptCardServiceTest` và các ca `aScript...` trong `CardServiceTest`.
- **Kết quả mong đợi:** Không tạo lượt chạy hay trừ credit khi bị từ chối; báo giá và khởi chạy nhất quán với `revision`.
- **Bằng chứng:** [`ScriptCardServiceTest`](../../../backend/modules/chat/src/test/java/com/flowcortex/chat/cards/ScriptCardServiceTest.java#L65) · [`CardServiceTest`](../../../backend/modules/chat/src/test/java/com/flowcortex/chat/cards/CardServiceTest.java).

## Component test

### CHAT-CT-01

- **Use case:** UC-CHAT-01, UC-CHAT-02
- **Mục tiêu:** Thao tác nút đánh giá, ô nhập lý do, ô sửa tin tại chỗ, phím Escape và quản lý tiêu điểm bàn phím.
- **Điều kiện & dữ liệu:** Thành phần `MessageActions`.
- **Bước:** Chạy bộ kiểm thử `MessageActions.test.tsx`.
- **Kết quả mong đợi:** Tương tác chuột và bàn phím hoạt động chuẩn, đóng mở và trả tiêu điểm chính xác.
- **Bằng chứng:** [`MessageActions.test.tsx`](../../../frontend/src/features/chat/MessageActions.test.tsx).

### CHAT-CT-02

- **Use case:** UC-CHAT-03
- **Mục tiêu:** Hàng đợi gửi đúng thứ tự tối đa 5 tin, cho phép bỏ tin, dừng khi lỗi/từ chối, gửi lại bằng cùng `Idempotency-Key`, giữ nháp khi mở lại và xóa sạch khi đăng xuất hoặc đổi tài khoản giữa lúc gửi.
- **Điều kiện & dữ liệu:** Thành phần `SendQueue`.
- **Bước:** Chạy `SendQueue.test.tsx`.
- **Kết quả mong đợi:** Không tạo lượt trùng, không rò rỉ tin chờ sang tài khoản khác.
- **Bằng chứng:** [`SendQueue.test.tsx`](../../../frontend/src/features/chat/stream/SendQueue.test.tsx).

### CHAT-CT-03

- **Use case:** UC-CHAT-03
- **Mục tiêu:** Lưu trữ nháp/hàng đợi tách biệt theo tài khoản và hội thoại, xử lý an toàn khi dữ liệu trong `sessionStorage` bị hỏng.
- **Điều kiện & dữ liệu:** Hàm lưu trữ `chatStorage`.
- **Bước:** Chạy `chatStorage.test.ts`.
- **Kết quả mong đợi:** Dữ liệu hỏng đọc ra rỗng không gây lỗi ứng dụng.
- **Bằng chứng:** [`chatStorage.test.ts`](../../../frontend/src/features/chat/chatStorage.test.ts).

### CHAT-CT-04

- **Use case:** UC-CHAT-03
- **Mục tiêu:** Đăng xuất xóa toàn bộ nháp và hàng đợi tin trong bộ nhớ phiên.
- **Điều kiện & dữ liệu:** Trạng thái phiên có sẵn nháp và hàng đợi.
- **Bước:** Kích hoạt đăng xuất trong `AccountCacheReset.test.tsx`.
- **Kết quả mong đợi:** Xóa sạch dữ liệu cục bộ của tài khoản trước.
- **Bằng chứng:** [`AccountCacheReset.test.tsx`](../../../frontend/src/app/AccountCacheReset.test.tsx).

### CHAT-CT-05

- **Use case:** UC-CHAT-04
- **Mục tiêu:** Trang `/chat/profile` hiển thị đầy đủ các mục kèm nút sửa, lưu/xóa chỉ dẫn, giữ chữ gõ thêm trong lúc lưu, thử lại khi lỗi, đặt lại khi đổi tài khoản và tách phần đang dùng với chưa dùng.
- **Điều kiện & dữ liệu:** Thành phần `MemberProfilePage`.
- **Bước:** Chạy `MemberProfilePage.test.tsx`.
- **Kết quả mong đợi:** Toàn bộ hành vi hiển thị, lưu trữ và đổi tài khoản khớp đặc tả.
- **Bằng chứng:** [`MemberProfilePage.test.tsx`](../../../frontend/src/features/chat/profile/MemberProfilePage.test.tsx).

### CHAT-CT-06

- **Use case:** UC-CHAT-05
- **Mục tiêu:** Trang `/chat/memory` nhóm theo chủ đề, sửa tại chỗ, xem bản trước, khôi phục, bật/tắt công tắc, tải tệp JSON và trả tiêu điểm hợp lý sau khi sửa/xóa.
- **Điều kiện & dữ liệu:** Thành phần `MemoryPage`.
- **Bước:** Chạy `MemoryPage.test.tsx`.
- **Kết quả mong đợi:** Mọi thao tác quản lý trí nhớ và điều hướng tiêu điểm hoạt động đúng.
- **Bằng chứng:** [`MemoryPage.test.tsx`](../../../frontend/src/features/chat/memory/MemoryPage.test.tsx).

### CHAT-CT-07

- **Use case:** UC-CHAT-06
- **Mục tiêu:** Thẻ chạy lại bước hiển thị lý do lỗi, xác nhận giá, xử lý giá đổi giữa chừng, lựa chọn "Vẫn chạy" khi thiếu credit, hủy và ẩn nút với các trường hợp không cho phép.
- **Điều kiện & dữ liệu:** Thành phần `RetryStep`.
- **Bước:** Chạy `RetryStep.test.tsx`.
- **Kết quả mong đợi:** Luồng xác nhận giá và điều kiện hiển thị nút chính xác.
- **Bằng chứng:** [`RetryStep.test.tsx`](../../../frontend/src/features/chat/cards/RetryStep.test.tsx).

### CHAT-CT-08

- **Use case:** UC-CHAT-06
- **Mục tiêu:** Lượt chạy đã kết thúc chỉ tải chi tiết bước khi bấm mở, cập nhật trực tiếp sau khi chạy lại và thẻ đã bị thay thế không còn thao tác.
- **Điều kiện & dữ liệu:** Thành phần `ThreadStream`.
- **Bước:** Chạy `ThreadStream.test.tsx`.
- **Kết quả mong đợi:** Tối ưu số lần gọi API và cập nhật thời gian thực chuẩn.
- **Bằng chứng:** [`ThreadStream.test.tsx`](../../../frontend/src/features/chat/stream/ThreadStream.test.tsx).

### CHAT-CT-09

- **Use case:** UC-CHAT-07
- **Mục tiêu:** Trang `/chat/conversations` chặn gửi yêu cầu khi lý do quá ngắn, gắn nhãn tin đã thay thế/đánh giá, xử lý cờ tắt và báo lỗi khi không ghi được audit.
- **Điều kiện & dữ liệu:** Thành phần `ChatLogPage` trên Admin.
- **Bước:** Chạy `ChatLogPage.test.tsx`.
- **Kết quả mong đợi:** Không gọi API khi lý do < 10 ký tự và hiển thị đúng trạng thái kiểm soát.
- **Bằng chứng:** [`ChatLogPage.test.tsx`](../../../admin/src/features/chat/ChatLogPage.test.tsx).

### CHAT-CT-10

- **Use case:** UC-CHAT-09 — Thẻ chạy đề xuất
- **Mục tiêu:** Khi ảnh bị từ chối vì nội dung, thẻ hiển thị đúng lý do, không báo nhầm hết hạn và vẫn cho phép bấm **Chạy** sau khi xử lý.
- **Điều kiện & dữ liệu:** Thành phần `ConfirmCard`.
- **Bước:** Chạy `ConfirmCard.test.tsx`.
- **Kết quả mong đợi:** Phân biệt đúng thông báo lỗi nội dung và giữ thẻ hoạt động.
- **Bằng chứng:** [`ConfirmCard.test.tsx`](../../../frontend/src/features/chat/cards/ConfirmCard.test.tsx).

### CHAT-CT-11

- **Use case:** UC-CHAT-09 — Thẻ chạy đề xuất
- **Mục tiêu:** Ảnh có đuôi tệp lệch với định dạng thật được xin cấp phát tải lên với đúng đuôi định dạng thực, các tệp khác giữ nguyên tên.
- **Điều kiện & dữ liệu:** Các hook/helper tải ảnh trong chat và workflow.
- **Bước:** Chạy `useAttachments.test.ts`, `imageUploadName.test.ts` và `adVideoUpload.test.ts`.
- **Kết quả mong đợi:** Tên tệp xin upload khớp đúng định dạng thực tế của ảnh.
- **Bằng chứng:** [`useAttachments.test.ts`](../../../frontend/src/features/chat/stream/useAttachments.test.ts) · [`imageUploadName.test.ts`](../../../frontend/src/features/workflow/imageUploadName.test.ts) · [`adVideoUpload.test.ts`](../../../frontend/src/features/workflow/ad-video/adVideoUpload.test.ts).

### CHAT-CT-12

- **Use case:** UC-CHAT-09 — Thẻ chạy đề xuất
- **Mục tiêu:** Nút **Chạy** của thẻ Ad Video chỉ bật khi có từ 1 đến 3 ảnh, tắt khi 0 ảnh hoặc nhiều hơn 3 ảnh.
- **Điều kiện & dữ liệu:** `ConfirmCard` với các số lượng ảnh khác nhau.
- **Bước:** Chạy kiểm tra số ảnh trong `ConfirmCard.test.tsx`.
- **Kết quả mong đợi:** Bật/tắt nút chạy đúng ngưỡng 1–3 ảnh.
- **Bằng chứng:** [`ConfirmCard.test.tsx`](../../../frontend/src/features/chat/cards/ConfirmCard.test.tsx).

### CHAT-CT-13

- **Use case:** UC-CHAT-08
- **Mục tiêu:** `ScriptCard` hỗ trợ sửa, đổi nguồn hình, thêm/xóa/khôi phục/xếp lại cảnh, giữ tiêu điểm bàn phím, gác lại, hiển thị thẻ đã thay và khóa sửa khi trợ lý đang trả lời.
- **Điều kiện & dữ liệu:** Thành phần `ScriptCard`.
- **Bước:** Chạy `ScriptCard.test.tsx`.
- **Kết quả mong đợi:** Toàn bộ thao tác tương tác và trạng thái khóa của thẻ kịch bản hoạt động đúng.
- **Bằng chứng:** [`ScriptCard.test.tsx`](../../../frontend/src/features/chat/cards/ScriptCard.test.tsx).

### CHAT-CT-14

- **Use case:** UC-CHAT-08
- **Mục tiêu:** Hook tự lưu `useScriptSave` lưu tuần tự từng lần (debounce 800 ms), giữ nội dung đang sửa khi lỗi mạng, xử lý xung đột `409` và xả lưu khi rời trang.
- **Điều kiện & dữ liệu:** Hook `useScriptSave`.
- **Bước:** Chạy `useScriptSave.test.tsx`.
- **Kết quả mong đợi:** Không ghi đè bản gõ mới và xử lý xung đột an toàn.
- **Bằng chứng:** [`useScriptSave.test.tsx`](../../../frontend/src/features/chat/cards/useScriptSave.test.tsx).

### CHAT-CT-15

- **Use case:** UC-CHAT-08
- **Mục tiêu:** Đọc mô hình thẻ kịch bản, ước lượng độ dài cảnh và liệt kê chính xác các thông tin còn thiếu trước khi chạy.
- **Điều kiện & dữ liệu:** Helper `scriptModel`.
- **Bước:** Chạy `scriptModel.test.ts`.
- **Kết quả mong đợi:** Tính thời lượng và cảnh báo thiếu trường chính xác.
- **Bằng chứng:** [`scriptModel.test.ts`](../../../frontend/src/features/chat/cards/scriptModel.test.ts).

### CHAT-CT-16

- **Use case:** UC-CHAT-08
- **Mục tiêu:** `MessageItem` hiển thị dòng "Đang soạn kịch bản…", lỗi kèm nút **Thử lại**, và xử lý thẻ hỏng không làm vỡ toàn bộ luồng tin.
- **Điều kiện & dữ liệu:** Thành phần `MessageItem` với dữ liệu thẻ chuẩn và thẻ lỗi định dạng.
- **Bước:** Chạy `MessageItem.test.tsx`.
- **Kết quả mong đợi:** Hiển thị đúng trạng thái và chịu lỗi payload an toàn.
- **Bằng chứng:** [`MessageItem.test.tsx`](../../../frontend/src/features/chat/MessageItem.test.tsx).

## Integration test

### CHAT-IT-01

- **Use case:** UC-CHAT-01
- **Mục tiêu:** Lưu, đổi và gỡ đánh giá qua HTTP; từ chối người khác và khách; chỉ chấp nhận câu trả lời đã xong/dừng.
- **Điều kiện & dữ liệu:** Ứng dụng Spring Boot trong `ChatFeedbackIT`.
- **Bước:** Gọi `PUT`/`DELETE .../feedback` cho từng trường hợp.
- **Kết quả mong đợi:** Trả mã HTTP đúng quy tắc và bảo toàn quyền riêng tư.
- **Bằng chứng:** [`ChatFeedbackIT`](../../../backend/boot/app/src/test/java/com/flowcortex/app/chat/ChatFeedbackIT.java).

### CHAT-IT-02

- **Use case:** UC-CHAT-02
- **Mục tiêu:** Tin đã thay thế ẩn khỏi luồng tin, tìm kiếm, dòng xem trước và ngữ cảnh; hai lượt sửa đồng thời chỉ một lượt thắng; hết hạn mức giữ nguyên luồng tin; `Idempotency-Key` chống tạo lượt mới.
- **Điều kiện & dữ liệu:** Ứng dụng Spring Boot trong `ChatEditIT`.
- **Bước:** Chạy các kịch bản sửa tin tuần tự, đồng thời và hết hạn mức.
- **Kết quả mong đợi:** Tính nhất quán dữ liệu và kiểm soát đồng thời hoạt động chính xác.
- **Bằng chứng:** [`ChatEditIT`](../../../backend/boot/app/src/test/java/com/flowcortex/app/chat/ChatEditIT.java).

### CHAT-IT-03

- **Use case:** UC-CHAT-02
- **Mục tiêu:** Tác vụ học ghi nhớ bỏ qua tin nhắn đã bị thay thế và vẫn tiến con trỏ quét bình thường.
- **Điều kiện & dữ liệu:** Hội thoại có tin bị sửa trong `ChatMemoryIT`.
- **Bước:** Chạy `messagesAnEditReplacedAreNeverSentToTheModelAndTheCursorPassesThem`.
- **Kết quả mong đợi:** Không gửi tin đã thay thế sang mô hình học.
- **Bằng chứng:** [`ChatMemoryIT`](../../../backend/boot/app/src/test/java/com/flowcortex/app/chat/ChatMemoryIT.java).

### CHAT-IT-04

- **Use case:** UC-CHAT-02
- **Mục tiêu:** Thẻ chạy đã thay thế không đọc, sửa hay xác nhận được kể cả khi chạy đua đồng thời với thao tác sửa tin; không gây deadlock.
- **Điều kiện & dữ liệu:** Các kịch bản đua giữa `edit` và `confirm` trong `ChatCardsIT`.
- **Bước:** Chạy ba ca kiểm thử thay thế thẻ chạy.
- **Kết quả mong đợi:** Bảo toàn tính nguyên tử, không deadlock và không thêm tin thừa vào luồng.
- **Bằng chứng:** [`ChatCardsIT`](../../../backend/boot/app/src/test/java/com/flowcortex/app/chat/ChatCardsIT.java).

### CHAT-IT-05

- **Use case:** UC-CHAT-02
- **Mục tiêu:** Sửa tin đầu tiên cập nhật tiêu đề tự đặt (và tìm kiếm không còn khớp chữ cũ), còn tiêu đề do thành viên tự đặt được giữ nguyên.
- **Điều kiện & dữ liệu:** Hai hội thoại có tiêu đề tự động và tiêu đề tùy chỉnh trong `ChatEditIT`.
- **Bước:** Sửa tin đầu tiên của cả hai hội thoại.
- **Kết quả mong đợi:** Đổi đúng tiêu đề tự đặt và bảo toàn tiêu đề thủ công.
- **Bằng chứng:** [`ChatEditIT`](../../../backend/boot/app/src/test/java/com/flowcortex/app/chat/ChatEditIT.java).

### CHAT-IT-06

- **Use case:** UC-CHAT-04
- **Mục tiêu:** Chỉ dẫn riêng đi tới mô hình dưới dạng dữ liệu, hết tác dụng ngay sau khi xóa, tách biệt dữ liệu từng thành viên và từ chối khách.
- **Điều kiện & dữ liệu:** Ứng dụng Spring Boot trong `ChatProfileIT`.
- **Bước:** Lưu, chạy lượt chat, xóa chỉ dẫn và kiểm tra truy cập chéo.
- **Kết quả mong đợi:** Tách biệt hoàn toàn giữa các tài khoản và áp dụng đúng vòng đời chỉ dẫn.
- **Bằng chứng:** [`ChatProfileIT`](../../../backend/boot/app/src/test/java/com/flowcortex/app/chat/ChatProfileIT.java).

### CHAT-IT-07

- **Use case:** UC-CHAT-05
- **Mục tiêu:** Sửa, khôi phục, xuất JSON, giữ tối đa 20 phiên bản, xóa sạch kèm lịch sử, công tắc tắt dừng cả học lẫn dùng mà không xóa dữ liệu, và chặn người khác/khách.
- **Điều kiện & dữ liệu:** Ứng dụng Spring Boot trong `ChatMemoryControlIT`.
- **Bước:** Thực thi toàn bộ tuyến API quản lý trí nhớ.
- **Kết quả mong đợi:** Giới hạn 20 phiên bản, xuất/xóa và công tắc hoạt động đúng.
- **Bằng chứng:** [`ChatMemoryControlIT`](../../../backend/boot/app/src/test/java/com/flowcortex/app/chat/ChatMemoryControlIT.java).

### CHAT-IT-08

- **Use case:** UC-CHAT-05
- **Mục tiêu:** Tin nhắn cũ hơn lần sửa hoặc lần khôi phục (kể cả từ hội thoại khác) không bao giờ hoàn tác nội dung thành viên đã chọn; tin mới hơn vẫn có thể cập nhật.
- **Điều kiện & dữ liệu:** Dòng tin có mốc thời gian trước và sau lần sửa/khôi phục trong `ChatMemoryControlIT`.
- **Bước:** Chạy `messagesOlderThanAnEditNeverUndoItAndNewerOnesStillMay` và `messagesOlderThanARestoreNeverUndoIt`.
- **Kết quả mong đợi:** Bảo vệ tuyệt đối chỉnh sửa của thành viên trước các tin cũ.
- **Bằng chứng:** [`ChatMemoryControlIT`](../../../backend/boot/app/src/test/java/com/flowcortex/app/chat/ChatMemoryControlIT.java).

### CHAT-IT-09

- **Use case:** UC-CHAT-07
- **Mục tiêu:** Cờ nhật ký quản trị mặc định tắt; chỉ tìm bằng email/ID (không tìm theo nội dung, không nhận qua URL); che email khi thiếu `user.account.view_pii`; ghi audit bắt buộc trước khi đọc (lỗi audit chặn đọc); phân trang trong vòng 1 giờ dưới đúng một dòng audit; chặn chủ hội thoại, nhân viên thiếu quyền và khách.
- **Điều kiện & dữ liệu:** Ứng dụng Spring Boot trong `AdminChatLogIT`.
- **Bước:** Thực thi toàn bộ bộ kiểm thử `AdminChatLogIT`.
- **Kết quả mong đợi:** Mọi chốt kiểm soát quyền, PII, audit và thời hạn phiên đọc hoạt động đúng.
- **Bằng chứng:** [`AdminChatLogIT`](../../../backend/boot/app/src/test/java/com/flowcortex/app/chat/AdminChatLogIT.java).

### CHAT-IT-10

- **Use case:** UC-CHAT-09 — Thẻ chạy đề xuất
- **Mục tiêu:** Trả lời thêm bằng chữ vẫn kế thừa ảnh đã gửi trong 20 tin gần nhất, ảnh mới thay ảnh cũ; bỏ qua ảnh của tin đã thay thế, của trợ lý, của hội thoại khác hoặc ngoài cửa sổ 20 tin.
- **Điều kiện & dữ liệu:** Các chuỗi hội thoại có đính kèm ảnh trong `ChatCardsIT`.
- **Bước:** Chạy hai ca kế thừa ảnh trong `ChatCardsIT`.
- **Kết quả mong đợi:** Chỉ lấy đúng tập ảnh hợp lệ thuộc phạm vi 20 tin gần nhất của thành viên.
- **Bằng chứng:** [`ChatCardsIT`](../../../backend/boot/app/src/test/java/com/flowcortex/app/chat/ChatCardsIT.java).

### CHAT-IT-11

- **Use case:** UC-CHAT-08
- **Mục tiêu:** Luồng trọn vẹn soạn, sửa, đổi bằng lời, gác lại, xem giá và chạy thẻ kịch bản: không trừ credit trước khi chạy, người khác `404`, dừng không để lại thẻ, sửa tin nhờ đổi mở lại thẻ cũ với chỗ đã sửa, hai lần lưu đồng thời giữ một thẻ mở, báo giá khớp lượt chạy, bấm chạy đồng thời ra một lượt chạy duy nhất và giữ thẻ đóng băng sau khi chạy.
- **Điều kiện & dữ liệu:** Ứng dụng Spring Boot trong `ChatScriptIT`.
- **Bước:** Thực thi toàn bộ bộ kiểm thử `ChatScriptIT`.
- **Kết quả mong đợi:** Toàn bộ quy tắc đồng thời, báo giá, chạy và bảo vệ thẻ khớp đặc tả.
- **Bằng chứng:** [`ChatScriptIT`](../../../backend/boot/app/src/test/java/com/flowcortex/app/chat/ChatScriptIT.java).

## Nghiệm thu thủ công

### CHAT-MT-01

- **Use case:** UC-CHAT-01 đến UC-CHAT-05
- **Trạng thái:** Chưa tự động hóa (nghiệm thu giao diện đáp ứng).
- **Mục tiêu:** Kiểm tra nút sửa tin, đánh giá, hàng đợi tin, trang `/chat/profile` và `/chat/memory` ở bề rộng 375 px và 1920 px.
- **Điều kiện & dữ liệu:** Tài khoản thành viên trên môi trường bật trò chuyện.
- **Bước:** Thực hiện lần lượt sửa tin, xếp hàng, đánh giá, sửa chỉ dẫn và quản lý bộ nhớ trên cả hai kích thước màn hình.
- **Kết quả mong đợi:** Không vỡ bố cục, không cuộn ngang, các nút thao tác dễ chạm và dễ đọc.

### CHAT-MT-02

- **Use case:** UC-CHAT-08
- **Trạng thái:** Chưa tự động hóa (nghiệm thu đáp ứng và trợ năng cho thẻ kịch bản video).
- **Mục tiêu:** Soạn, sửa, sắp xếp cảnh, xem giá và chạy kịch bản ở 375 px, nền sáng và nền tối, chỉ dùng bàn phím và với trình đọc màn hình.
- **Điều kiện & dữ liệu:** Môi trường bật `FLOWCORTEX_COMPOSED_VIDEO_ENABLED=true`.
- **Bước:** Hoàn tất toàn bộ luồng thẻ kịch bản bằng bàn phím và trình đọc màn hình ở cả hai giao diện sáng/tối.
- **Kết quả mong đợi:** Giữ tiêu điểm bàn phím chính xác, đọc đủ nhãn và thông báo cảnh báo.
