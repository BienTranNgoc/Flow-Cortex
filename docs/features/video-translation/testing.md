# Kiểm thử dịch video tiếng Trung

Danh mục ca tiêu biểu cho [UC-VT-01](README.md#uc-vt-01--chuyển-lời-thoại-sang-tiếng-việt), [UC-VT-02](README.md#uc-vt-02--duyệt-và-chỉnh-sửa-các-câu-thoại-tiếng-việt) và [UC-VT-03](README.md#uc-vt-03--tổng-hợp-giọng-đọc-tiếng-việt-theo-đoạn-thoại). Ghi kết quả theo [hướng dẫn kiểm thử](../../TESTING.md).

## Unit test

### VT-UT-01

- **Use case:** UC-VT-01
- **Mục tiêu:** Nhà cung cấp trả sai số dòng trong cả hai lần hỏi khiến bước dịch thất bại với mã `translation_invalid`.
- **Điều kiện & dữ liệu:** `TranslateStepExecutor` với phản hồi mô hình sai số dòng ở lần đầu và lần hỏi lại.
- **Bước:** Thực thi bước `translate`.
- **Kết quả mong đợi:** Hỏi lại đúng một lần rồi kết thúc lỗi với mã `translation_invalid`.
- **Bằng chứng:** [aWrongLineCountIsAskedForOnceMoreThenFailsTranslationInvalid](../../../backend/modules/workflow/src/test/java/com/flowcortex/workflow/application/TranslateStepExecutorTest.java#L122).

### VT-UT-02

- **Use case:** UC-VT-01
- **Mục tiêu:** Giữ nguyên mã lỗi từ chối của nhà cung cấp (hết quota) ở lỗi bước.
- **Điều kiện & dữ liệu:** Mô hình dịch trả từ chối `provider_quota_exceeded`.
- **Bước:** Thực thi bước `translate`.
- **Kết quả mong đợi:** Bước thất bại và giữ đúng mã `provider_quota_exceeded`.
- **Bằng chứng:** [aProviderRefusalFailsTheStepWithItsCode](../../../backend/modules/workflow/src/test/java/com/flowcortex/workflow/application/TranslateStepExecutorTest.java#L156).

### VT-UT-03

- **Use case:** UC-VT-02
- **Mục tiêu:** Danh sách 12 câu thoại có `startMs` và `endMs` không bị nhận nhầm là danh sách lựa chọn (`PickOptions`).
- **Điều kiện & dữ liệu:** JSON 12 câu thoại có mốc thời gian hợp lệ.
- **Bước:** Gọi `PickOptions.detect`.
- **Kết quả mong đợi:** Trả về rỗng (không tạo danh sách lựa chọn).
- **Bằng chứng:** [aTwelveLineDubbingReviewIsNotAPickList](../../../backend/modules/workflow/src/test/java/com/flowcortex/workflow/application/PickOptionsTest.java#L52).

### VT-UT-04

- **Use case:** UC-VT-02
- **Mục tiêu:** Danh sách câu thoại có một dòng sai khoảng thời gian (`endMs == startMs`) vẫn không bị biến thành danh sách lựa chọn.
- **Điều kiện & dữ liệu:** Danh sách câu có một câu `endMs == startMs`.
- **Bước:** Gọi `PickOptions.detect`.
- **Kết quả mong đợi:** Vẫn trả rỗng để tránh làm mất các câu thoại còn lại.
- **Bằng chứng:** [aMalformedLineDoesNotTurnTimedLinesIntoOptions](../../../backend/modules/workflow/src/test/java/com/flowcortex/workflow/application/PickOptionsTest.java#L66).

### VT-UT-05

- **Use case:** UC-VT-02
- **Mục tiêu:** Gửi `pickedOption` cho tác vụ duyệt câu thoại bị từ chối `422` tại `pickedOption` và giữ nguyên trạng thái chờ duyệt.
- **Điều kiện & dữ liệu:** Tác vụ `APPROVAL_CHECKPOINT` chứa danh sách câu thoại.
- **Bước:** Gửi quyết định duyệt kèm `pickedOption`.
- **Kết quả mong đợi:** Trả lỗi `422` chỉ trường `pickedOption`, tác vụ vẫn `pending`.
- **Bằng chứng:** [aPickOnADubbingReviewIs422AndLeavesItPending](../../../backend/modules/workflow/src/test/java/com/flowcortex/workflow/application/ReviewTaskServiceImplTest.java#L473).

### VT-UT-06

- **Use case:** UC-VT-02
- **Mục tiêu:** Sửa một câu trong 12 câu rồi duyệt sẽ truyền đủ 12 câu sang bước sau và chỉ câu đã sửa có `edited = true`.
- **Điều kiện & dữ liệu:** Danh sách 12 câu thoại có một câu thay đổi `vi`.
- **Bước:** Gọi duyệt tác vụ với bản sửa.
- **Kết quả mong đợi:** Bước sau nhận đủ 12 câu, chỉ đúng câu đã sửa có `edited: true`.
- **Bằng chứng:** [approvingADubbingReviewWithOneEditPublishesEveryLineMarkedByTheServer](../../../backend/modules/workflow/src/test/java/com/flowcortex/workflow/application/ReviewTaskServiceImplTest.java#L432).

### VT-UT-07

- **Use case:** UC-VT-02
- **Mục tiêu:** Duyệt không gửi nội dung sửa giữ nguyên toàn bộ 12 câu đi tiếp.
- **Điều kiện & dữ liệu:** Tác vụ duyệt 12 câu thoại.
- **Bước:** Gọi duyệt không kèm payload chỉnh sửa.
- **Kết quả mong đợi:** Cả 12 câu đi tiếp nguyên vẹn.
- **Bằng chứng:** [approvingADubbingReviewWithoutEditsPublishesEveryLineUnchanged](../../../backend/modules/workflow/src/test/java/com/flowcortex/workflow/application/ReviewTaskServiceImplTest.java#L445).

### VT-UT-08

- **Use case:** UC-VT-02
- **Mục tiêu:** Gửi thiếu câu hoặc câu quá dài bị từ chối, tác vụ vẫn `pending` và không có sự kiện hoàn tất nào được phát.
- **Điều kiện & dữ liệu:** Bản sửa thiếu câu hoặc vượt giới hạn độ dài.
- **Bước:** Gửi duyệt trong `ReviewTaskServiceImplTest`.
- **Kết quả mong đợi:** Từ chối duyệt, trạng thái giữ nguyên `pending`.
- **Bằng chứng:** [aRefusedDubbingReviewStaysPendingAndPublishesNothing](../../../backend/modules/workflow/src/test/java/com/flowcortex/workflow/application/ReviewTaskServiceImplTest.java#L455).

### VT-UT-09

- **Use case:** UC-VT-02
- **Mục tiêu:** Từ chối mọi sửa đổi vào `startMs`, `endMs`, `index` hoặc `zh` với `422` tại đúng `segments[i]`.
- **Điều kiện & dữ liệu:** Bản sửa cố tình đổi một trong 4 trường cố định.
- **Bước:** Gọi `ReviewedSegments.approved`.
- **Kết quả mong đợi:** Ném `UnprocessableEntityException` nêu đúng `segments[i]`.
- **Bằng chứng:** [aChangedTimeIndexOrChineseTextIsRefusedNamingTheLine](../../../backend/modules/workflow/src/test/java/com/flowcortex/workflow/application/ReviewedSegmentsTest.java#L82).

### VT-UT-10

- **Use case:** UC-VT-02
- **Mục tiêu:** Bỏ qua giá trị `edited` do client tự gửi lên và luôn ghi đè bằng giá trị do máy chủ tính.
- **Điều kiện & dữ liệu:** Bản gửi lên giả mạo cờ `edited`.
- **Bước:** Gọi `ReviewedSegments.approved`.
- **Kết quả mong đợi:** Kết quả mang đúng cờ `edited` do máy chủ xác định.
- **Bằng chứng:** [aForgedEditedMarkIsReplacedByTheServersOwn](../../../backend/modules/workflow/src/test/java/com/flowcortex/workflow/application/ReviewedSegmentsTest.java#L55).

### VT-UT-11

- **Use case:** UC-VT-02
- **Mục tiêu:** Câu dài 2 giây (tốc độ 13 ký tự/giây, trần gấp đôi = 52) chấp nhận 52 ký tự và từ chối 53 ký tự kèm thông báo mức trần 52.
- **Điều kiện & dữ liệu:** Câu thời lượng 2.000 ms được sửa thành 52 và 53 ký tự.
- **Bước:** Gọi `ReviewedSegments.approved` cho cả hai độ dài.
- **Kết quả mong đợi:** 52 ký tự hợp lệ; 53 ký tự bị từ chối tại `segments[i].vi` nêu giới hạn 52.
- **Bằng chứng:** [aChangedLineMayRunToTwiceItsLimitAndNoFurther](../../../backend/modules/workflow/src/test/java/com/flowcortex/workflow/application/ReviewedSegmentsTest.java#L105).

### VT-UT-12

- **Use case:** UC-VT-02
- **Mục tiêu:** Câu không bị sửa dù dài hơn 2 lần giới hạn vẫn được duyệt bình thường.
- **Điều kiện & dữ liệu:** Câu gốc đã vượt quá 2 lần giới hạn nhưng giữ nguyên `vi`.
- **Bước:** Gọi `ReviewedSegments.approved`.
- **Kết quả mong đợi:** Duyệt thành công, không báo lỗi độ dài.
- **Bằng chứng:** [anUntouchedLineIsNeverRefusedForItsLength](../../../backend/modules/workflow/src/test/java/com/flowcortex/workflow/application/ReviewedSegmentsTest.java#L114).

### VT-UT-13

- **Use case:** UC-VT-02
- **Mục tiêu:** Câu được sửa thành chuỗi rỗng vẫn hợp lệ và được đánh dấu `edited = true` (để bước TTS bỏ qua).
- **Điều kiện & dữ liệu:** Bản sửa đặt `vi = ""` cho một câu.
- **Bước:** Gọi `ReviewedSegments.approved`.
- **Kết quả mong đợi:** Chấp nhận chuỗi rỗng và đánh dấu `edited = true`.
- **Bằng chứng:** [anEmptiedLineIsAcceptedAndMarked](../../../backend/modules/workflow/src/test/java/com/flowcortex/workflow/application/ReviewedSegmentsTest.java#L119).

### VT-UT-14

- **Use case:** UC-VT-03
- **Mục tiêu:** Bước `tts` giữ nguyên nguyên văn câu đã có `edited = true` dù dài gấp 1,5 lần giới hạn thay vì tự rút gọn.
- **Điều kiện & dữ liệu:** Đầu vào `TtsStepExecutor` có câu `edited = true` dài 1,5× giới hạn.
- **Bước:** Thực thi bước `tts`.
- **Kết quả mong đợi:** Không gọi rút gọn; câu được gửi nguyên văn sang tổng hợp giọng nói.
- **Bằng chứng:** [aLineChangedInTheReviewToOneAndAHalfTimesItsLimitIsVoicedAsWritten](../../../backend/modules/workflow/src/test/java/com/flowcortex/workflow/application/TtsStepExecutorTest.java#L151).

### VT-UT-15

- **Use case:** UC-VT-02
- **Mục tiêu:** Danh sách câu bị thiếu phần tiếng Trung (`zh`) không áp dụng kiểm tra câu thoại mà được duyệt như văn bản thường.
- **Điều kiện & dữ liệu:** Payload duyệt có một câu thiếu trường `zh`.
- **Bước:** Duyệt tác vụ trong `ReviewTaskServiceImplTest`.
- **Kết quả mong đợi:** Nội dung được duyệt thành công như văn bản thông thường.
- **Bằng chứng:** [anUnreadableDubbingReviewIsApprovedAsPlainContent](../../../backend/modules/workflow/src/test/java/com/flowcortex/workflow/application/ReviewTaskServiceImplTest.java#L485).

### VT-UT-16

- **Use case:** UC-VT-02
- **Mục tiêu:** Câu đã có `edited = true` từ lần duyệt trước vẫn giữ nguyên `edited = true` khi lần duyệt này chỉ sửa câu khác.
- **Điều kiện & dữ liệu:** Bản gốc đầu vào có câu đã gắn `edited = true`.
- **Bước:** Sửa một câu khác và gọi `ReviewedSegments.approved`.
- **Kết quả mong đợi:** Cả câu cũ và câu mới đều mang `edited = true`.
- **Bằng chứng:** [aLineEditedInAnEarlierReviewStaysMarked](../../../backend/modules/workflow/src/test/java/com/flowcortex/workflow/application/ReviewedSegmentsTest.java#L165).

## Integration test

### VT-IT-01

- **Use case:** UC-VT-02
- **Mục tiêu:** Luồng HTTP `echo → approval_checkpoint → echo` với 12 câu thoại không trả về danh sách chọn, từ chối `pickedOption` và chuyển nguyên vẹn 12 câu sang bước sau.
- **Điều kiện & dữ liệu:** Ứng dụng Spring Boot và lượt chạy 12 đoạn thoại.
- **Bước:** Đọc tác vụ duyệt, thử gửi `pickedOption`, rồi duyệt chuẩn qua HTTP.
- **Kết quả mong đợi:** `pickedOption` trả `422`, sau khi duyệt bước sau nhận đủ 12 câu.
- **Bằng chứng:** [aDubbingReviewIsNeverAPickListAndEveryLineReachesTheNextStep](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/ApprovalCheckpointIT.java#L233).

### VT-IT-02

- **Use case:** UC-VT-02
- **Mục tiêu:** Gửi câu sửa quá dài nhận `422` tại `segments[3].vi`, sau đó gửi bản sửa hợp lệ hoàn tất lượt chạy với đủ 12 câu và duy nhất câu sửa có `edited = true`.
- **Điều kiện & dữ liệu:** Lượt chạy 12 câu thoại qua HTTP.
- **Bước:** Gửi duyệt bản có câu vị trí 3 quá dài, rồi gửi bản hợp lệ.
- **Kết quả mong đợi:** Lần đầu trả `422` chỉ `segments[3].vi`; lần hai hoàn tất và ghi đúng `edited = true` cho câu đã sửa.
- **Bằng chứng:** [anEditedDubbingReviewIsCheckedAndCarriesEveryLineToTheNextStep](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/ApprovalCheckpointIT.java#L253).

## Nghiệm thu thủ công

### VT-AC-01

- **Use case:** UC-VT-01, UC-VT-02, UC-VT-03
- **Trạng thái:** Chưa tự động hóa (còn thiếu bằng chứng xuyên luồng đầy đủ từ tệp video tiếng Trung tới video lồng tiếng hoàn chỉnh theo cấu hình đích).
- **Mục tiêu:** Chạy trọn quy trình từ đầu vào video tiếng Trung trên môi trường đích đã cấu hình đủ các bước ghép nối (trích xuất thoại → `translate` → duyệt câu thoại → `tts` → ghép âm thanh).
- **Điều kiện & dữ liệu:** Video tiếng Trung mẫu, tài khoản thành viên và cấu hình nhà cung cấp LLM/TTS hoạt động.
- **Bước:** Khởi chạy workflow, kiểm tra tua video đồng bộ khi sửa câu trên `SegmentReview`, duyệt và kiểm tra tệp đầu ra `voice.wav` / video thành phẩm.
- **Kết quả mong đợi:** Lời đọc tiếng Việt đúng thứ tự, giữ nguyên các câu đã sửa, âm thanh và hình ảnh đồng bộ.
