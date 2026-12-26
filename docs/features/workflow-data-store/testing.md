# Kiểm thử kho dữ liệu của quy trình

Danh mục ca tiêu biểu cho [UC-WF-DS-01](README.md#uc-wf-ds-01--quản-lý-mục), [UC-WF-DS-02](README.md#uc-wf-ds-02--bước-đọc-một-mục) và [UC-WF-DS-03](README.md#uc-wf-ds-03--bước-ghi-một-mục). Ghi kết quả thực tế theo [hướng dẫn kiểm thử](../../TESTING.md).

## Unit test

### WF-DS-UT-01

- **UC** — UC-WF-DS-02
- **Mục tiêu** — Xác minh cú pháp tham chiếu `{data:KHÓA}`, phát hiện khóa chưa biết và cách đọc nguyên vẹn chuỗi văn bản/JSON gọn.
- **Điều kiện & Dữ liệu** — `DataStoreReferencesTest` và `DataStoreReadsTest`.
- **Bước** — Phân tích chuỗi tham chiếu và đọc giá trị theo loại.
- **Kết quả mong đợi** — Tách đúng khóa hợp lệ và chuyển đổi đầu ra chính xác.
- **Bằng chứng** — [DataStoreReferencesTest](../../../backend/modules/workflow/src/test/java/com/flowcortex/workflow/application/DataStoreReferencesTest.java) · [DataStoreReadsTest](../../../backend/modules/workflow/src/test/java/com/flowcortex/workflow/application/DataStoreReadsTest.java)

### WF-DS-UT-02

- **UC** — UC-WF-DS-03
- **Mục tiêu** — Xác minh `DataStoreSetStepExecutor`: ưu tiên `config.text` hơn đầu vào, nhận diện loại `json`/`text`, giữ chính xác số thập phân, từ chối khi không phải chủ quy trình hoặc vượt giới hạn.
- **Điều kiện & Dữ liệu** — `DataStoreSetStepExecutorTest` với chuỗi văn bản, JSON và lỗi quyền.
- **Bước** — Thực thi bước `data_store.set` với nhiều đầu vào và cấu hình.
- **Kết quả mong đợi** — Ghi đúng kiểu, trả `{key, dataType, sizeBytes}` hoặc lỗi `data_store_set_not_owner` / `data_store_set_invalid`.
- **Bằng chứng** — [DataStoreSetStepExecutorTest](../../../backend/modules/workflow/src/test/java/com/flowcortex/workflow/application/DataStoreSetStepExecutorTest.java#L69)

### WF-DS-UT-03

- **UC** — UC-WF-DS-02
- **Mục tiêu** — Xác minh `PrivateEntryGuard` phát hiện mọi lượt chạy đã đọc mục đang tắt `readable_by_runners` để chặn ghim kết quả mẫu.
- **Điều kiện & Dữ liệu** — Lịch sử đọc trực tiếp, qua quy trình con và qua bước dùng lại.
- **Bước** — Chạy các kịch bản trong `PrivateEntryGuardTest`.
- **Kết quả mong đợi** — Từ chối mọi lượt chạy có dấu vết đọc mục riêng tư.
- **Bằng chứng** — [PrivateEntryGuardTest](../../../backend/modules/workflow/src/test/java/com/flowcortex/workflow/application/PrivateEntryGuardTest.java)

### WF-DS-UT-04

- **UC** — UC-WF-DS-02
- **Mục tiêu** — Khóa chưa có chỉ là cảnh báo (`warnings`) ở `GET /readiness` (vẫn sẵn sàng chạy) và mức lưu ý (`data_store_key_missing`) khi xem trước nhập tệp.
- **Điều kiện & Dữ liệu** — Bước đọc `{data:khóa_chưa_có}` không có bước trước ghi.
- **Bước** — Chạy kiểm tra readiness và chấm điểm nhập tệp.
- **Kết quả mong đợi** — Không chặn lưu/chạy nhưng phát cảnh báo rõ ràng.
- **Bằng chứng** — [WorkflowReadinessTest](../../../backend/modules/workflow/src/test/java/com/flowcortex/workflow/application/WorkflowReadinessTest.java) · [ImportGradingTest](../../../backend/modules/workflow/src/test/java/com/flowcortex/workflow/application/ImportGradingTest.java)

## Component test

### WF-DS-CT-01

- **UC** — UC-WF-DS-01
- **Mục tiêu** — Bảng Kho dữ liệu trên trang chi tiết hỗ trợ tải, trạng thái rỗng, lỗi, tìm kiếm, thêm, sửa, xử lý xung đột `409` ("Tải bản hiện tại") và xác nhận xóa.
- **Điều kiện & Dữ liệu** — Các component trong `frontend/src/features/workflow/dataStore/`.
- **Bước** — Thực hiện CRUD và mô phỏng `409 DATA_STORE_CONFLICT`.
- **Kết quả mong đợi** — Giữ nội dung đang gõ khi xung đột và chỉ xóa sau xác nhận.
- **Bằng chứng** — [dataStore.test.tsx](../../../frontend/src/features/workflow/dataStore/dataStore.test.tsx)

### WF-DS-CT-02

- **UC** — UC-WF-DS-02
- **Mục tiêu** — Trình soạn gợi ý các khóa kho dữ liệu trong `ReferencePicker` (kể cả ở bước 1) và hiện cảnh báo khóa chưa có trong `ReadinessChecklist`.
- **Điều kiện & Dữ liệu** — `ReferencePicker` và `ReadinessChecklist` với danh sách mục kho dữ liệu.
- **Bước** — Mở gợi ý tham chiếu và xem khối mức sẵn sàng.
- **Kết quả mong đợi** — Hiển thị khóa gợi ý đúng vị trí và cảnh báo không chặn xuất bản.
- **Bằng chứng** — [ReferencePicker.test.tsx](../../../frontend/src/features/workflowBuilder/ReferencePicker.test.tsx) · [ReadinessChecklist.test.tsx](../../../frontend/src/features/workflowBuilder/ReadinessChecklist.test.tsx)

### WF-DS-CT-03

- **UC** — UC-WF-DS-03
- **Mục tiêu** — Trình soạn nêu rõ cạnh ô `text` của `data_store.set` rằng văn bản nhập trong bước sẽ đi theo bản sao và tệp xuất.
- **Điều kiện & Dữ liệu** — `ParamForm` mở với lược đồ bước `data_store.set`.
- **Bước** — Render biểu mẫu bước `data_store.set`.
- **Kết quả mong đợi** — Hiển thị lưu ý về phạm vi chia sẻ văn bản cấu hình.
- **Bằng chứng** — [ParamForm.test.tsx](../../../frontend/src/features/workflowBuilder/ParamForm.test.tsx)

## Integration test

### WF-DS-IT-01

- **UC** — UC-WF-DS-02
- **Mục tiêu** — Chủ quy trình đọc được mọi khóa kể cả ở bước 1; người chạy khác chỉ đọc mục bật `readable_by_runners` (cho cả `{data:KHÓA}` và `load_template`) và không phân biệt được khóa riêng tư với khóa không tồn tại.
- **Điều kiện & Dữ liệu** — `WorkflowDataStoreRunIT` với mục bật và tắt chia sẻ.
- **Bước** — Chạy workflow bằng chủ sở hữu và bằng thành viên khác.
- **Kết quả mong đợi** — Người khác nhận cùng lỗi `data_store_key_not_found` cho cả khóa tắt lẫn khóa không tồn tại.
- **Bằng chứng** — [WorkflowDataStoreRunIT](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/WorkflowDataStoreRunIT.java#L45)

### WF-DS-IT-02

- **UC** — UC-WF-DS-03
- **Mục tiêu** — Lượt chạy của chủ quy trình ghi mục bằng `data_store.set` để bước sau đọc được; lượt chạy người khác không bao giờ ghi được (kể cả mục đã bật); nhiều lượt chạy ghi đồng thời xếp hàng tuần tự và để lại một giá trị trọn vẹn.
- **Điều kiện & Dữ liệu** — `WorkflowDataStoreRunIT` với hai vai trò và nhiều lượt ghi song song.
- **Bước** — Chạy bước `data_store.set` đơn lẻ và đồng thời.
- **Kết quả mong đợi** — Lần ghi sau thắng mà không có dữ liệu nửa vời; người khác bị từ chối `data_store_set_not_owner`.
- **Bằng chứng** — [WorkflowDataStoreRunIT](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/WorkflowDataStoreRunIT.java)

### WF-DS-IT-03

- **UC** — UC-WF-DS-01
- **Mục tiêu** — Sửa/xóa từ tab cũ (`expectedUpdatedAt` lệch) trả `409 DATA_STORE_CONFLICT` giữ bản mới hơn; công tắc `readable_by_runners` mặc định tắt và được giữ nguyên khi ghi đè; công tắc mở cho lượt chạy chứ không mở API quản lý kho cho người khác.
- **Điều kiện & Dữ liệu** — `WorkflowDataStoreEndpointsIT`.
- **Bước** — Ghi tuần tự từ hai tab giả lập và gọi API kho bằng thành viên khác.
- **Kết quả mong đợi** — Trả `409` khi lệch thời điểm cập nhật và chặn API kho với người không sở hữu.
- **Bằng chứng** — [WorkflowDataStoreEndpointsIT](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/WorkflowDataStoreEndpointsIT.java)

### WF-DS-IT-04

- **UC** — UC-WF-DS-01
- **Mục tiêu** — Bản sao (`fork`) và tệp xuất/nhập chỉ mang theo các mục đã bật `readable_by_runners` và không bao giờ mang mục riêng tư.
- **Điều kiện & Dữ liệu** — `WorkflowTransferEndpointsIT` với workflow chứa cả mục bật và mục tắt.
- **Bước** — Fork và export/review/import workflow.
- **Kết quả mong đợi** — Chỉ các mục đã bật được chuyển sang, ở trạng thái tắt mặc định trên bản mới.
- **Bằng chứng** — [WorkflowTransferEndpointsIT](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/WorkflowTransferEndpointsIT.java)

### WF-DS-IT-05

- **UC** — UC-WF-DS-02
- **Mục tiêu** — Kết quả mẫu đã ghim tự ẩn khi chủ quy trình tắt công tắc `readable_by_runners` của mục mà lượt chạy đã đọc.
- **Điều kiện & Dữ liệu** — `WorkflowShowcaseIT`.
- **Bước** — Bật mục, ghim kết quả mẫu, rồi tắt mục và đọc lại showcase.
- **Kết quả mong đợi** — Kết quả mẫu bị ẩn ngay sau khi tắt mục.
- **Bằng chứng** — [aSampleOfARunThatReadADataStoreEntryShowsOnlyWhileTheEntryIsMarked](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/WorkflowShowcaseIT.java#L89)

### WF-DS-IT-06

- **UC** — UC-WF-DS-02
- **Mục tiêu** — Không ghim được lượt chạy đã đọc mục đang tắt kể cả gián tiếp qua quy trình con nhiều cấp, chạy lại, chạy lại của chạy lại hoặc dữ liệu kế thừa đã backfill.
- **Điều kiện & Dữ liệu** — `WorkflowDataStoreSampleIT`.
- **Bước** — Thử ghim các lượt chạy kế thừa qua nhiều tầng gọi và chạy lại.
- **Kết quả mong đợi** — Đều bị từ chối `422` bất kể nội dung kết quả đầu ra.
- **Bằng chứng** — [WorkflowDataStoreSampleIT](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/WorkflowDataStoreSampleIT.java)

### WF-DS-IT-07

- **UC** — UC-WF-DS-02
- **Mục tiêu** — Người chạy khác không đọc được mục đang tắt qua mọi đường gọi: quy trình gọi (`workflow.call`), chạy lô, lịch chạy và thẻ trò chuyện.
- **Điều kiện & Dữ liệu** — `WorkflowDataStoreOtherMemberIT` và `ChatDataStoreIT`.
- **Bước** — Kích hoạt chạy qua bốn kênh bằng tài khoản khác chủ.
- **Kết quả mong đợi** — Đều bị từ chối và không làm lộ giá trị mục riêng tư.
- **Bằng chứng** — [WorkflowDataStoreOtherMemberIT](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/WorkflowDataStoreOtherMemberIT.java) · [ChatDataStoreIT](../../../backend/boot/app/src/test/java/com/flowcortex/app/chat/ChatDataStoreIT.java)
