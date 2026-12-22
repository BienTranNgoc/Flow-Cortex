# Kiểm thử lưu và sao chép workflow

Danh mục ca tiêu biểu cho [UC-WF-BF-01](README.md#uc-wf-bf-01--lưu-hoặc-bỏ-lưu-workflow) và [UC-WF-BF-03](README.md#uc-wf-bf-03--sao-chép-workflow-thành-bản-nháp). Ghi kết quả theo [hướng dẫn kiểm thử](../../TESTING.md).

## Integration

- **WF-BF-IT-01 · UC-WF-BF-01.** Lưu hai lần và bỏ lưu hai lần đều idempotent. [savingTwiceAnswersTrueBothTimes](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/WorkflowBookmarkEndpointsIT.java#L45) · [unsavingTwiceAnswersFalseBothTimes](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/WorkflowBookmarkEndpointsIT.java#L62) · [theFlagReadsBackWhatWasSet](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/WorkflowBookmarkEndpointsIT.java#L79)
- **WF-BF-IT-02 · UC-WF-BF-01.** Danh sách đã lưu mới nhất trước; `bookmarked` có trong danh sách và chi tiết. [theSavedListIsNewestSavedFirst](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/WorkflowBookmarkEndpointsIT.java#L93) · [theListAndTheDetailCarryTheFlag](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/WorkflowBookmarkEndpointsIT.java#L115)
- **WF-BF-IT-03 · UC-WF-BF-01.** Workflow rời tầm nhìn trả 404 và rơi khỏi danh sách; thành viên khác thấy `false`; câu trả lời cập nhật mang `false`. [aWorkflowThatLeftTheMembersSightIs404AndDroppedFromTheSavedList](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/WorkflowBookmarkEndpointsIT.java#L135) · [anotherMemberSeesFalseForAWorkflowSomeoneElseSaved](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/WorkflowBookmarkEndpointsIT.java#L156) · [anUpdateAnswerCarriesFalseWhileTheNextReadCarriesTrue](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/WorkflowBookmarkEndpointsIT.java#L171)
- **WF-BF-IT-04 · UC-WF-BF-01.** Số câu lệnh SQL của danh sách không đổi giữa 1 và 30 workflow. [theListCostsTheSameNumberOfStatementsForOneAndForThirtyVisibleWorkflows](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/WorkflowBookmarkEndpointsIT.java#L187)
- **WF-BF-IT-05 · UC-WF-BF-03.** Sao chép thành công trả 201. [aMemberForksAWorkflowTheOwnerOpenedForForking](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/WorkflowForkEndpointsIT.java#L33)
- **WF-BF-IT-06 · UC-WF-BF-03.** Các từ chối 422, 403, 409. [theOwnerCannotForkTheirOwnWorkflow](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/WorkflowForkEndpointsIT.java#L47) · [aWorkflowTheOwnerDidNotOpenIs403](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/WorkflowForkEndpointsIT.java#L58) · [theFixedProductVideoWorkflowIs409](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/WorkflowForkEndpointsIT.java#L72) · [aWorkflowWithAConnectorStepIsRefused](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/WorkflowForkEndpointsIT.java#L83) · [aCallStepNamingAWorkflowTheForkerCannotSeeIsRefusedWithTheStepField](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/WorkflowForkEndpointsIT.java#L97)
- **WF-BF-IT-07 · UC-WF-BF-03.** Workflow không thấy được trả 404; từ chối trả theo `Accept-Language`. [aWorkflowTheMemberCannotSeeIs404](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/WorkflowForkEndpointsIT.java#L114) · [aRefusalIsAnsweredInTheCallersLanguage](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/WorkflowForkEndpointsIT.java#L127)

## Component

- **WF-BF-CT-01 · UC-WF-BF-01.** Nút lưu: tên, `aria-pressed`, hoàn tác khi 500, báo khi 404. [BookmarkButton.test.tsx](../../../frontend/src/features/workflow/BookmarkButton.test.tsx#L20)
- **WF-BF-CT-02 · UC-WF-BF-02.** Lọc Saved only không gửi yêu cầu và chuyển tiêu điểm về tiêu đề. [WorkflowsListSaved.test.tsx](../../../frontend/src/features/workflow/WorkflowsListSaved.test.tsx#L49)
- **WF-BF-CT-03 · UC-WF-BF-03.** Nút sao chép: điều hướng sau 201, liên kết "Forked from", trạng thái bận, lỗi 500. [ForkButton.test.tsx](../../../frontend/src/features/workflow/ForkButton.test.tsx#L45)
- **WF-BF-CT-04 · UC-WF-BF-01, UC-WF-BF-03.** Bảng lỗi S1-1 đến S1-9. [errorMapSlice1.test.ts](../../../frontend/src/features/workflow/errorMapSlice1.test.ts)

Xem [cách chạy và ghi kết quả](../../TESTING.md).
