# Kiểm thử video theo kịch bản cảnh

Danh mục ca tiêu biểu cho [UC-COMP-01](README.md#uc-comp-01--báo-giá-kịch-bản-cảnh), [UC-COMP-02](README.md#uc-comp-02--khởi-chạy-và-ghép-video-dọc-từ-kịch-bản-đã-duyệt) và [UC-COMP-03](README.md#uc-comp-03--thử-lại-bước-hoặc-chạy-lại-lượt-composed-video). Ghi kết quả theo [hướng dẫn kiểm thử](../../TESTING.md).

## Unit test

### COMP-UT-01

- **Use case:** UC-COMP-01
- **Mục tiêu:** Kiểm tra toàn bộ giới hạn hợp đồng của `ComposedVideoPlan.of`: 1–6 cảnh (từ chối 0 và 7), lời đọc tối đa 300 ký tự, prompt tối đa 2.000 ký tự, mỗi cảnh đúng một nguồn ảnh, bắt buộc lời khi có giọng, chấp nhận dùng chung một ảnh cho hai cảnh, tiêu đề 1–120 ký tự không chứa ký tự điều khiển và từ chối NUL.
- **Điều kiện & dữ liệu:** Các kịch bản mẫu hợp lệ và vi phạm từng quy tắc trong `ComposedVideoPlanTest`.
- **Bước:** Gọi `ComposedVideoPlan.of(...)` với từng bộ tham số biên.
- **Kết quả mong đợi:** Chấp nhận đúng biên hợp lệ và ném `ConstraintViolationException` chỉ đúng tên trường vi phạm.
- **Bằng chứng:** [ComposedVideoPlanTest](../../../backend/modules/workflow/src/test/java/com/flowcortex/workflow/api/ComposedVideoPlanTest.java#L31).

### COMP-UT-02

- **Use case:** UC-COMP-01, UC-COMP-02
- **Mục tiêu:** Dịch kịch bản sang đúng chuỗi bước (`generate_speech`, `image.gen`, `still`, `concat_video`), gán chiều phóng to/thu nhỏ xen kẽ, tính thời lượng mỗi cảnh và khớp hợp đồng `contracts/examples/composed-video-jobs.json`.
- **Điều kiện & dữ liệu:** Các kịch bản 3 cảnh có ảnh ở cảnh 2, chỉ ảnh không giọng, 1 cảnh và 2 cảnh dùng chung 1 ảnh.
- **Bước:** Chạy trình biên dịch `ComposedVideoCompiler`.
- **Kết quả mong đợi:** Danh sách bước, thứ tự, thời lượng và tham số job khớp hoàn toàn hợp đồng.
- **Bằng chứng:** [ComposedVideoCompilerTest](../../../backend/modules/workflow/src/test/java/com/flowcortex/workflow/application/ComposedVideoCompilerTest.java).

### COMP-UT-03

- **Use case:** UC-COMP-01, UC-COMP-02
- **Mục tiêu:** Báo giá khớp tổng từng dòng, phát hiện bước chưa có giá, trả `503` khi công tắc tắt, chặn khởi động khi model sai, giữ thứ tự kiểm tra, từ chối `COMPOSED_VIDEO_PRICE_CHANGED`, tái sử dụng lượt theo `requestKey` kể cả khi thua cuộc đua.
- **Điều kiện & dữ liệu:** Các kịch bản dịch vụ trong `ComposedVideoServiceTest`.
- **Bước:** Gọi `quote` và `start` với từng điều kiện biên và đồng thời.
- **Kết quả mong đợi:** Mọi nhánh từ chối, chống lặp và tính giá hoạt động chính xác.
- **Bằng chứng:** [ComposedVideoServiceTest](../../../backend/modules/workflow/src/test/java/com/flowcortex/workflow/application/ComposedVideoServiceTest.java).

### COMP-UT-04

- **Use case:** UC-COMP-02
- **Mục tiêu:** Cảnh dùng ảnh tải lên chỉ đọc đúng tệp ảnh của riêng mình (`image`), cảnh vẽ ảnh và bước ghép không đọc nhầm upload, đồng thời không ảnh hưởng quy tắc upload của các workflow khác và không rò rỉ `runInput` vào `params`.
- **Điều kiện & dữ liệu:** Các bước của lượt composed video và lượt workflow thông thường.
- **Bước:** Kiểm tra dựng đầu vào bước trong `RunInputShapeTest` và `RemoteStepExecutorTest`.
- **Kết quả mong đợi:** Mỗi bước nhận đúng tập đầu vào tệp và tham số theo thiết kế.
- **Bằng chứng:** [RunInputShapeTest](../../../backend/modules/workflow/src/test/java/com/flowcortex/workflow/application/RunInputShapeTest.java) · [RemoteStepExecutorTest](../../../backend/modules/workflow/src/test/java/com/flowcortex/workflow/application/RemoteStepExecutorTest.java).

### COMP-UT-05

- **Use case:** UC-COMP-02
- **Mục tiêu:** Lượt composed video chấp nhận lời đọc dài hơn 10 giây, trong khi mọi workflow khác vẫn từ chối với `speech_too_long`.
- **Điều kiện & dữ liệu:** Kết quả bước `generate_speech` có thời lượng > 10 giây.
- **Bước:** Xử lý hoàn tất bước trong `RunAdvancerTest`.
- **Kết quả mong đợi:** Composed video đi tiếp thành công; workflow thường kết thúc lỗi `speech_too_long`.
- **Bằng chứng:** [RunAdvancerTest](../../../backend/modules/workflow/src/test/java/com/flowcortex/workflow/application/RunAdvancerTest.java).

### COMP-UT-06

- **Use case:** UC-COMP-03
- **Mục tiêu:** Thử lại cảnh có ảnh, cảnh vẽ ảnh và thử lại cả lượt chạy giữ đúng ảnh/đầu ra; người khác nhận `404` và workflow thường không còn thấy vẫn trả `404`.
- **Điều kiện & dữ liệu:** Lượt chạy composed video và workflow thường trong `ComposedVideoRetryTest`.
- **Bước:** Thực hiện thử lại bước và thử lại cả lượt với chủ và người khác.
- **Kết quả mong đợi:** Chủ lượt chạy phục hồi đúng bước; người không có quyền nhận `404`.
- **Bằng chứng:** [ComposedVideoRetryTest](../../../backend/modules/workflow/src/test/java/com/flowcortex/workflow/application/ComposedVideoRetryTest.java).

## Integration test

### COMP-IT-01

- **Use case:** UC-COMP-01, UC-COMP-02
- **Mục tiêu:** Chạy trọn luồng 3 cảnh (có ảnh tải lên ở cảnh 2, ảnh vẽ PNG & WebP, lời đọc 24 giây) với hai yêu cầu bắt đầu đồng thời cùng `requestKey`; kiểm tra đầu vào/tham số mọi job, `video.mp4`, tiêu đề lịch sử, tổng trừ credit đúng báo giá, danh sách workflow không đổi và người lạ nhận `404`.
- **Điều kiện & dữ liệu:** Ứng dụng Spring Boot với Postgres, MinIO, RabbitMQ và `ImageGeneration` giả lập.
- **Bước:** Báo giá, gọi song song hai `start`, hoàn tất từng job `generate_speech`, `still` (3 cảnh), `concat_video` rồi kiểm tra kết quả HTTP và sổ credit.
- **Kết quả mong đợi:** Chỉ tạo 1 lượt chạy, hoàn tất đủ 7 bước, ra `video.mp4`, tổng phí bằng `quote.totalCredits()`, người lạ nhận `404`.
- **Bằng chứng:** [threeScenesWithAPhotoBecomeOneVideoChargedAtTheQuote](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/ComposedVideoRoundTripIT.java#L131).

### COMP-IT-02

- **Use case:** UC-COMP-02
- **Mục tiêu:** Workflow hệ thống `Video theo kịch bản` là riêng tư, không có bước lưu sẵn, ẩn khỏi danh sách/marketplace và trả `404` khi đọc, chạy, sao chép hoặc đặt lịch trực tiếp.
- **Điều kiện & dữ liệu:** Migration khởi tạo workflow hệ thống và thành viên bất kỳ.
- **Bước:** Kiểm tra bảng `workflow`, `workflow_step` và gọi các tuyến HTTP quản lý workflow theo `ComposedVideoWorkflow.ID`.
- **Kết quả mong đợi:** Không xuất hiện trong danh sách và mọi tuyến thao tác theo ID trả `404`.
- **Bằng chứng:** [theSeededWorkflowIsPrivateEmptyAndAnswersAsUnknown](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/ComposedVideoRoundTripIT.java#L106).

### COMP-IT-03

- **Use case:** UC-COMP-03
- **Mục tiêu:** Thử lại bước chuyển động đọc đúng ảnh cảnh 2 (`image_2`), thử lại cả lượt từ bước ghép dùng lại tệp cũ, và việc tắt công tắc `composed-video` giữa chừng không cản trở lượt đang chạy hoặc thử lại.
- **Điều kiện & dữ liệu:** Lượt chạy 2 ảnh không giọng đọc, tắt cờ sau khi bắt đầu và cho bước 2 lỗi.
- **Bước:** Thử lại bước 2, hoàn tất lượt đầu, sau đó gọi `POST /api/v1/runs/{runId}/retry` từ `fromStepOrder: 3`.
- **Kết quả mong đợi:** Cả bước thử lại và lượt chạy lại đều đọc đúng tệp nguồn và hoàn tất `video.mp4`.
- **Bằng chứng:** [aRetriedMotionStepReadsItsOwnPhotoAndARetriedRunReusesTheEarlierFiles](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/ComposedVideoRoundTripIT.java#L202).

### COMP-IT-04

- **Use case:** UC-COMP-02
- **Mục tiêu:** Bước vẽ ảnh lỗi do hệ thống (`VENDOR_UNAVAILABLE`) được hoàn phí và các bước kế tiếp không bị trừ tiền.
- **Điều kiện & dữ liệu:** Kịch bản 2 cảnh vẽ ảnh, cảnh 2 trả lỗi nhà cung cấp 503.
- **Bước:** Khởi chạy và hoàn tất cảnh 1, chờ lượt kết thúc ở `error`.
- **Kết quả mong đợi:** Tổng trừ trên sổ credit chỉ bằng chi phí 2 bước đã hoàn tất của cảnh 1.
- **Bằng chứng:** [aPictureStepThatFailsForASystemReasonIsRefundedAndNothingLaterIsCharged](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/ComposedVideoRoundTripIT.java#L243).

### COMP-IT-05

- **Use case:** UC-COMP-02
- **Mục tiêu:** Mọi yêu cầu bắt đầu bị từ chối (ảnh người khác, ảnh hết hạn, giá thay đổi `COMPOSED_VIDEO_PRICE_CHANGED`, thiếu tín dụng) không tạo lượt chạy và không trừ bất kỳ khoản nào.
- **Điều kiện & dữ liệu:** Thành viên có số dư 1000 (sau đó hạ còn 1), ảnh của người khác, UUID ảnh không tồn tại và `agreedCredits` lệch 1.
- **Bước:** Gọi `videos.start(...)` lần lượt cho từng trường hợp vi phạm.
- **Kết quả mong đợi:** Ném đúng ngoại lệ tương ứng, `workflow_run` và `credit_ledger` của thành viên đều bằng 0.
- **Bằng chứng:** [aRefusedStartCreatesNoRunAndChargesNothing](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/ComposedVideoRoundTripIT.java#L262).

## Kiểm thử Worker (ffmpeg thật)

### COMP-WK-01

- **Use case:** UC-COMP-02
- **Mục tiêu:** Ghép thành công 3 ảnh khác định dạng/tỉ lệ (PNG dọc, JPEG ngang, WebP vuông) cùng WAV 24 giây thành một tệp MP4 720 × 1280 có âm thanh.
- **Điều kiện & dữ liệu:** Suite Python worker chạy ffmpeg thật.
- **Bước:** Thực thi chuỗi xử lý trong `test_composed_video.py`.
- **Kết quả mong đợi:** Xuất tệp MP4 đúng kích thước 720 × 1280 và có luồng âm thanh.
- **Bằng chứng:** [test_three_pictures_and_a_voice_become_one_vertical_video](../../../worker/tests/test_composed_video.py).

### COMP-WK-02

- **Use case:** UC-COMP-02
- **Mục tiêu:** Bước ghép `concat_video` nhận được 1 clip (có và không có lời đọc) và từ chối khi không có clip nào.
- **Điều kiện & dữ liệu:** Các đầu vào biên của bước ghép trong `test_concat_video.py`.
- **Bước:** Gọi kiểm tra xử lý `concat_video`.
- **Kết quả mong đợi:** 1 clip chuẩn hóa và xuất thành công; 0 clip bị từ chối bởi kiểm tra biên.
- **Bằng chứng:** [test_concat_video.py](../../../worker/tests/test_concat_video.py).

## Nghiệm thu thủ công

### COMP-AC-01

- **Use case:** UC-COMP-01, UC-COMP-02
- **Trạng thái:** Chưa tự động hóa (nghiệm thu đầu cuối từ thẻ kịch bản trong trò chuyện tới trình phát video thành phẩm).
- **Mục tiêu:** Xác nhận thành viên soạn kịch bản trên thẻ chat, xem báo giá từng bước, bấm tạo video và xem được video dọc 9:16 có lời đọc liền mạch trong lịch sử chạy.
- **Điều kiện & dữ liệu:** Môi trường bật `FLOWCORTEX_COMPOSED_VIDEO_ENABLED=true`, worker media đang chạy và tài khoản có đủ credit.
- **Bước:** Soạn kịch bản 3 cảnh trong chat (kết hợp ảnh tải lên và prompt), xem báo giá, xác nhận chạy và kiểm tra video đầu ra.
- **Kết quả mong đợi:** Video 9:16 phát mượt, ảnh đúng thứ tự từng cảnh và tổng credit trừ khớp đúng báo giá.
