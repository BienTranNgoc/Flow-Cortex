# Kho dữ liệu của quy trình

Mỗi quy trình có một kho khóa và giá trị giữ lại giữa các lần chạy. Chủ quy trình xem và sửa kho ở trang chi tiết; bước đọc một mục bằng tham chiếu `{data:KHÓA}` và ghi một mục bằng bước `data_store.set`. Không có cờ riêng. Quy trình Ad Video dựng sẵn không có kho.

## Dữ liệu của ai

- Kho thuộc về quy trình. Chỉ chủ quy trình gọi được API và thấy bảng kho.
- Lần chạy do người khác bắt đầu chỉ đọc được mục đã bật **Lần chạy của người khác được đọc mục này** (`readable_by_runners`, mặc định tắt) và không bao giờ ghi được. Quy tắc này áp dụng cho cả `{data:KHÓA}` và `load_template`.
- Mục chưa bật và mục không tồn tại báo cùng một lỗi, để người chạy không dò được khóa riêng.
- Bản sao, tệp xuất và quy trình tạo từ tệp chỉ mang theo mục đã bật. Mục ở bản mới bắt đầu ở trạng thái tắt, chủ mới tự quyết định.
- Lần chạy đã đọc một mục đang tắt không ghim được làm kết quả mẫu công khai (`422`, câu lỗi nêu khóa và cách bật), dù kết quả viết gì. Tính cả mục đọc trong quy trình được gọi ở mọi cấp, và trong bước mà lần chạy lại dùng lại từ lần chạy trước (`run_step.reused_from_step_id`), qua bao nhiêu lần cũng vậy. Bật mục thì ghim được; tắt lại, hoặc xóa mục, thì kết quả mẫu đã ghim tự ẩn với mọi người. Mục chỉ được ghi mà không đọc thì không tính.
- Mục loại `template` có từ trước khi có công tắc được bật sẵn, vì khi đó loại này là cách cho người khác đọc.

## Giới hạn

100 khóa mỗi quy trình; mỗi giá trị tối đa 512 KB ở dạng JSON gọn; khóa 1 đến 100 ký tự `A-Z a-z 0-9 . _ -`; loại 1 đến 32 ký tự thường. API trả hết các mục trong một lần, nên màn hình không phân trang và tìm kiếm ngay trên danh sách.

## Sơ đồ use case

```mermaid
flowchart LR
    O((Chủ quy trình))
    R((Người chạy khác))
    O --- U1[UC-WF-DS-01 Quản lý mục]
    O --- U2[UC-WF-DS-02 Bước đọc một mục]
    O --- U3[UC-WF-DS-03 Bước ghi một mục]
    R -- chỉ mục đã bật --- U2
```

## UC-WF-DS-01 — Quản lý mục

1. Ở trang chi tiết, chủ quy trình mở **Kho dữ liệu**: tìm theo khóa, thêm, sửa hoặc xóa. Xóa luôn hỏi lại.
2. Loại **Văn bản** giữ đúng như đã gõ; loại **JSON** và **Mẫu** phải là JSON hợp lệ. Số dài được gửi bằng `valueText` nên không mất chữ số.
3. Mỗi lần lưu hoặc xóa gửi kèm `expectedUpdatedAt`, thời điểm cập nhật của bản đang xem (`null` khi thêm mới). Mục đã đổi ở tab khác, hoặc bước vừa ghi, thì máy chủ trả `409 DATA_STORE_CONFLICT` và không ghi gì. Nội dung đang gõ vẫn còn; chủ quy trình bấm **Tải bản hiện tại** rồi mới sửa tiếp.

Lời gọi API không gửi `expectedUpdatedAt` vẫn ghi đè như trước.

## UC-WF-DS-02 — Bước đọc một mục

