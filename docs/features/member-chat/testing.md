# Kiểm thử sửa tin, hàng đợi, nháp, đánh giá, chỉ dẫn và ghi nhớ

Danh mục ca tiêu biểu cho [UC-CHAT-01](README.md#uc-chat-01--đánh-giá-câu-trả-lời), [UC-CHAT-02](README.md#uc-chat-02--sửa-tin-đã-gửi), [UC-CHAT-03](README.md#uc-chat-03--hàng-đợi-tin-và-nháp), [UC-CHAT-04](README.md#uc-chat-04--nodi-biết-gì-về-bạn), [UC-CHAT-05](README.md#uc-chat-05--quản-lý-những-điều-nodi-nhớ), [UC-CHAT-06](README.md#uc-chat-06--theo-dõi-lượt-chạy-và-chạy-lại-bước-lỗi) và [UC-CHAT-07](README.md#uc-chat-07--quản-trị-viên-đọc-cuộc-trò-chuyện-có-kiểm-soát). Ghi kết quả theo [hướng dẫn kiểm thử](../../TESTING.md).

## Unit

- **CHAT-UT-01 · UC-CHAT-01.** Lý do được cắt khoảng trắng, quá 500 ký tự hoặc sai `verdict` bị từ chối đúng trường. `ratingStoresTheTrimmedReasonAndRemovingClearsIt`, `anUnknownVerdictOrATooLongReasonIsRefusedOnItsField` trong [MessageControllerTest](../../../backend/modules/chat/src/test/java/com/flowcortex/chat/web/MessageControllerTest.java)
- **CHAT-UT-02 · UC-CHAT-02.** Thứ tự thay thế, lưu tin, tính hạn mức, bắt đầu trả lời; từ chối khi đang trả lời. `anEditReplacesTheMessageAndEverythingAfterItThenStartsAChargedTurn`, `anEditWhileAnAnswerStreamsIsRefusedAndReplacesNothing` trong [TurnServiceTest](../../../backend/modules/chat/src/test/java/com/flowcortex/chat/turn/TurnServiceTest.java)
- **CHAT-UT-03 · UC-CHAT-02.** Hàng đã thay thế không gửi cho mô hình ghi nhớ. `rowsAnEditReplacedAreSkippedButExamined` trong [PassBatchTest](../../../backend/modules/chat/src/test/java/com/flowcortex/chat/memory/PassBatchTest.java)
- **CHAT-UT-04 · UC-CHAT-04.** Giới hạn độ dài chỉ dẫn và khối dữ liệu trong prompt. [MemberProfileControllerTest](../../../backend/modules/chat/src/test/java/com/flowcortex/chat/web/MemberProfileControllerTest.java), [MemberBlockTest](../../../backend/modules/chat/src/test/java/com/flowcortex/chat/personal/MemberBlockTest.java)
- **CHAT-UT-05 · UC-CHAT-05.** Bản cũ được giữ khi nội dung đổi, chủ đề đã có không bị chuyển, điều vừa sửa không bị lượt học ghi đè. `aLearnedChangeKeepsTheOldTextAsAVersionAndTheTopicTheFactAlreadyHas`, `aFactTheMemberRewroteAfterThePassReadItIsLeftAlone` trong [MemoryFactStoreTest](../../../backend/modules/chat/src/test/java/com/flowcortex/chat/memory/MemoryFactStoreTest.java)
- **CHAT-UT-06 · UC-CHAT-05.** Nội dung sửa sai độ dài, sai chủ đề hoặc có thông tin liên hệ bị từ chối đúng trường. [FactEditTest](../../../backend/modules/chat/src/test/java/com/flowcortex/chat/memory/FactEditTest.java)
- **CHAT-UT-07 · UC-CHAT-05.** Lượt học dừng ở thời điểm thành viên sửa; chỉ tin mới hơn lần sửa cuối mới đổi hoặc xóa được điều đó. `aFactEditBetweenTwoMessagesLeavesTheNewerOnesToThePassAfter` trong [PassBatchTest](../../../backend/modules/chat/src/test/java/com/flowcortex/chat/memory/PassBatchTest.java), `onlyAMessageNewerThanTheMembersLastEditChangesOrDeletesTheFact`, `aVerdictThatRepeatsTheMembersOwnTextLeavesTheFactTheirs` trong [MemoryFactStoreTest](../../../backend/modules/chat/src/test/java/com/flowcortex/chat/memory/MemoryFactStoreTest.java)
- **CHAT-UT-08 · UC-CHAT-07.** Audit được ghi trước khi tải tin; ghi lỗi thì không tải gì. `theReadIsRecordedWithWhoWhoseWhichAndWhyBeforeAnyMessageIsLoaded`, `whenTheAuditRowCannotBeWrittenNoMessageIsLoaded` trong [AdminChatLogControllerTest](../../../backend/modules/chat/src/test/java/com/flowcortex/chat/web/AdminChatLogControllerTest.java)

## Integration (chạy trong CI)

- **CHAT-IT-01 · UC-CHAT-01.** Lưu, đổi, bỏ đánh giá; người khác và khách bị từ chối; chỉ câu trả lời đã xong mới đánh giá được. [ChatFeedbackIT](../../../backend/boot/app/src/test/java/com/flowcortex/app/chat/ChatFeedbackIT.java)
- **CHAT-IT-02 · UC-CHAT-02.** Tin cũ được giữ nhưng ẩn khỏi luồng tin, tìm kiếm, dòng xem trước và ngữ cảnh; hai lượt sửa đồng thời chỉ một lượt thắng; hết hạn mức giữ nguyên luồng tin; khóa lặp lại không tạo lượt mới. [ChatEditIT](../../../backend/boot/app/src/test/java/com/flowcortex/app/chat/ChatEditIT.java)
- **CHAT-IT-03 · UC-CHAT-02.** Phần học bỏ qua tin đã thay thế và vẫn đi tiếp. `messagesAnEditReplacedAreNeverSentToTheModelAndTheCursorPassesThem` trong [ChatMemoryIT](../../../backend/boot/app/src/test/java/com/flowcortex/app/chat/ChatMemoryIT.java)
- **CHAT-IT-04 · UC-CHAT-02.** Thẻ chạy đã thay thế không đọc, sửa, xác nhận được, kể cả khi hai thao tác chạy đua. `aCardAnEditReplacedCannotBeReadAmendedExpiredOrStarted`, `aCardReplacedWhileItsConfirmIsBeingCheckedStartsNothing`, `aCardReplacedWhileItsRunIsStartingAnswersTheRunWithoutADeadlockAndAddsNothingToTheThread` trong [ChatCardsIT](../../../backend/boot/app/src/test/java/com/flowcortex/app/chat/ChatCardsIT.java)
- **CHAT-IT-05 · UC-CHAT-02.** Tiêu đề tự đặt đổi theo tin đầu tiên, tiêu đề tự chọn được giữ. `editingTheFirstMessageRenamesAnAutomaticTitleSoItsOldWordsAreNotFound`, `editingTheFirstMessageKeepsATitleTheMemberChose` trong [ChatEditIT](../../../backend/boot/app/src/test/java/com/flowcortex/app/chat/ChatEditIT.java)
- **CHAT-IT-06 · UC-CHAT-04.** Chỉ dẫn tới mô hình dưới dạng dữ liệu và hết tác dụng khi xóa; mỗi người chỉ thấy dữ liệu của mình; khách bị từ chối. [ChatProfileIT](../../../backend/boot/app/src/test/java/com/flowcortex/app/chat/ChatProfileIT.java)
- **CHAT-IT-07 · UC-CHAT-05.** Sửa, khôi phục, tải về, giới hạn 20 bản, xóa kèm các bản trước; công tắc ngừng cả học lẫn dùng và giữ nguyên điều đã nhớ; người khác và khách bị từ chối. [ChatMemoryControlIT](../../../backend/boot/app/src/test/java/com/flowcortex/app/chat/ChatMemoryControlIT.java)
- **CHAT-IT-08 · UC-CHAT-05.** Tin cũ hơn lần sửa hoặc khôi phục không làm mất nội dung đó, kể cả từ cuộc trò chuyện khác; tin mới hơn vẫn cập nhật. `messagesOlderThanAnEditNeverUndoItAndNewerOnesStillMay`, `messagesOlderThanARestoreNeverUndoIt` trong [ChatMemoryControlIT](../../../backend/boot/app/src/test/java/com/flowcortex/app/chat/ChatMemoryControlIT.java)
- **CHAT-IT-09 · UC-CHAT-07.** Cờ mặc định tắt; audit và nhãn; tìm theo email hoặc ID nhưng không theo nội dung; chủ cuộc trò chuyện, vai trò thiếu quyền và khách bị từ chối. `aReadIsAuditedAndReplacedMessagesAndRatingsAreLabelled`, `anAuditRowThatCannotBeWrittenRefusesTheRead`, `aConversationIsFoundByEmailMemberIdOrItsOwnIdButNeverByItsWords`, `theSwitchIsOffByDefaultAndThenNothingIsReadOrRecorded`, `theOwnerAStaffRoleWithoutTheKeyAndAGuestMayNotSearchOrRead` trong [AdminChatLogIT](../../../backend/boot/app/src/test/java/com/flowcortex/app/chat/AdminChatLogIT.java)

## Component

- **CHAT-CT-01 · UC-CHAT-01, UC-CHAT-02.** Nút đánh giá, ô lý do, ô sửa tin, phím Escape và tiêu điểm. [MessageActions.test.tsx](../../../frontend/src/features/chat/MessageActions.test.tsx)
- **CHAT-CT-02 · UC-CHAT-03.** Gửi theo thứ tự, tối đa 5 tin, bỏ tin, giữ lại khi lỗi hoặc bị từ chối, gửi lại bằng khóa đã lưu, nháp trở lại khi mở lại; đăng xuất hoặc đổi tài khoản giữa lúc gửi thì không gửi và không lưu gì thêm. [SendQueue.test.tsx](../../../frontend/src/features/chat/stream/SendQueue.test.tsx)
- **CHAT-CT-03 · UC-CHAT-03.** Lưu trữ theo tài khoản và cuộc trò chuyện, dữ liệu hỏng đọc thành rỗng. [chatStorage.test.ts](../../../frontend/src/features/chat/chatStorage.test.ts)
- **CHAT-CT-04 · UC-CHAT-03.** Đăng xuất xóa nháp và hàng đợi. [AccountCacheReset.test.tsx](../../../frontend/src/app/AccountCacheReset.test.tsx)
- **CHAT-CT-05 · UC-CHAT-04.** Liệt kê từng phần kèm chỗ sửa, lưu và xóa chỉ dẫn, đổi câu trả lời lúc bắt đầu, thử lại khi lỗi; giữ chữ gõ trong lúc lưu, bắt đầu lại khi đổi tài khoản, tách điều đang dùng và chưa dùng. [MemberProfilePage.test.tsx](../../../frontend/src/features/chat/profile/MemberProfilePage.test.tsx)
- **CHAT-CT-06 · UC-CHAT-05.** Nhóm theo chủ đề, sửa tại chỗ, bản trước và khôi phục, công tắc, tải về, tiêu điểm sau khi sửa hoặc xóa. [MemoryPage.test.tsx](../../../frontend/src/features/chat/memory/MemoryPage.test.tsx)
- **CHAT-CT-07 · UC-CHAT-06.** Bước lỗi kèm lý do, xác nhận giá, giá đổi giữa chừng, "Vẫn chạy", hủy, các trường hợp không có nút. [RetryStep.test.tsx](../../../frontend/src/features/chat/cards/RetryStep.test.tsx)
- **CHAT-CT-08 · UC-CHAT-06.** Lượt đã kết thúc chỉ tải bước khi mở, được theo dõi trực tiếp sau khi chạy lại, thẻ đã thay thế không còn thao tác. [ThreadStream.test.tsx](../../../frontend/src/features/chat/stream/ThreadStream.test.tsx)
- **CHAT-CT-09 · UC-CHAT-07.** Lý do ngắn không gửi yêu cầu; nhãn tin đã thay thế và đánh giá; cờ tắt; không ghi được audit. [ChatLogPage.test.tsx](../../../admin/src/features/chat/ChatLogPage.test.tsx)

## Thủ công

- **CHAT-MT-01.** Kiểm tra nút sửa, đánh giá, hàng đợi, trang `/chat/profile` và `/chat/memory` ở độ rộng 375 và 1920 px. Chưa thực hiện trong lượt này.

Xem [cách chạy và ghi kết quả](../../TESTING.md).
