# Kiểm thử tạo video quảng cáo

Danh mục ca tiêu biểu cho [UC-PV-01](README.md#uc-pv-01--tạo-video-từ-thông-tin-sản-phẩm). Liên kết dưới đây trỏ tới mã test dùng để đối chiếu hành vi. Ghi kết quả đạt, thất bại hoặc bỏ qua từ lần chạy cụ thể theo [hướng dẫn kiểm thử](../../TESTING.md).

## Unit test

### PV-INPUT-01

Hai upload ID khác nhau chứa cùng dữ liệu bị chặn ở bước kiểm tra ảnh và khi gọi thẳng API tạo lượt chạy. Migration mặc định bật `image.inspect`. Khi không có model AI nào chạy được, API kiểm tra ảnh trả `unavailable` và API tạo lượt chạy vẫn xử lý được ảnh hợp lệ. Khi Admin tắt AI, service không gọi model. Với cảnh báo AI, Ad Video chờ xác nhận và dùng lại ID ảnh đã tải. [Trạng thái mặc định trong AI Catalog](../../../backend/boot/app/src/test/java/com/flowcortex/app/llm/ModelCatalogCoverageIT.java#L73) · [Kiểm tra HTTP và lượt chạy](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/AdVideoRoundTripIT.java#L54) · [Kiểm tra khi tắt AI](../../../backend/modules/llm/src/test/java/com/flowcortex/llm/inspection/ImageInspectionServiceTest.java#L34) · [Kiểm tra dialog](../../../frontend/src/features/workflow/ad-video/AdVideoStartForm.test.tsx#L145)

### PV-INPUT-02

Ảnh WebP được lưu với loại `image/png` vẫn qua bước kiểm tra, được ghi nhận và sao chép vào lượt chạy với loại `image/webp`; tệp văn bản đổi tên thành PNG vẫn bị từ chối. Mỗi lý do từ chối trả đúng mã `expired_image`, `image_too_large` hoặc `invalid_image`. Khi ảnh hết hạn, biểu mẫu tự tải lại một lần và chỉ tạo một lượt chạy; hết hạn lần nữa thì báo lỗi và không tạo lượt chạy. Sửa biểu mẫu trong lúc tải lại sẽ dừng lần gửi đó. [Loại ảnh khi bắt đầu](../../../backend/modules/media/src/test/java/com/flowcortex/media/application/MediaJobsImplTest.java#L936) · [Loại ảnh khi kiểm tra](../../../backend/modules/media/src/test/java/com/flowcortex/media/application/MediaJobsImplTest.java#L969) · [Mã lỗi](../../../backend/modules/workflow/src/test/java/com/flowcortex/workflow/application/advideo/AdVideoInputChecksTest.java#L60) · [Tự tải lại](../../../frontend/src/features/workflow/ad-video/AdVideoStartForm.test.tsx#L192) · [Hết hạn lần nữa](../../../frontend/src/features/workflow/ad-video/AdVideoStartForm.test.tsx#L208)

### PV-UT-01

Đọc thời lượng từ hợp đồng dùng chung. Kỳ vọng khớp hằng số của workflow. [Kiểm tra thời lượng](../../../backend/modules/workflow/src/test/java/com/flowcortex/workflow/api/AdVideoDurationLimitTest.java#L18)

### PV-UT-02

Gọi dịch vụ khi tính năng bị tắt hoặc điều kiện khởi chạy từ chối. Kỳ vọng không tạo lượt chạy. Khi điều kiện khởi chạy từ chối, dịch vụ dừng trước khi tra cứu upload. [Tính năng bị tắt](../../../backend/modules/workflow/src/test/java/com/flowcortex/workflow/application/advideo/AdVideoServiceTest.java#L81) · [Điều kiện khởi chạy từ chối](../../../backend/modules/workflow/src/test/java/com/flowcortex/workflow/application/advideo/AdVideoServiceTest.java#L92)

### PV-UT-03

Giả lập thiếu credit ở clip đầu hoặc clip thứ hai. Kỳ vọng clip thứ hai không được điều phối nếu clip đầu bị chặn. Nếu clip thứ hai bị chặn, hệ thống yêu cầu hủy clip đầu. [Thiếu credit ở clip 1](../../../backend/modules/workflow/src/test/java/com/flowcortex/workflow/application/AdVideoParallelDispatchTest.java#L443) · [Thiếu credit ở clip 2](../../../backend/modules/workflow/src/test/java/com/flowcortex/workflow/application/AdVideoParallelDispatchTest.java#L455)

### PV-UT-04

**UC-PV-01 · Unit.** Khởi chạy với hai ảnh đã xác nhận. Dịch vụ sao chép ảnh trước khi lưu lượt chạy, gắn ảnh sau khi lưu và giữ thứ tự `image_1`, `image_2` trong đầu vào các bước cần ảnh. [snapshotsConfirmedMetadataAndOrderedAssets](../../../backend/modules/workflow/src/test/java/com/flowcortex/workflow/application/advideo/AdVideoServiceTest.java#L117)

### PV-UT-05

**UC-PV-01 · Unit.** Cho bốn luồng cùng yêu cầu điều phối một lượt chạy. Hệ thống phát đúng hai tác vụ, mỗi bước tạo clip nhận đúng một tác vụ. [concurrentAdvancesDispatchEachClipExactlyOnce](../../../backend/modules/workflow/src/test/java/com/flowcortex/workflow/application/AdVideoParallelDispatchTest.java#L385)

### PV-UT-06

**UC-PV-01 · Unit.** Cho clip 2 thất bại rồi trả lỗi hủy của clip 1. Hệ thống giữ lỗi gốc, ghi `sibling_failed` cho clip 1, hoàn credit cho clip đó và không gửi tác vụ kết xuất. [firstErrorWinsSiblingCancelsWithRefundAndCompletedSiblingIsKept](../../../backend/modules/workflow/src/test/java/com/flowcortex/workflow/application/AdVideoParallelDispatchTest.java#L407)

### PV-UT-07

**UC-PV-01 · Unit.** Duyệt tự động bước duyệt kịch bản và keyframe. Kịch bản được lưu thành bản sửa số 1, đầu ra mang `sourceRevisionId`; keyframe giữ nguyên payload, không có bản sửa; lượt chạy vẫn `running`. Mọi trường hợp thua cuộc đua (không còn lượt chạy hoặc bước, lượt chạy không còn `running`, bước không còn `pending`, đã có tác vụ duyệt, CAS hoàn tất trả 0) trả `false` và không ghi tác vụ. [Kịch bản](../../../backend/modules/workflow/src/test/java/com/flowcortex/workflow/application/ReviewCheckpointAutoApproveTest.java#L90) · [Keyframe](../../../backend/modules/workflow/src/test/java/com/flowcortex/workflow/application/ReviewCheckpointAutoApproveTest.java#L110) · [Thua cuộc đua](../../../backend/modules/workflow/src/test/java/com/flowcortex/workflow/application/ReviewCheckpointAutoApproveTest.java#L139)

### PV-UT-08

**UC-PV-01 · Unit.** Bộ điều phối chỉ gọi duyệt tự động khi `autoApprove` là boolean `true` trên bước `APPROVAL_CHECKPOINT` (kịch bản hoặc keyframe); vắng mặt, `false`, chuỗi, số, `null`, JSON lỗi hoặc bước `qa.review` đều tạm dừng chờ người duyệt. [Duyệt tự động](../../../backend/modules/workflow/src/test/java/com/flowcortex/workflow/application/RunAdvancerTest.java#L760) · [Mặc định thủ công](../../../backend/modules/workflow/src/test/java/com/flowcortex/workflow/application/RunAdvancerTest.java#L797) · [qa.review](../../../backend/modules/workflow/src/test/java/com/flowcortex/workflow/application/RunAdvancerTest.java#L809)

### PV-UT-09

**UC-PV-01 · Unit.** Cấu hình bước nhận `autoApprove: true` chỉ ở bước duyệt kịch bản, giữ các khóa sẵn có; bước duyệt ảnh mở đầu (`keyframe_review`) và bản nháp không bật thì giữ nguyên cấu hình. [Cấu hình bước](../../../backend/modules/workflow/src/test/java/com/flowcortex/workflow/application/advideo/AdVideoStepConfigSupportAutoApproveTest.java#L22) · [Không tự duyệt ảnh](../../../backend/modules/workflow/src/test/java/com/flowcortex/workflow/application/advideo/AdVideoStepConfigSupportAutoApproveTest.java#L40)

### PV-UT-10

**UC-PV-01 · Unit (worker).** Quyết định `cancel_run` ở lần kiểm tra đầu, sau khi gửi tác vụ, trong lúc thăm dò và khi nhà cung cấp chưa xác nhận hủy đều kết thúc với `run_cancelled` mà không gửi lại. Nếu kiểm tra điều khiển ban đầu luôn lỗi, worker dừng thử sau giới hạn cấu hình và ném `TransientError`. [Lần kiểm tra đầu](../../../worker/tests/test_provider_control.py#L675) · [Sau khi gửi](../../../worker/tests/test_provider_control.py#L714) · [Khi thăm dò](../../../worker/tests/test_provider_control.py#L744) · [Chưa xác nhận hủy](../../../worker/tests/test_provider_control.py#L769) · [Giới hạn kiểm tra ban đầu](../../../worker/tests/test_provider_control.py#L823)

### PV-UT-11

**UC-PV-01 · Web slice.** `Idempotency-Key` hợp lệ được cắt khoảng trắng và chuyển cho dịch vụ khởi chạy; không có header thì không có khóa; gửi lại cùng khóa nhận cùng lượt chạy; khóa rỗng hoặc dài hơn 80 ký tự bị từ chối `400` và không tạo lượt chạy. [Khóa hợp lệ](../../../backend/modules/workflow/src/test/java/com/flowcortex/workflow/web/advideo/AdVideosControllerIdempotencyWebTest.java#L95) · [Quá dài](../../../backend/modules/workflow/src/test/java/com/flowcortex/workflow/web/advideo/AdVideosControllerIdempotencyWebTest.java#L122) · [Gửi lại](../../../backend/modules/workflow/src/test/java/com/flowcortex/workflow/web/advideo/AdVideosControllerIdempotencyWebTest.java#L142)

### PV-UT-12

**UC-PV-01 · Unit (worker).** Với H3, mọi ảnh của bước tạo clip đều được gửi: ảnh `firstFrameKey` là khung hình đầu, các ảnh còn lại là ảnh tham chiếu theo thứ tự đầu vào; khi không có `firstFrameKey`, mọi ảnh là ảnh tham chiếu. Quá 9 ảnh tham chiếu, độ phân giải `768p` hoặc thời lượng vượt giới hạn của độ phân giải bị từ chối mà không gọi dịch vụ. Clip H3 cũ có ảnh đầu tiên làm khung hình đầu không được dùng lại; dấu vân tay của yêu cầu có `firstFrameKey` và của nhà cung cấp khác giữ nguyên. [Nhiều ảnh](../../../worker/tests/test_h3_adapter.py#L146) · [Khung hình đầu chỉ định](../../../worker/tests/test_h3_adapter.py#L166) · [Quá số ảnh](../../../worker/tests/test_h3_adapter.py#L199) · [Độ phân giải và thời lượng](../../../worker/tests/test_h3_adapter.py#L232) · [Từ job tới dịch vụ](../../../worker/tests/test_h3_adapter.py#L294) · [Không dùng lại clip cũ](../../../worker/tests/test_vendor_jobs.py#L107) · [Dấu vân tay giữ nguyên](../../../worker/tests/test_vendor_jobs.py#L125)

### PV-UT-13

**UC-PV-01 · Unit và Web slice.** Khi tải ảnh MC bị tắt, khởi chạy và kiểm tra ảnh có `mcUploadId` bị từ chối `400` trước khi đọc ảnh, hỏi giới hạn hoặc tạo lượt chạy; MC có sẵn vẫn chạy được. Phản hồi mẫu video nêu `mcUploadEnabled` ở cả hai trạng thái. [Khởi chạy](../../../backend/modules/workflow/src/test/java/com/flowcortex/workflow/application/advideo/AdVideoServiceTest.java#L210) · [Kiểm tra ảnh](../../../backend/modules/workflow/src/test/java/com/flowcortex/workflow/application/advideo/AdVideoInputChecksTest.java#L25) · [MC có sẵn](../../../backend/modules/workflow/src/test/java/com/flowcortex/workflow/application/advideo/AdVideoServiceTest.java#L315) · [Phản hồi](../../../backend/modules/workflow/src/test/java/com/flowcortex/workflow/web/advideo/AdVideosControllerClipAvailabilityWebTest.java#L72)

### PV-UT-14

**UC-PV-01 · Unit (worker).** Liên kết ảnh cho dịch vụ clip sống bằng thời gian chạy tối đa của tác vụ, tối đa 3600 giây, mặc định 600 giây; dịch vụ nhận dữ liệu ảnh thì không ký liên kết. [Theo thời gian tác vụ](../../../worker/tests/test_video_adapters.py#L756) · [Mặc định và trần](../../../worker/tests/test_storage.py#L458) · [Không ký](../../../worker/tests/test_video_adapters.py#L727)

### PV-UT-15

**UC-PV-01 · Unit (worker).** Chỉ dẫn hệ thống gửi cho mô hình viết storyboard Showroom yêu cầu: bối cảnh theo mẫu bối cảnh hoặc ghi chú, rồi ảnh bối cảnh, rồi ảnh sản phẩm đầu tiên, và chỉ dùng phòng trưng bày tối khi không có ảnh nào; mô tả sản phẩm đúng như ảnh; không quay tới mặt sau khi không ảnh nào chụp mặt sau. Mẫu MC vẫn nhận đúng chỉ dẫn riêng của mẫu MC. Ca này kiểm tra chỉ dẫn được gửi, không kiểm tra video tạo ra. [Showroom](../../../worker/tests/test_openai_adapter.py#L1170) · [MC](../../../worker/tests/test_openai_adapter.py#L1193)

### PV-UT-16

**UC-PV-01 · Unit (worker).** Clip H3 có `firstFrameKey` mở đầu lệch với ảnh đã gửi được báo thất bại và tạo lại một lần; lệch lần thứ hai thì bước lỗi `provider_response_invalid` và không tạo lần ba. Kết quả so ảnh được ghi log. Không đọc được khung hình thì vẫn giao clip; nhà cung cấp khác hoặc yêu cầu không có `firstFrameKey` (Showroom) thì không kiểm tra. [Tạo lại](../../../worker/tests/test_opening_frame.py#L255) · [Lệch hai lần](../../../worker/tests/test_opening_frame.py#L277) · [Giao lại tác vụ](../../../worker/tests/test_opening_frame.py#L325) · [Không đọc được](../../../worker/tests/test_opening_frame.py#L384) · [Ghi log](../../../worker/tests/test_opening_frame.py#L390) · [Không kiểm tra](../../../worker/tests/test_opening_frame.py#L417)

### PV-UT-17

**UC-PV-01 · Unit (worker).** Với H3, ảnh khung hình đầu 720×1280 được gửi kèm dạng JPEG đúng kích thước đầu ra; ảnh sản phẩm không có `firstFrameKey` là ảnh tham chiếu và giữ liên kết; khóa chống trùng và dấu vân tay vẫn tính từ ảnh gốc. Ảnh vuông, ảnh ngang, ảnh không đọc được, độ phân giải khác và nhà cung cấp khác giữ nguyên ảnh khung hình đầu. [Ảnh chỉ định](../../../worker/tests/test_opening_frame.py#L444) · [Ảnh sản phẩm](../../../worker/tests/test_opening_frame.py#L476) · [Giữ nguyên](../../../worker/tests/test_opening_frame.py#L501)

## Component test

### PV-CT-01

Gửi biểu mẫu thiếu ảnh hoặc thiếu tên sản phẩm. Kỳ vọng hiển thị lỗi tương ứng và không gửi yêu cầu. [Thiếu ảnh](../../../frontend/src/features/workflow/ad-video/AdVideoStartForm.test.tsx#L203) · [Thiếu tên](../../../frontend/src/features/workflow/ad-video/AdVideoStartForm.test.tsx#L216)

### PV-CT-02

Chọn tệp AVI hoặc ảnh PNG 11 MiB rồi bấm khởi chạy. Kỳ vọng báo lỗi định dạng hoặc dung lượng và không gửi yêu cầu. [Định dạng](../../../frontend/src/features/workflow/ad-video/AdVideoStartForm.test.tsx#L249) · [Dung lượng](../../../frontend/src/features/workflow/ad-video/AdVideoStartForm.test.tsx#L260)

### PV-CT-03

Điền dữ liệu hợp lệ và mô phỏng tải ảnh thành công. Kỳ vọng tạo upload trước, gửi yêu cầu khởi chạy với mã upload và tỉ lệ 9:16 rồi mở trang lượt chạy. [Khởi chạy](../../../frontend/src/features/workflow/ad-video/AdVideoStartForm.test.tsx#L277)

### PV-CT-04

Chạm **Xem thử mẫu** để phát, chạm lần nữa để dừng, rồi chạm thẻ để chọn mẫu. Kỳ vọng chỉ thao tác cuối chọn mẫu để tiếp tục, kể cả khi thiết bị bật giảm chuyển động. [Kiểm tra thao tác cảm ứng](../../../frontend/src/features/workflow/ad-video/TemplateSampleVideo.test.tsx#L118)

### PV-CT-05

Sau khi đã thêm ảnh, rê chuột hoặc mở nút **Yêu cầu ảnh sản phẩm** bằng cảm ứng hay bàn phím. Kỳ vọng ghi chú nêu số lượng, định dạng và giới hạn dung lượng mà không mở trình chọn tệp. Nút **Thêm ảnh** đọc hướng dẫn khi không có lỗi; khi có lỗi, nút chỉ đọc thông báo lỗi để quy tắc định dạng không bị đọc hai lần. [Kiểm tra ghi chú tải ảnh](../../../frontend/src/features/workflow/ad-video/AdVideoStartForm.test.tsx#L195)

### PV-CT-06

Chọn hai ảnh có tên ngắn và dài. Mỗi chú thích chỉ chứa tên tệp và giữ tên đầy đủ trong thuộc tính `title`. [Kiểm tra nội dung chú thích](../../../frontend/src/features/workflow/ad-video/AdVideoStartForm.test.tsx#L173)

**Chưa tự động hóa.** Kiểm tra trên trình duyệt rằng tên dài rút gọn bằng dấu chấm lửng trên một dòng, các ô ảnh cao bằng nhau và lưới có ba cột từ 520 px.

### PV-CT-07

Chọn ảnh sản phẩm, chuyển sang mẫu MC và chọn bối cảnh có sẵn. Ảnh sản phẩm là ảnh duy nhất trong phần xem trước. Bảng tóm tắt hiển thị tên MC và bối cảnh. [Kiểm tra phần xem trước](../../../frontend/src/features/workflow/ad-video/AdVideoStartForm.test.tsx#L461)

**Chưa tự động hóa trong bộ kiểm thử.** Trên trình duyệt, thử ảnh sản phẩm nằm ngang với cả mẫu Showroom và MC. Kiểm tra ảnh sản phẩm hiển thị trọn vẹn. Chọn ảnh MC và bối cảnh từ mẫu có sẵn rồi chuyển sang tải tệp để kiểm tra tên hiển thị cập nhật đúng.
### PV-CT-08

Mở lượt Video quảng cáo có video kết xuất. Kỳ vọng thấy tiêu đề **Lượt chạy đã hoàn tất**, nhãn trạng thái, thời gian chạy, trình phát, một nút tải thành phẩm, nút tạo video khác và đánh giá gọn. Mở **Chi tiết lượt chạy** và xác nhận chưa có bước nào được chọn, đầu vào được thu gọn. Chọn bước để đọc kịch bản, xem phân cảnh, nghe giọng đọc hoặc xem clip. Khi chuyển thẳng giữa hai cảnh có tệp cùng tên, trình phát của cảnh cũ đóng và nút xem trước tải đúng clip của cảnh mới. Các mã nội bộ phải được ẩn, kể cả khi chứa trong dữ liệu cũ hoặc xuất hiện cùng nội dung hợp lệ. Dùng phím Enter để mở rồi thu gọn bước. [Màn hình kết quả](../../../frontend/src/features/workflow/RunProgressPage.test.tsx#L2465) · [Sơ đồ trên desktop](../../../frontend/src/features/workflow/RunProgressPage.test.tsx#L2644)

Kiểm tra khi cờ làm lại cảnh tắt, lượt chỉ có cảnh phải ẩn nút **Làm lại**, còn lượt có bước khớp khẩu hình vẫn cho chọn **Đồng bộ lại khẩu hình**. Khi bật cờ, chọn cảnh và kiểm tra yêu cầu làm lại cùng thao tác xác nhận credit. [Mặc định tắt](../../../frontend/src/features/workflow/ad-video/AdVideoShowcaseCard.test.tsx#L58) · [Khớp khẩu hình](../../../frontend/src/features/workflow/ad-video/AdVideoShowcaseCard.test.tsx#L70) · [Bật làm lại cảnh](../../../frontend/src/features/workflow/ad-video/AdVideoShowcaseCard.test.tsx#L82)

### PV-CT-09

Chọn duyệt **Tự động**. Với mẫu MC, biểu mẫu nói kịch bản được tự duyệt và lượt chạy vẫn dừng ở ảnh mở đầu; với mẫu Showroom, biểu mẫu nói video chạy liền mạch không dừng. [MC](../../../frontend/src/features/workflow/ad-video/AdVideoStartForm.test.tsx#L547) · [Showroom](../../../frontend/src/features/workflow/ad-video/AdVideoStartForm.test.tsx#L558)

### PV-CT-10

Với mẫu MC, khi phản hồi mẫu video không bật hoặc không nêu `mcUploadEnabled`, biểu mẫu chỉ có MC có sẵn và vẫn tải được ảnh bối cảnh; khi bật thì có chỗ tải ảnh MC. [Tắt hoặc thiếu](../../../frontend/src/features/workflow/ad-video/AdVideoStartForm.test.tsx#L521) · [Bật](../../../frontend/src/features/workflow/ad-video/AdVideoStartForm.test.tsx#L537)

## Integration test

### PV-IT-01

Cho clip 2 hoàn tất trước. Kỳ vọng chờ clip 1 trước khi gửi render, giữ thứ tự clip 1 rồi clip 2 và hoàn tất mọi bước khi có kết quả render. [Thứ tự clip](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/AdVideoParallelRoundTripIT.java#L66)

### PV-IT-02

Cho clip 2 thất bại. Kỳ vọng giữ lỗi gốc, ghi `sibling_failed` cho clip còn lại và không phát tác vụ render. [Lỗi clip](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/AdVideoParallelRoundTripIT.java#L122)

### PV-IT-03

Khởi chạy với dữ liệu mẫu, duyệt kịch bản và đưa clip quay liền mạch vào bước kết xuất. [Luồng thành công](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/AdVideoRoundTripIT.java#L53)

Khi nâng cấp, job và kết quả vẫn dùng `product_ad_v1` và `product_ad_storyboard_v1`. Migration giữ nguyên cấu hình profile của workflow, lượt chạy và phiên bản đã lưu. [Job kịch bản qua consumer](../../../worker/tests/test_provider_consumer.py#L71) · [Kết quả storyboard](../../../worker/tests/test_provider_capabilities.py#L154)

### PV-IT-04

Sửa kịch bản đang chờ duyệt. Kỳ vọng thêm bản sửa số 2, giữ cả hai bản và trỏ tới bản mới. Duyệt bản cũ dù gửi phiên bản tác vụ mới nhất nhận HTTP `409`. [Sửa kịch bản](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/ScriptRevisionApprovalIT.java#L75) · [Duyệt bản cũ](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/ScriptRevisionApprovalIT.java#L103)

### PV-IT-05

Trước khi duyệt không có tác vụ tạo lời đọc. Sau khi duyệt bản sửa và storyboard hoàn tất, tác vụ tạo lời đọc phải dùng đúng nội dung đã duyệt. [Chờ duyệt](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/ScriptRevisionApprovalIT.java#L143) · [Dùng bản đã duyệt](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/ScriptRevisionApprovalIT.java#L154)

### PV-IT-06

Yêu cầu dừng khi hai clip đang chạy. Kỳ vọng lượt chạy chuyển sang `cancelling`, mỗi clip nhận quyết định `cancel_run` qua RabbitMQ, render không được phát và lượt chạy chỉ chuyển sang `cancelled` sau khi cả hai nhánh kết thúc; clip đã hoàn tất trước khi hủy có hiệu lực được giữ. [Dừng lượt chạy](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/AdVideoParallelRoundTripIT.java#L160)

## Kiểm thử giao diện

### PV-UI-01

Sửa kịch bản và kiểm tra nút **Khôi phục bản đã lưu** xuất hiện cạnh **Lưu bản sửa**. Chọn tiếp tục chỉnh sửa sẽ giữ bản nháp và đưa focus về nút. Khi hoàn tác phần đã gõ, lưu thành công hoặc xác nhận khôi phục, nút biến mất. Với một phiên bản duy nhất, xác nhận khôi phục trả focus về ô soạn thảo và không gửi yêu cầu lưu. Nếu có bản mới từ tab khác, trình sửa tự hiển thị bản đó khi chưa có chỉnh sửa. Nếu đang có bản nháp dựa trên bản cũ, hệ thống giữ nội dung, hiện **Nạp bản mới nhất** và chặn lưu hoặc duyệt. [Đồng bộ bản hiện tại](../../../frontend/src/features/workflow/RunProgressPage.test.tsx#L1339) · [Bản nháp khi có xung đột](../../../frontend/src/features/workflow/RunProgressPage.test.tsx#L1356) · [Hiện nút khi có chỉnh sửa](../../../frontend/src/features/workflow/RunProgressPage.test.tsx#L1380) · [Khôi phục phiên bản](../../../frontend/src/features/workflow/RunProgressPage.test.tsx#L1425)

### PV-UI-02

Bấm **Lưu & Duyệt** trên bản nháp và giả lập yêu cầu duyệt thất bại sau khi lưu thành công. Lần thử lại duyệt cùng mã bản sửa và phiên bản tác vụ, tổng cộng chỉ có một yêu cầu tạo bản sửa. Khi lưu thủ công với phản hồi chậm, phần gõ tiếp vẫn còn sau khi bản đã gửi được lưu. [Thử duyệt lại](../../../frontend/src/features/workflow/RunProgressPage.test.tsx#L1179) · [Gõ tiếp trong khi lưu](../../../frontend/src/features/workflow/RunProgressPage.test.tsx#L1217)

## Nghiệm thu thủ công

### PV-AC-01

**Chưa tự động hóa trong danh mục này.** Dùng tài khoản đủ credit và ảnh mẫu trên môi trường đã bật tính năng. Duyệt kịch bản, chờ hoàn tất và mở video. Kỳ vọng video phát được, có hình và lời đọc, đúng tỉ lệ 9:16 và dài 10 giây. Lưu mã lượt chạy, phiên bản triển khai và ảnh hoặc video minh chứng.