1. Trong trình soạn, ô **Tham chiếu đầu vào** gợi ý các khóa sau các bước đứng trước, kể cả ở bước 1. Mục luôn được đọc nguyên vẹn: chuỗi thành văn bản, giá trị khác thành JSON gọn.
2. Khóa chưa có không chặn việc lưu hay chạy: bảng **Sẵn sàng chạy** hiện cảnh báo (`warnings` của `GET /readiness`), và bản xem trước khi nhập tệp hiện vấn đề `data_store_key_missing` ở mức lưu ý. Khóa do một bước đứng trước ghi được coi là đã có.
3. Lúc chạy, khóa không có hoặc không được đọc làm bước lỗi `data_store_key_not_found`, câu lỗi nêu tên khóa.

## UC-WF-DS-03 — Bước ghi một mục

Bước `data_store.set` nhận `key` và `text` (không bắt buộc, tối đa 32.000 ký tự). Không có `text` thì bước ghi đầu vào của nó, tức là đầu ra được tham chiếu. Đối tượng và danh sách JSON lưu loại `json`, còn lại lưu loại `text`. Bước miễn phí. Văn bản viết trong `text` là một phần của bước nên đi theo bản sao và tệp xuất, kể cả khi mục đang tắt; trình soạn ghi rõ điều này cạnh ô nhập.

```mermaid
flowchart TD
    A[Bước data_store.set chạy] --> B{Người chạy là chủ quy trình?}
    B -- Không --> X[Lỗi data_store_set_not_owner]
    B -- Có --> C{Có giá trị và đúng giới hạn?}
    C -- Không --> Y[Lỗi data_store_set_invalid, nêu lý do]
    C -- Có --> D[Khóa dòng quy trình và ghi cả giá trị]
    D --> E["Đầu ra: key, dataType, sizeBytes"]
```

Hai lần chạy ghi cùng khóa xếp hàng theo khóa dòng quy trình: lần ghi sau thắng, không có giá trị nửa vời. Ghi đè giữ nguyên công tắc của mục.

## Bảng ca kiểm thử

