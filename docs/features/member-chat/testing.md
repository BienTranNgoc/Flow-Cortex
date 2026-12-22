# Kiểm thử sửa tin, hàng đợi, nháp và đánh giá

Danh mục ca tiêu biểu cho [UC-CHAT-01](README.md#uc-chat-01--đánh-giá-câu-trả-lời), [UC-CHAT-02](README.md#uc-chat-02--sửa-tin-đã-gửi), [UC-CHAT-03](README.md#uc-chat-03--hàng-đợi-tin-và-nháp) và [UC-CHAT-04](README.md#uc-chat-04--quản-trị-viên-đọc-cuộc-trò-chuyện-có-kiểm-soát). Ghi kết quả theo [hướng dẫn kiểm thử](../../TESTING.md).

## Unit

- **CHAT-UT-01 · UC-CHAT-01.** Lý do được cắt khoảng trắng, quá 500 ký tự hoặc sai `verdict` bị từ chối đúng trường. `ratingStoresTheTrimmedReasonAndRemovingClearsIt`, `anUnknownVerdictOrATooLongReasonIsRefusedOnItsField` trong [MessageControllerTest](../../../backend/modules/chat/src/test/java/com/flowcortex/chat/web/MessageControllerTest.java)
- **CHAT-UT-02 · UC-CHAT-02.** Thứ tự thay thế, lưu tin, tính hạn mức, bắt đầu trả lời; từ chối khi đang trả lời. `anEditReplacesTheMessageAndEverythingAfterItThenStartsAChargedTurn`, `anEditWhileAnAnswerStreamsIsRefusedAndReplacesNothing` trong [TurnServiceTest](../../../backend/modules/chat/src/test/java/com/flowcortex/chat/turn/TurnServiceTest.java)
- **CHAT-UT-03 · UC-CHAT-02.** Hàng đã thay thế không gửi cho mô hình ghi nhớ. `rowsAnEditReplacedAreSkippedButExamined` trong [PassBatchTest](../../../backend/modules/chat/src/test/java/com/flowcortex/chat/memory/PassBatchTest.java)
- **CHAT-UT-04 · UC-CHAT-04.** Audit được ghi trước khi tải tin; ghi lỗi thì không tải gì. `theReadIsRecordedWithWhoWhoseWhichAndWhyBeforeAnyMessageIsLoaded`, `whenTheAuditRowCannotBeWrittenNoMessageIsLoaded` trong [AdminChatLogControllerTest](../../../backend/modules/chat/src/test/java/com/flowcortex/chat/web/AdminChatLogControllerTest.java)

## Integration (chạy trong CI)

- **CHAT-IT-01 · UC-CHAT-01.** Lưu, đổi, bỏ đánh giá; người khác và khách bị từ chối; chỉ câu trả lời đã xong mới đánh giá được. [ChatFeedbackIT](../../../backend/boot/app/src/test/java/com/flowcortex/app/chat/ChatFeedbackIT.java)
- **CHAT-IT-02 · UC-CHAT-02.** Tin cũ được giữ nhưng ẩn khỏi luồng tin, tìm kiếm, dòng xem trước và ngữ cảnh; hai lượt sửa đồng thời chỉ một lượt thắng; hết hạn mức giữ nguyên luồng tin; khóa lặp lại không tạo lượt mới. [ChatEditIT](../../../backend/boot/app/src/test/java/com/flowcortex/app/chat/ChatEditIT.java)
- **CHAT-IT-03 · UC-CHAT-02.** Phần học bỏ qua tin đã thay thế và vẫn đi tiếp. `messagesAnEditReplacedAreNeverSentToTheModelAndTheCursorPassesThem` trong [ChatMemoryIT](../../../backend/boot/app/src/test/java/com/flowcortex/app/chat/ChatMemoryIT.java)
- **CHAT-IT-04 · UC-CHAT-04.** Cờ mặc định tắt; audit và nhãn; tìm theo email hoặc ID nhưng không theo nội dung; chủ cuộc trò chuyện, vai trò thiếu quyền và khách bị từ chối. `aReadIsAuditedAndReplacedMessagesAndRatingsAreLabelled`, `anAuditRowThatCannotBeWrittenRefusesTheRead`, `aConversationIsFoundByEmailMemberIdOrItsOwnIdButNeverByItsWords`, `theSwitchIsOffByDefaultAndThenNothingIsReadOrRecorded`, `theOwnerAStaffRoleWithoutTheKeyAndAGuestMayNotSearchOrRead` trong [AdminChatLogIT](../../../backend/boot/app/src/test/java/com/flowcortex/app/chat/AdminChatLogIT.java)

## Component

- **CHAT-CT-01 · UC-CHAT-01, UC-CHAT-02.** Nút đánh giá, ô lý do, ô sửa tin, phím Escape và tiêu điểm. [MessageActions.test.tsx](../../../frontend/src/features/chat/MessageActions.test.tsx)
- **CHAT-CT-02 · UC-CHAT-03.** Gửi theo thứ tự, tối đa 5 tin, bỏ tin, giữ lại khi lỗi hoặc bị từ chối, gửi lại bằng khóa đã lưu, nháp trở lại khi mở lại. [SendQueue.test.tsx](../../../frontend/src/features/chat/stream/SendQueue.test.tsx)
- **CHAT-CT-03 · UC-CHAT-03.** Lưu trữ theo cuộc trò chuyện, dữ liệu hỏng đọc thành rỗng. [chatStorage.test.ts](../../../frontend/src/features/chat/chatStorage.test.ts)
- **CHAT-CT-04 · UC-CHAT-03.** Đăng xuất xóa nháp. [AccountCacheReset.test.tsx](../../../frontend/src/app/AccountCacheReset.test.tsx)
- **CHAT-CT-05 · UC-CHAT-04.** Lý do ngắn không gửi yêu cầu; nhãn tin đã thay thế và đánh giá; cờ tắt; không ghi được audit. [ChatLogPage.test.tsx](../../../admin/src/features/chat/ChatLogPage.test.tsx)

## Thủ công

- **CHAT-MT-01.** Kiểm tra nút sửa, đánh giá và hàng đợi ở độ rộng 375 và 1920 px. Chưa thực hiện trong lượt này.

Xem [cách chạy và ghi kết quả](../../TESTING.md).
