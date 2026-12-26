# Kiểm thử lưu và sao chép workflow

Danh mục ca tiêu biểu cho [UC-WF-BF-01](README.md#uc-wf-bf-01--lưu-hoặc-bỏ-lưu-workflow), [UC-WF-BF-02](README.md#uc-wf-bf-02--lọc-danh-sách-đã-lưu) và [UC-WF-BF-03](README.md#uc-wf-bf-03--sao-chép-workflow-thành-bản-nháp). Ghi kết quả thực tế theo [hướng dẫn kiểm thử](../../TESTING.md).

## Integration test

### WF-BF-IT-01

- **UC** — UC-WF-BF-01
- **Mục tiêu** — Xác minh lưu hai lần và bỏ lưu hai lần đều idempotent, giá trị đọc lại khớp trạng thái vừa đặt.
- **Điều kiện & Dữ liệu** — Workflow hiển thị với thành viên.
- **Bước** — Gửi `PUT /bookmark` hai lần liên tiếp với `true`, rồi hai lần với `false`.
- **Kết quả mong đợi** — Cả hai lần lưu trả `true`, cả hai lần bỏ lưu trả `false`.
- **Bằng chứng** — [savingTwiceAnswersTrueBothTimes](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/WorkflowBookmarkEndpointsIT.java#L45) · [unsavingTwiceAnswersFalseBothTimes](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/WorkflowBookmarkEndpointsIT.java#L62) · [theFlagReadsBackWhatWasSet](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/WorkflowBookmarkEndpointsIT.java#L79)

### WF-BF-IT-02

- **UC** — UC-WF-BF-01
- **Mục tiêu** — Xác minh danh sách đã lưu sắp mới nhất trước và cả danh sách lẫn chi tiết đều mang cờ `bookmarked`.
- **Điều kiện & Dữ liệu** — Nhiều workflow được lưu theo thứ tự thời gian.
- **Bước** — Gọi danh sách đã lưu, `GET /workflows` và `GET /workflows/{id}`.
- **Kết quả mong đợi** — Thứ tự mới nhất trước; trường `bookmarked` xuất hiện chính xác trên cả hai phản hồi.
- **Bằng chứng** — [theSavedListIsNewestSavedFirst](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/WorkflowBookmarkEndpointsIT.java#L93) · [theListAndTheDetailCarryTheFlag](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/WorkflowBookmarkEndpointsIT.java#L115)

### WF-BF-IT-03

- **UC** — UC-WF-BF-01
- **Mục tiêu** — Workflow rời khỏi tầm nhìn trả `404` và rơi khỏi danh sách đã lưu; thành viên khác thấy `bookmarked: false`; phản hồi cập nhật giữ đúng quy ước.
- **Điều kiện & Dữ liệu** — Hai thành viên và workflow thay đổi chế độ hiển thị.
- **Bước** — Ẩn workflow khỏi thành viên đã lưu rồi truy vấn lại; kiểm tra với thành viên thứ hai.
- **Kết quả mong đợi** — `404` và loại khỏi danh sách đã lưu; không rò rỉ trạng thái lưu giữa các thành viên.
- **Bằng chứng** — [aWorkflowThatLeftTheMembersSightIs404AndDroppedFromTheSavedList](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/WorkflowBookmarkEndpointsIT.java#L135) · [anotherMemberSeesFalseForAWorkflowSomeoneElseSaved](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/WorkflowBookmarkEndpointsIT.java#L156) · [anUpdateAnswerCarriesFalseWhileTheNextReadCarriesTrue](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/WorkflowBookmarkEndpointsIT.java#L171)

### WF-BF-IT-04

- **UC** — UC-WF-BF-01
- **Mục tiêu** — Đảm bảo không phát sinh truy vấn N+1: số câu lệnh SQL của `GET /workflows` không đổi giữa 1 và 30 workflow hiển thị.
- **Điều kiện & Dữ liệu** — 1 workflow và 30 workflow hiển thị có trạng thái lưu trộn lẫn.
- **Bước** — Đếm số câu lệnh SQL khi gọi danh sách trong hai trường hợp.
- **Kết quả mong đợi** — Số câu lệnh SQL bằng nhau.
- **Bằng chứng** — [theListCostsTheSameNumberOfStatementsForOneAndForThirtyVisibleWorkflows](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/WorkflowBookmarkEndpointsIT.java#L187)

### WF-BF-IT-05

- **UC** — UC-WF-BF-03
- **Mục tiêu** — Thành viên sao chép thành công workflow được chủ sở hữu mở `allowFork`, nhận `201 Created`.
- **Điều kiện & Dữ liệu** — Workflow của người khác bật `allowFork: true`.
- **Bước** — Gửi `POST /api/v1/workflows/{id}/fork`.
- **Kết quả mong đợi** — Trả `201 Created` với bản nháp mới gắn `forkedFromId`.
- **Bằng chứng** — [aMemberForksAWorkflowTheOwnerOpenedForForking](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/WorkflowForkEndpointsIT.java#L33)

### WF-BF-IT-06

- **UC** — UC-WF-BF-03
- **Mục tiêu** — Xác minh các nhánh từ chối sao chép `422`, `403`, `409`: tự sao chép workflow của mình, tắt `allowFork`, workflow Ad Video dựng sẵn, chứa bước `connector.call` hoặc chứa bước `workflow.call` trỏ workflow không thấy.
- **Điều kiện & Dữ liệu** — Các workflow ứng với từng điều kiện chặn.
- **Bước** — Gửi `POST /fork` cho từng trường hợp.
- **Kết quả mong đợi** — Trả đúng mã trạng thái `422` (`CANNOT_FORK_OWN`, `CANNOT_FORK_CONNECTOR_STEP`, `FORK_REFERENCE_UNRESOLVED`), `403`, `409`.
- **Bằng chứng** — [theOwnerCannotForkTheirOwnWorkflow](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/WorkflowForkEndpointsIT.java#L47) · [aWorkflowTheOwnerDidNotOpenIs403](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/WorkflowForkEndpointsIT.java#L58) · [theFixedProductVideoWorkflowIs409](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/WorkflowForkEndpointsIT.java#L72) · [aWorkflowWithAConnectorStepIsRefused](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/WorkflowForkEndpointsIT.java#L83) · [aCallStepNamingAWorkflowTheForkerCannotSeeIsRefusedWithTheStepField](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/WorkflowForkEndpointsIT.java#L97)

### WF-BF-IT-07

- **UC** — UC-WF-BF-03
- **Mục tiêu** — Workflow không hiển thị trả `404`; mọi từ chối trả lời đúng ngôn ngữ theo tiêu đề `Accept-Language`.
- **Điều kiện & Dữ liệu** — Workflow riêng tư của người khác và yêu cầu với `Accept-Language`.
- **Bước** — Gửi `POST /fork` tới workflow riêng tư và kiểm tra ngôn ngữ thông điệp từ chối.
- **Kết quả mong đợi** — `404 Not Found` và câu lỗi đúng ngôn ngữ người gọi.
- **Bằng chứng** — [aWorkflowTheMemberCannotSeeIs404](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/WorkflowForkEndpointsIT.java#L114) · [aRefusalIsAnsweredInTheCallersLanguage](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/WorkflowForkEndpointsIT.java#L127)

## Component test

### WF-BF-CT-01

- **UC** — UC-WF-BF-01
- **Mục tiêu** — Nút `BookmarkButton` có tên truy cập, đổi `aria-pressed` lạc quan, hoàn tác khi lỗi `500` và báo không còn khả dụng khi `404`.
- **Điều kiện & Dữ liệu** — `BookmarkButton` với mock API thành công/500/404.
- **Bước** — Bấm nút lưu trong từng kịch bản phản hồi.
- **Kết quả mong đợi** — Cập nhật và hoàn tác chính xác không trùng yêu cầu.
- **Bằng chứng** — [BookmarkButton.test.tsx](../../../frontend/src/features/workflow/BookmarkButton.test.tsx#L20)

### WF-BF-CT-02

- **UC** — UC-WF-BF-02
- **Mục tiêu** — Bộ lọc "Saved only" lọc hoàn toàn trên máy khách không gọi API và chuyển tiêu điểm về tiêu đề trang khi bỏ lưu dòng cuối cùng.
- **Điều kiện & Dữ liệu** — Trang `/workflows` có danh sách đã tải.
- **Bước** — Bật bộ lọc "Saved only" rồi bỏ lưu mục cuối.
- **Kết quả mong đợi** — Không có HTTP request mới; hiện trạng thái rỗng `filterEmpty` và đưa tiêu điểm về tiêu đề trang.
- **Bằng chứng** — [WorkflowsListSaved.test.tsx](../../../frontend/src/features/workflow/WorkflowsListSaved.test.tsx#L49)

### WF-BF-CT-03

- **UC** — UC-WF-BF-03
- **Mục tiêu** — Nút `ForkButton` đặt `aria-busy` khi chờ, điều hướng sang bản nháp mới sau `201`, hiện liên kết `"Forked from"` và giữ nút thử lại khi lỗi `500`.
- **Điều kiện & Dữ liệu** — `ForkButton` trên trang chi tiết workflow.
- **Bước** — Bấm Sao chép với phản hồi 201 và 500.
- **Kết quả mong đợi** — Điều hướng đúng `/workflows/{id mới}` và xử lý lỗi giữ khả năng thử lại.
- **Bằng chứng** — [ForkButton.test.tsx](../../../frontend/src/features/workflow/ForkButton.test.tsx#L45)

### WF-BF-CT-04

- **UC** — UC-WF-BF-01, UC-WF-BF-03
- **Mục tiêu** — Xác minh bảng ánh xạ lỗi S1-1 đến S1-9 cho cả lưu và sao chép.
- **Điều kiện & Dữ liệu** — Tập mã lỗi và cấu trúc phản hồi S1-1..S1-9.
- **Bước** — Chạy hàm ánh xạ lỗi trong `errorMapSlice1`.
- **Kết quả mong đợi** — Trả đúng thông điệp và hành động hồi phục cho mọi trường hợp.
- **Bằng chứng** — [errorMapSlice1.test.ts](../../../frontend/src/features/workflow/errorMapSlice1.test.ts)