| Ca | Phương thức kiểm thử |
|---|---|
| WF-DS-IT-01 · Bước đọc theo khóa, kể cả bước 1; người khác chỉ đọc mục đã bật và không phân biệt được mục riêng với mục không có | `theOwnersStepsReadAnEntryByItsKeyAlsoAsTheFirstStep`, `anotherMemberReadsAnEntryOnlyWhileItIsMarkedAndCannotTellPrivateFromAbsent`, `anotherMemberLoadsATemplateOnlyWhileItIsMarked` ([WorkflowDataStoreRunIT](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/WorkflowDataStoreRunIT.java)) |
| WF-DS-IT-02 · Bước ghi báo đã ghi gì; người khác không ghi được; nhiều lần chạy cùng ghi, lần sau thắng | `theOwnersRunWritesAnEntrySaysWhatItWroteAndALaterStepReadsIt`, `anotherMembersRunNeverWritesNotEvenAMarkedEntry`, `runsWritingTheSameKeyAtOnceAllSucceedAndLeaveOneWholeValue` ([WorkflowDataStoreRunIT](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/WorkflowDataStoreRunIT.java)) |
| WF-DS-IT-03 · Tab cũ bị từ chối, công tắc, quyền gọi API | `anEditOrADeleteFromAStaleTabIsAConflictAndKeepsTheNewerValue`, `theMarkIsOffAtFirstSetByTheOwnerAndKeptByALaterWrite`, `aMarkOpensAnEntryToRunsNotToTheMembersThemselves` ([WorkflowDataStoreEndpointsIT](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/WorkflowDataStoreEndpointsIT.java)) |
| WF-DS-IT-04 · Bản sao và tệp xuất chỉ mang mục đã bật | `aForkCarriesTheOwnersMarkedRowsOnlyAndNeverTheirPrivateOnes`, `anExportedWorkflowCarriesItsMarkedRowsThroughReviewAndImport` ([WorkflowTransferEndpointsIT](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/WorkflowTransferEndpointsIT.java)) |
| WF-DS-IT-05 · Kết quả mẫu ẩn khi tắt mục | `aSampleOfARunThatReadADataStoreEntryShowsOnlyWhileTheEntryIsMarked` ([WorkflowShowcaseIT](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/WorkflowShowcaseIT.java)) |
| WF-DS-IT-06 · Không ghim được lần chạy đã đọc mục đang tắt: qua quy trình được gọi, chạy lại, chạy lại của lần chạy lại, giá trị ngắn, nội dung viết lại, lần chạy lại có từ trước | `aRetryOfARunWhoseCalledWorkflowReadAnUnmarkedEntryIsNotPinnedNorIsARetryOfThatRetry`, `aReadTwoCallsDeepIsFoundThroughARetry`, `aRunThatReadAnUnmarkedEntryIsRefusedWhateverItsResultSays`, `aRetryMadeBeforeCopiesNamedTheirOriginalIsLinkedByTheBackfill` ([WorkflowDataStoreSampleIT](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/WorkflowDataStoreSampleIT.java)) |
| WF-DS-IT-07 · Người khác không đọc được mục đang tắt qua quy trình gọi, lô, lịch và chat | `throughAWorkflowThatCallsIt`, `throughABatch`, `throughASchedule` ([WorkflowDataStoreOtherMemberIT](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/WorkflowDataStoreOtherMemberIT.java)) · `aConfirmedCardRunIsRefusedTheEntryAndNoAnswerHoldsItsValue` ([ChatDataStoreIT](../../../backend/boot/app/src/test/java/com/flowcortex/app/chat/ChatDataStoreIT.java)) |
| WF-DS-UT-01 · Cú pháp tham chiếu, khóa chưa biết, đọc giá trị | [DataStoreReferencesTest](../../../backend/modules/workflow/src/test/java/com/flowcortex/workflow/application/DataStoreReferencesTest.java) · [DataStoreReadsTest](../../../backend/modules/workflow/src/test/java/com/flowcortex/workflow/application/DataStoreReadsTest.java) |
| WF-DS-UT-02 · Bước ghi: loại, giới hạn, lỗi | [DataStoreSetStepExecutorTest](../../../backend/modules/workflow/src/test/java/com/flowcortex/workflow/application/DataStoreSetStepExecutorTest.java) |
| WF-DS-UT-03 · Lần chạy nào đã đọc mục đang tắt | [PrivateEntryGuardTest](../../../backend/modules/workflow/src/test/java/com/flowcortex/workflow/application/PrivateEntryGuardTest.java) |
| WF-DS-UT-04 · Cảnh báo khóa chưa có khi soạn và khi nhập | `aStepReadingAnUnknownDataKeyIsWarnedAboutAndTheWorkflowStaysReady` ([WorkflowReadinessTest](../../../backend/modules/workflow/src/test/java/com/flowcortex/workflow/application/WorkflowReadinessTest.java)) · `aStepReadingAnEntryTheFileDoesNotCarryIsAdvisory` ([ImportGradingTest](../../../backend/modules/workflow/src/test/java/com/flowcortex/workflow/application/ImportGradingTest.java)) |
| WF-DS-CT-01 · Bảng kho: tải, trống, lỗi, tìm, thêm, sửa, xung đột, xóa | [dataStore.test.tsx](../../../frontend/src/features/workflow/dataStore/dataStore.test.tsx) |
| WF-DS-CT-03 · Trình soạn nói văn bản của bước ghi đi theo bản sao và tệp xuất | [ParamForm.test.tsx](../../../frontend/src/features/workflowBuilder/ParamForm.test.tsx) |
| WF-DS-CT-02 · Gợi ý khóa và cảnh báo trong trình soạn | [ReferencePicker.test.tsx](../../../frontend/src/features/workflowBuilder/ReferencePicker.test.tsx) · [ReadinessChecklist.test.tsx](../../../frontend/src/features/workflowBuilder/ReadinessChecklist.test.tsx) |
