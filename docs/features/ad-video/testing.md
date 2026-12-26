# Kiểm thử tạo video quảng cáo

Danh mục ca tiêu biểu cho [Tạo video quảng cáo](README.md) ([UC-AV-01](README.md#uc-av-01--tạo-video-quảng-cáo-từ-thông-tin-sản-phẩm) đến [UC-AV-07](README.md#uc-av-07--cấu-hình-kiểm-tra-ảnh-ai)). Liên kết dưới đây trỏ tới mã test dùng để đối chiếu hành vi. Ghi kết quả đạt, thất bại hoặc bỏ qua từ lần chạy cụ thể theo [hướng dẫn kiểm thử](../../TESTING.md).

## Unit test

### AV-INPUT-01

- **UC** — [UC-AV-02](README.md#uc-av-02--kiểm-tra-ảnh-đầu-vào), [UC-AV-07](README.md#uc-av-07--cấu-hình-kiểm-tra-ảnh-ai)
- **Mục tiêu** — Xác minh chặn ảnh trùng nội dung, cấu hình mặc định bật `image.inspect`, hành vi khi tắt AI hoặc không có model và xác nhận dialog cảnh báo AI trên biểu mẫu.
- **Điều kiện** — Migration đã chạy cho `capability_catalog`; dịch vụ kiểm tra ảnh, backend tạo lượt chạy và giao diện biểu mẫu sẵn sàng.
- **Dữ liệu** — Hai `uploadId` khác nhau chứa cùng dữ liệu ảnh; trạng thái `image.inspect` bật/tắt; phản hồi cảnh báo AI `product_unclear` hoặc không có model khả dụng.
- **Bước** — Kiểm tra bảng `capability_catalog` sau migration; gọi `POST /api/v1/ad-videos/input-checks` và `POST /api/v1/ad-videos/runs` với hai ảnh trùng; gọi `ImageInspectionService` khi `image.inspect` tắt; gửi biểu mẫu gặp cảnh báo AI và bấm **Vẫn tiếp tục**.
- **Kết quả mong đợi** — Ảnh trùng bị chặn ở cả bước kiểm tra (`duplicate_image`) lẫn khi gọi thẳng tạo lượt chạy (`400`); mặc định migration bật `image.inspect`; khi tắt AI không gọi model (`SKIPPED`); khi không có model trả `unavailable` nhưng tạo lượt chạy vẫn xử lý ảnh hợp lệ; dialog cảnh báo chờ xác nhận rồi dùng lại đúng ảnh đã tải mà không tải lại.
- **Liên kết assertion** — [Trạng thái mặc định trong AI Catalog](../../../backend/boot/app/src/test/java/com/flowcortex/app/llm/ModelCatalogCoverageIT.java#L73) · [Kiểm tra HTTP và lượt chạy](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/AdVideoRoundTripIT.java#L54) · [Kiểm tra khi tắt AI](../../../backend/modules/llm/src/test/java/com/flowcortex/llm/inspection/ImageInspectionServiceTest.java#L34) · [Kiểm tra dialog](../../../frontend/src/features/workflow/ad-video/AdVideoStartForm.test.tsx#L145)

### AV-INPUT-02

- **UC** — [UC-AV-02](README.md#uc-av-02--kiểm-tra-ảnh-đầu-vào)
- **Mục tiêu** — Xác minh nhận diện định dạng theo nội dung tệp, ánh xạ mã lỗi ảnh và cơ chế tự tải lại một lần khi ảnh hết hạn.
- **Điều kiện** — Kho upload giả lập và `AdVideoInputChecks`, `MediaJobs`, `AdVideoStartForm` đang hoạt động.
- **Dữ liệu** — Dữ liệu WebP lưu dưới loại `image/png`; tệp văn bản lưu dưới loại `image/png`; các mã từ chối `upload.again`, `upload.imageTooLarge`, `upload.invalidImage`.
- **Bước** — Kiểm tra và sao chép ảnh WebP mang đuôi PNG vào lượt chạy; thử tệp văn bản đổi tên PNG; chạy `AdVideoInputChecks` với ba mã từ chối; kích hoạt `expired_image` một lần, hai lần liên tiếp và sửa biểu mẫu trong lúc tự tải lại.
- **Kết quả mong đợi** — Ảnh WebP được ghi nhận và sao chép với loại `image/webp`; tệp văn bản bị từ chối `upload.invalidImage`; từng lỗi trả đúng `expired_image`, `image_too_large`, `invalid_image`; hết hạn một lần tự tải lại và tạo đúng một lượt chạy; hết hạn lần nữa báo lỗi và không tạo lượt chạy; sửa biểu mẫu giữa chừng hủy lần gửi.
- **Liên kết assertion** — [Loại ảnh khi bắt đầu](../../../backend/modules/media/src/test/java/com/flowcortex/media/application/MediaJobsImplTest.java#L936) · [Loại ảnh khi kiểm tra](../../../backend/modules/media/src/test/java/com/flowcortex/media/application/MediaJobsImplTest.java#L969) · [Mã lỗi](../../../backend/modules/workflow/src/test/java/com/flowcortex/workflow/application/advideo/AdVideoInputChecksTest.java#L60) · [Tự tải lại](../../../frontend/src/features/workflow/ad-video/AdVideoStartForm.test.tsx#L191) · [Hết hạn lần nữa](../../../frontend/src/features/workflow/ad-video/AdVideoStartForm.test.tsx#L207) · [Sửa biểu mẫu lúc tải lại](../../../frontend/src/features/workflow/ad-video/AdVideoStartForm.test.tsx#L222)

### AV-UT-01

- **UC** — [UC-AV-01](README.md#uc-av-01--tạo-video-quảng-cáo-từ-thông-tin-sản-phẩm)
- **Mục tiêu** — Đảm bảo thời lượng video trong Java khớp hợp đồng dùng chung `contracts/limits.json`.
- **Điều kiện** — Biến hệ thống `flowcortex.contracts.dir` trỏ tới thư mục `contracts/`.
- **Dữ liệu** — Trường `adVideoDurationSeconds` trong `contracts/limits.json` và hằng `AdVideoWorkflow.VIDEO_DURATION_SECONDS`.
- **Bước** — Đọc `limits.json` và so sánh `adVideoDurationSeconds` với `AdVideoWorkflow.VIDEO_DURATION_SECONDS`.
- **Kết quả mong đợi** — Hai giá trị là số nguyên bằng nhau (`10`).
- **Liên kết assertion** — [Kiểm tra thời lượng](../../../backend/modules/workflow/src/test/java/com/flowcortex/workflow/api/AdVideoDurationLimitTest.java#L18)

### AV-UT-02

- **UC** — [UC-AV-01](README.md#uc-av-01--tạo-video-quảng-cáo-từ-thông-tin-sản-phẩm)
- **Mục tiêu** — Xác minh không tạo lượt chạy khi tính năng tắt hoặc điều kiện khởi chạy (`RunStartGuard`) từ chối.
- **Điều kiện** — `AdVideoService` khởi tạo với `enabled=false` hoặc một `RunStartGuard` ném ngoại lệ.
- **Dữ liệu** — `AdVideoDraft` hợp lệ và một `uploadId`.
- **Bước** — Gọi `AdVideoService.start(...)` trong từng điều kiện từ chối.
- **Kết quả mong đợi** — Trả `503` khi tính năng tắt; dừng trước khi gọi `media.resolveImageUploads` và không lưu `WorkflowRun` trong cả hai trường hợp.
- **Liên kết assertion** — [Tính năng bị tắt](../../../backend/modules/workflow/src/test/java/com/flowcortex/workflow/application/advideo/AdVideoServiceTest.java#L81) · [Điều kiện khởi chạy từ chối](../../../backend/modules/workflow/src/test/java/com/flowcortex/workflow/application/advideo/AdVideoServiceTest.java#L92)

### AV-UT-03

- **UC** — [UC-AV-01](README.md#uc-av-01--tạo-video-quảng-cáo-từ-thông-tin-sản-phẩm)
- **Mục tiêu** — Kiểm tra xử lý thiếu tín dụng khi điều phối song song clip 1 và clip 2.
- **Điều kiện** — Lượt chạy đến giai đoạn hai bước tạo clip song song, `CreditAccounts.debitForStep` giả lập trả `false` ở clip 1 hoặc clip 2.
- **Dữ liệu** — Lượt chạy có hai bước `generate_video` (bước 5 và 6) sẵn sàng điều phối.
- **Bước** — Gọi `advancer.advance(runId)` khi thiếu tín dụng ở clip 1 và khi chỉ thiếu ở clip 2.
- **Kết quả mong đợi** — Thiếu tín dụng ở clip 1 khiến clip 2 không được điều phối; thiếu tín dụng ở clip 2 chuyển lượt chạy sang `ERROR` và bộ điều khiển trả `CANCEL_SIBLING_FAILED` cho clip 1.
- **Liên kết assertion** — [Thiếu credit ở clip 1](../../../backend/modules/workflow/src/test/java/com/flowcortex/workflow/application/AdVideoParallelDispatchTest.java#L443) · [Thiếu credit ở clip 2](../../../backend/modules/workflow/src/test/java/com/flowcortex/workflow/application/AdVideoParallelDispatchTest.java#L455)

### AV-UT-04

- **UC** — [UC-AV-01](README.md#uc-av-01--tạo-video-quảng-cáo-từ-thông-tin-sản-phẩm)
- **Mục tiêu** — Kiểm tra thứ tự sao chép ảnh, lưu lượt chạy và bảo toàn thứ tự `image_1`, `image_2`.
- **Điều kiện** — Tính năng và media bật; workflow Ad Video đã có định nghĩa bước.
- **Dữ liệu** — Hai `uploadId` đã xác nhận tương ứng `image_1` và `image_2`.
- **Bước** — Gọi `AdVideoService.start(...)` với hai ảnh sản phẩm.
- **Kết quả mong đợi** — Dịch vụ sao chép ảnh trước khi lưu lượt chạy, gắn ảnh sau khi lưu và giữ nguyên thứ tự `image_1`, `image_2` trong đầu vào các bước cần ảnh.
- **Liên kết assertion** — [snapshotsConfirmedMetadataAndOrderedAssets](../../../backend/modules/workflow/src/test/java/com/flowcortex/workflow/application/advideo/AdVideoServiceTest.java#L117)

### AV-UT-05

- **UC** — [UC-AV-01](README.md#uc-av-01--tạo-video-quảng-cáo-từ-thông-tin-sản-phẩm)
- **Mục tiêu** — Đảm bảo điều phối đồng thời nhiều luồng không phát trùng tác vụ tạo clip.
- **Điều kiện** — Bốn luồng chờ cùng `CountDownLatch` để gọi `advancer.advance(runId)` đồng thời.
- **Dữ liệu** — Lượt chạy có hai bước tạo clip ở trạng thái `PENDING`.
- **Bước** — Mở cổng cho bốn luồng chạy song song và đợi tất cả kết thúc.
- **Kết quả mong đợi** — Hệ thống phát đúng hai tác vụ tạo clip (bước 5 và 6), mỗi bước đúng một lần.
- **Liên kết assertion** — [concurrentAdvancesDispatchEachClipExactlyOnce](../../../backend/modules/workflow/src/test/java/com/flowcortex/workflow/application/AdVideoParallelDispatchTest.java#L385)

### AV-UT-06

- **UC** — [UC-AV-01](README.md#uc-av-01--tạo-video-quảng-cáo-từ-thông-tin-sản-phẩm)
- **Mục tiêu** — Xác minh quy tắc lỗi đầu tiên thắng, hoàn tín dụng cho nhánh bị hủy và không gửi tác vụ kết xuất.
- **Điều kiện** — Hai bước tạo clip đang chạy song song.
- **Dữ liệu** — Clip 2 trả lỗi `provider_request_failed` (`"clip 2 failed"`), sau đó clip 1 trả lỗi `sibling_failed`.
- **Bước** — Nạp kết quả lỗi clip 2, truy vấn quyết định điều khiển cho clip 1, rồi nạp kết quả `sibling_failed` của clip 1.
- **Kết quả mong đợi** — Lượt chạy giữ thông điệp lỗi gốc `"clip 2 failed"`, clip 1 nhận `CANCEL_SIBLING_FAILED`, ghi `sibling_failed`, được hoàn tín dụng và không có tác vụ kết xuất nào được phát.
- **Liên kết assertion** — [firstErrorWinsSiblingCancelsWithRefundAndCompletedSiblingIsKept](../../../backend/modules/workflow/src/test/java/com/flowcortex/workflow/application/AdVideoParallelDispatchTest.java#L407)

### AV-UT-07

- **UC** — [UC-AV-01](README.md#uc-av-01--tạo-video-quảng-cáo-từ-thông-tin-sản-phẩm), [UC-AV-04](README.md#uc-av-04--duyệt-ảnh-mở-đầu-mẫu-mc)
- **Mục tiêu** — Xác minh giao dịch tự duyệt điểm dừng cho kịch bản, keyframe và mọi tình huống thua cuộc đua.
- **Điều kiện** — `ReviewCheckpointTransactions` chạy với các repository giả lập.
- **Dữ liệu** — Bước `APPROVAL_CHECKPOINT` cấu hình `autoApprove: true` (kịch bản và `keyframe_review`); các trạng thái thiếu lượt chạy/bước hoặc thua CAS.
- **Bước** — Gọi `checkpoints.autoApprove(...)` cho từng loại điểm dừng và các nhánh thua cuộc đua.
- **Kết quả mong đợi** — Kịch bản lưu `ScriptRevision` số 1 và đầu ra mang `sourceRevisionId`; keyframe giữ nguyên payload và không tạo bản sửa; lượt chạy vẫn `RUNNING`; mọi nhánh thua cuộc đua trả `false` và không ghi tác vụ.
- **Liên kết assertion** — [Kịch bản](../../../backend/modules/workflow/src/test/java/com/flowcortex/workflow/application/ReviewCheckpointAutoApproveTest.java#L90) · [Keyframe](../../../backend/modules/workflow/src/test/java/com/flowcortex/workflow/application/ReviewCheckpointAutoApproveTest.java#L110) · [Thua cuộc đua](../../../backend/modules/workflow/src/test/java/com/flowcortex/workflow/application/ReviewCheckpointAutoApproveTest.java#L139)

### AV-UT-08

- **UC** — [UC-AV-01](README.md#uc-av-01--tạo-video-quảng-cáo-từ-thông-tin-sản-phẩm), [UC-AV-04](README.md#uc-av-04--duyệt-ảnh-mở-đầu-mẫu-mc)
- **Mục tiêu** — Xác minh bộ điều phối chỉ tự duyệt khi `autoApprove` là boolean `true` trên `APPROVAL_CHECKPOINT` và không bao giờ tự duyệt `qa.review`.
- **Điều kiện** — `RunAdvancer` chạy với các cấu hình JSON khác nhau cho bước duyệt.
- **Dữ liệu** — `autoApprove: true`, vắng mặt, `false`, chuỗi `"true"`, số `1`, `null`, JSON lỗi và bước loại `qa.review`.
- **Bước** — Gọi `advancer.advance(runId)` cho từng cấu hình.
- **Kết quả mong đợi** — Chỉ giá trị boolean `true` trên `APPROVAL_CHECKPOINT` gọi `autoApprove`; mọi trường hợp khác và `qa.review` đều gọi `pause` để chờ người duyệt.
- **Liên kết assertion** — [Duyệt tự động](../../../backend/modules/workflow/src/test/java/com/flowcortex/workflow/application/RunAdvancerTest.java#L760) · [Mặc định thủ công](../../../backend/modules/workflow/src/test/java/com/flowcortex/workflow/application/RunAdvancerTest.java#L797) · [qa.review](../../../backend/modules/workflow/src/test/java/com/flowcortex/workflow/application/RunAdvancerTest.java#L809)

### AV-UT-09

- **UC** — [UC-AV-01](README.md#uc-av-01--tạo-video-quảng-cáo-từ-thông-tin-sản-phẩm), [UC-AV-04](README.md#uc-av-04--duyệt-ảnh-mở-đầu-mẫu-mc)
- **Mục tiêu** — Đảm bảo cờ `autoApprove` chỉ tiêm vào bước duyệt kịch bản, tuyệt đối không tiêm vào `keyframe_review`.
- **Điều kiện** — `AdVideoStepConfigSupport.enrichStepConfig` với `AdVideoDraft` bật hoặc tắt `autoApprove`.
- **Dữ liệu** — Cấu hình bước `null`, `{"kind":"script_review"}`, `{"kind":"keyframe_review"}` và các bước không phải checkpoint.
- **Bước** — Gọi `enrichStepConfig(...)` cho từng loại bước và cấu hình.
- **Kết quả mong đợi** — Bước duyệt kịch bản nhận `autoApprove: true` và giữ các khóa sẵn có; `keyframe_review` và bản nháp không bật giữ nguyên cấu hình ban đầu.
- **Liên kết assertion** — [Cấu hình bước](../../../backend/modules/workflow/src/test/java/com/flowcortex/workflow/application/advideo/AdVideoStepConfigSupportAutoApproveTest.java#L22) · [Không tự duyệt ảnh](../../../backend/modules/workflow/src/test/java/com/flowcortex/workflow/application/advideo/AdVideoStepConfigSupportAutoApproveTest.java#L40)

### AV-UT-10

- **UC** — [UC-AV-05](README.md#uc-av-05--dừng-lượt-chạy-tạo-video), [UC-AV-01](README.md#uc-av-01--tạo-video-quảng-cáo-từ-thông-tin-sản-phẩm)
- **Mục tiêu** — Xác minh worker xử lý quyết định `cancel_run` ở mọi thời điểm và giới hạn thời gian chờ kiểm tra điều khiển ban đầu.
- **Điều kiện** — `ControlClient` chạy với broker RPC giả lập và adapter video ghi lại thao tác gửi/hủy.
- **Dữ liệu** — Phản hồi điều khiển `cancel_run` ở lần kiểm tra đầu, trong lúc gửi, trong lúc thăm dò, hủy nhà cung cấp chưa xác nhận (`HTTP 502`) và bộ lắng nghe điều khiển luôn timeout.
- **Bước** — Thực thi tác vụ video trong từng kịch bản hủy và kịch bản mất kênh điều khiển ban đầu.
- **Kết quả mong đợi** — Mọi nhánh `cancel_run` (kể cả khi nhà cung cấp chưa xác nhận hủy) kết thúc với `PermanentError(code="run_cancelled")` mà không gửi lại; khi kiểm tra điều khiển ban đầu luôn lỗi, worker dừng thử sau giới hạn cấu hình và ném `TransientError`.
- **Liên kết assertion** — [Lần kiểm tra đầu](../../../worker/tests/test_provider_control.py#L675) · [Sau khi gửi](../../../worker/tests/test_provider_control.py#L714) · [Khi thăm dò](../../../worker/tests/test_provider_control.py#L744) · [Chưa xác nhận hủy](../../../worker/tests/test_provider_control.py#L769) · [Giới hạn kiểm tra ban đầu](../../../worker/tests/test_provider_control.py#L823)

### AV-UT-11

- **UC** — [UC-AV-01](README.md#uc-av-01--tạo-video-quảng-cáo-từ-thông-tin-sản-phẩm)
- **Mục tiêu** — Kiểm tra xác thực và chuyển tiếp header tùy chọn `Idempotency-Key` trên `POST /api/v1/ad-videos/runs`.
- **Điều kiện** — Web slice MockMvc với `AdVideosController` và `IdempotencyKeyRejectionHandler`.
- **Dữ liệu** — Header `"  key-1  "`, không có header, khóa rỗng `"   "`, khóa 81 ký tự và khóa lặp `"replay-key"`.
- **Bước** — Gửi `POST /api/v1/ad-videos/runs` cho từng biến thể header.
- **Kết quả mong đợi** — Khóa hợp lệ được cắt khoảng trắng và chuyển xuống service; vắng mặt header truyền `null`; gửi lại cùng khóa trả cùng lượt chạy; khóa rỗng hoặc >80 ký tự trả `400` với lỗi trường `Idempotency-Key` và không gọi service.
- **Liên kết assertion** — [Khóa hợp lệ](../../../backend/modules/workflow/src/test/java/com/flowcortex/workflow/web/advideo/AdVideosControllerIdempotencyWebTest.java#L95) · [Quá dài](../../../backend/modules/workflow/src/test/java/com/flowcortex/workflow/web/advideo/AdVideosControllerIdempotencyWebTest.java#L122) · [Gửi lại](../../../backend/modules/workflow/src/test/java/com/flowcortex/workflow/web/advideo/AdVideosControllerIdempotencyWebTest.java#L142)

### AV-UT-12

- **UC** — [UC-AV-01](README.md#uc-av-01--tạo-video-quảng-cáo-từ-thông-tin-sản-phẩm)
- **Mục tiêu** — Xác minh cách gửi nhiều ảnh, giới hạn tham số và dấu vân tay chống tái sử dụng clip cũ cho nhà cung cấp H3.
- **Điều kiện** — Adapter H3 và cơ chế chọn ứng viên `vendor_jobs` trong worker.
- **Dữ liệu** — 2–10 ảnh tham chiếu, có/không `firstFrameKey`, độ phân giải `768p`/`720p`/`1080p`, thời lượng vượt trần và ứng viên clip H3 cũ.
- **Bước** — Gọi `submit_video`, thực thi `generate_video` qua H3 và kiểm tra `select_attach`/`fingerprint`.
- **Kết quả mong đợi** — `firstFrameKey` hoặc ảnh đầu làm `first_frame`, các ảnh còn lại làm `reference_image`; quá 9 ảnh tham chiếu, `768p` hoặc thời lượng vượt trần bị từ chối `contract_violation` trước khi gọi HTTP; clip H3 cũ tạo từ nhiều ảnh không được gắn lại; dấu vân tay một ảnh và nhà cung cấp khác giữ nguyên.
- **Liên kết assertion** — [Nhiều ảnh](../../../worker/tests/test_h3_adapter.py#L146) · [Khung hình đầu chỉ định](../../../worker/tests/test_h3_adapter.py#L166) · [Quá số ảnh](../../../worker/tests/test_h3_adapter.py#L199) · [Độ phân giải và thời lượng](../../../worker/tests/test_h3_adapter.py#L232) · [Từ job tới dịch vụ](../../../worker/tests/test_h3_adapter.py#L287) · [Không dùng lại clip cũ](../../../worker/tests/test_vendor_jobs.py#L97) · [Dấu vân tay giữ nguyên](../../../worker/tests/test_vendor_jobs.py#L113)

### AV-UT-13

- **UC** — [UC-AV-01](README.md#uc-av-01--tạo-video-quảng-cáo-từ-thông-tin-sản-phẩm), [UC-AV-02](README.md#uc-av-02--kiểm-tra-ảnh-đầu-vào)
- **Mục tiêu** — Kiểm tra chính sách tắt tải ảnh MC (`FLOWCORTEX_AD_VIDEO_MC_UPLOAD_ENABLED=false`) ở khởi chạy, kiểm tra ảnh và API danh mục mẫu.
- **Điều kiện** — `AdVideoService`, `AdVideoInputChecks` và `AdVideosController` với `mcUploadEnabled` tắt/bật.
- **Dữ liệu** — Yêu cầu mẫu MC kèm `mcUploadId` hoặc `mcPresetId` có sẵn.
- **Bước** — Gọi khởi chạy và kiểm tra ảnh có `mcUploadId` khi cờ tắt; khởi chạy với MC có sẵn; gọi `GET /api/v1/ad-videos/templates` ở cả hai trạng thái cờ.
- **Kết quả mong đợi** — Yêu cầu có `mcUploadId` khi cờ tắt bị từ chối `400` trước khi đọc ảnh, gọi guard hay tạo lượt chạy; MC có sẵn vẫn lưu và chạy được; API mẫu video trả đúng `mcUploadEnabled`.
- **Liên kết assertion** — [Khởi chạy](../../../backend/modules/workflow/src/test/java/com/flowcortex/workflow/application/advideo/AdVideoServiceTest.java#L210) · [Kiểm tra ảnh](../../../backend/modules/workflow/src/test/java/com/flowcortex/workflow/application/advideo/AdVideoInputChecksTest.java#L25) · [MC có sẵn](../../../backend/modules/workflow/src/test/java/com/flowcortex/workflow/application/advideo/AdVideoServiceTest.java#L315) · [Phản hồi](../../../backend/modules/workflow/src/test/java/com/flowcortex/workflow/web/advideo/AdVideosControllerClipAvailabilityWebTest.java#L72)

### AV-UT-14

- **UC** — [UC-AV-01](README.md#uc-av-01--tạo-video-quảng-cáo-từ-thông-tin-sản-phẩm)
- **Mục tiêu** — Đảm bảo thời hạn liên kết ảnh ký sẵn gửi cho dịch vụ clip khớp `maxRuntimeSeconds`, mặc định 600 giây và trần 3600 giây.
- **Điều kiện** — Helper giải quyết ảnh tham chiếu và lớp `Storage` trong worker.
- **Dữ liệu** — Tác vụ video với `by_url=True/False`, `maxRuntimeSeconds=1800` và yêu cầu ký 1800/7200 giây.
- **Bước** — Gọi `_resolve_reference_images(...)` và `storage.presigned_get_url(...)`.
- **Kết quả mong đợi** — Nhà cung cấp nhận URL được ký theo `maxRuntimeSeconds` (mặc định 600 giây, tối đa 3600 giây); nhà cung cấp nhận dữ liệu byte không ký URL.
- **Liên kết assertion** — [Theo thời gian tác vụ](../../../worker/tests/test_video_adapters.py#L756) · [Mặc định và trần](../../../worker/tests/test_storage.py#L458) · [Không ký](../../../worker/tests/test_video_adapters.py#L727)

### AV-UT-15

- **UC** — [UC-AV-01](README.md#uc-av-01--tạo-video-quảng-cáo-từ-thông-tin-sản-phẩm)
- **Mục tiêu** — Kiểm tra chỉ dẫn hệ thống cho storyboard mẫu Showroom ưu tiên bối cảnh và góc quay từ ảnh sản phẩm, không ảnh hưởng mẫu MC.
- **Điều kiện** — Adapter OpenAI trong worker với HTTP giả lập ghi lại system prompt.
- **Dữ liệu** — Yêu cầu storyboard cho `showroom-v1` và `mc-v1` kèm ảnh sản phẩm tham chiếu.
- **Bước** — Tạo yêu cầu storyboard cho cả hai mẫu và đọc nội dung system prompt gửi đi.
- **Kết quả mong đợi** — Mẫu Showroom ưu tiên theo thứ tự preset/ghi chú → ảnh bối cảnh → ảnh sản phẩm đầu tiên → phòng tối khi không có ảnh, chỉ quay mặt nhìn thấy trong ảnh và không xoay tới mặt sau nếu thiếu ảnh mặt sau; mẫu MC vẫn nhận đúng chỉ dẫn riêng của MC. Ca này kiểm tra chỉ dẫn gửi đi, không kiểm tra video tạo ra.
- **Liên kết assertion** — [Showroom](../../../worker/tests/test_openai_adapter.py#L1170) · [MC](../../../worker/tests/test_openai_adapter.py#L1193)

### AV-UT-16

- **UC** — [UC-AV-01](README.md#uc-av-01--tạo-video-quảng-cáo-từ-thông-tin-sản-phẩm)
- **Mục tiêu** — Xác minh `GET /api/v1/ad-videos/templates` công bố chính xác `clipAvailability` cho trạng thái mở, chặn khu vực và vượt giới hạn ngày.
- **Điều kiện** — Web slice MockMvc với `AdVideosController` và `ClipAvailabilityReader` giả lập.
- **Dữ liệu** — `ClipAvailability.open()`, `regionBlocked()`, `dailyLimit(5, 2026-12-18T17:00:00Z)`.
- **Bước** — Gọi `GET /api/v1/ad-videos/templates` cho từng trạng thái.
- **Kết quả mong đợi** — Trạng thái mở trả `available: true` không có `reason`; chặn khu vực trả `available: false`, `reason: "REGION"` và không có `limit`; giới hạn ngày trả `available: false`, `reason: "DAILY_LIMIT"`, `limit: 5` và `reopensAt`.
- **Liên kết assertion** — [Khả dụng](../../../backend/modules/workflow/src/test/java/com/flowcortex/workflow/web/advideo/AdVideosControllerClipAvailabilityWebTest.java#L82) · [Chặn khu vực](../../../backend/modules/workflow/src/test/java/com/flowcortex/workflow/web/advideo/AdVideosControllerClipAvailabilityWebTest.java#L101) · [Giới hạn ngày](../../../backend/modules/workflow/src/test/java/com/flowcortex/workflow/web/advideo/AdVideosControllerClipAvailabilityWebTest.java#L111)

## Component test

### AV-CT-01

- **UC** — [UC-AV-01](README.md#uc-av-01--tạo-video-quảng-cáo-từ-thông-tin-sản-phẩm)
- **Mục tiêu** — Kiểm tra chặn gửi biểu mẫu khi thiếu ảnh sản phẩm hoặc thiếu tên sản phẩm.
- **Điều kiện** — Biểu mẫu Tạo video quảng cáo đang ở bước nhập mẫu Showroom.
- **Dữ liệu** — Biểu mẫu có tên + mô tả nhưng không có ảnh; biểu mẫu có ảnh nhưng để trống tên sản phẩm.
- **Bước** — Bấm **Tạo video** trong từng trường hợp thiếu dữ liệu.
- **Kết quả mong đợi** — Hiển thị thông báo lỗi tương ứng và không gửi yêu cầu tạo upload hay tạo lượt chạy.
- **Liên kết assertion** — [Thiếu ảnh](../../../frontend/src/features/workflow/ad-video/AdVideoStartForm.test.tsx#L380) · [Thiếu tên](../../../frontend/src/features/workflow/ad-video/AdVideoStartForm.test.tsx#L393)

### AV-CT-02

- **UC** — [UC-AV-01](README.md#uc-av-01--tạo-video-quảng-cáo-từ-thông-tin-sản-phẩm)
- **Mục tiêu** — Kiểm tra từ chối tệp sai định dạng hoặc vượt quá giới hạn 10 MiB ngay khi chọn tệp.
- **Điều kiện** — Biểu mẫu Tạo video quảng cáo ở bước nhập ảnh sản phẩm.
- **Dữ liệu** — Tệp `holiday.avi` và tệp `huge.png` dung lượng 11 MiB.
- **Bước** — Chọn từng tệp trên ô ảnh sản phẩm rồi bấm **Tạo video**.
- **Kết quả mong đợi** — Hiển thị lỗi định dạng hoặc dung lượng kèm tên tệp và không gửi yêu cầu lên API.
- **Liên kết assertion** — [Định dạng](../../../frontend/src/features/workflow/ad-video/AdVideoStartForm.test.tsx#L431) · [Dung lượng](../../../frontend/src/features/workflow/ad-video/AdVideoStartForm.test.tsx#L446)

### AV-CT-03

- **UC** — [UC-AV-01](README.md#uc-av-01--tạo-video-quảng-cáo-từ-thông-tin-sản-phẩm)
- **Mục tiêu** — Kiểm tra chuỗi tải ảnh, khởi chạy lượt chạy với tỉ lệ 9:16 và điều hướng tới trang tiến độ.
- **Điều kiện** — Biểu mẫu hợp lệ, `FakeXhr` mô phỏng tải ảnh trả `200`, API trả lượt chạy `r1`.
- **Dữ liệu** — Tên `"Bình giữ nhiệt"`, mô tả `"Giữ nhiệt 12 tiếng"`, ảnh `front.png`.
- **Bước** — Nhập đầy đủ thông tin, bấm **Tạo video** và hoàn tất yêu cầu XHR tải ảnh.
- **Kết quả mong đợi** — Gọi `POST /api/v1/uploads` trước, rồi gọi `POST /api/v1/ad-videos/runs` với `uploadIds: ["up-1"]`, `video.aspectRatio: "9:16"` và điều hướng tới `/runs/r1`.
- **Liên kết assertion** — [Khởi chạy](../../../frontend/src/features/workflow/ad-video/AdVideoStartForm.test.tsx#L461)

### AV-CT-04

- **UC** — [UC-AV-01](README.md#uc-av-01--tạo-video-quảng-cáo-từ-thông-tin-sản-phẩm)
- **Mục tiêu** — Xác minh xem thử video mẫu bằng thao tác chạm không kích hoạt chọn mẫu, kể cả khi bật giảm chuyển động.
- **Điều kiện** — `TemplateChoiceStep` hiển thị trên thiết bị có `prefers-reduced-motion: reduce`.
- **Dữ liệu** — Thẻ mẫu Showroom kèm nút **Xem thử mẫu**.
- **Bước** — Chạm nút **Xem thử mẫu** lần một để phát, chạm lần hai để dừng, kiểm tra trạng thái `aria-pressed` và callback chọn mẫu.
- **Kết quả mong đợi** — Nút phát/dừng hoạt động độc lập, không gọi `onChoose` khi thao tác xem thử.
- **Liên kết assertion** — [Kiểm tra thao tác cảm ứng](../../../frontend/src/features/workflow/ad-video/TemplateSampleVideo.test.tsx#L118)

### AV-CT-05

- **UC** — [UC-AV-01](README.md#uc-av-01--tạo-video-quảng-cáo-từ-thông-tin-sản-phẩm)
- **Mục tiêu** — Kiểm tra khả năng truy cập của ghi chú yêu cầu ảnh tải lên và liên kết mô tả lỗi trên nút chọn ảnh.
- **Điều kiện** — Biểu mẫu Tạo video quảng cáo đã mở bước nhập ảnh.
- **Dữ liệu** — Ảnh `front.png`, tệp từ chối `holiday.avi`, tương tác rê chuột, chạm và bàn phím (`Enter`, `Space`, `Escape`).
- **Bước** — Thêm ảnh rồi mở ghi chú **Yêu cầu ảnh sản phẩm** bằng chuột, chạm và bàn phím; thử gửi thiếu ảnh và chọn tệp bị từ chối.
- **Kết quả mong đợi** — Ghi chú hiển thị đúng số lượng, định dạng, dung lượng mà không mở hộp chọn tệp; khi không có lỗi nút **Thêm ảnh** đọc hướng dẫn; khi có lỗi nút hiển thị gắn `aria-describedby` vào thông báo lỗi.
- **Liên kết assertion** — [Kiểm tra ghi chú tải ảnh](../../../frontend/src/features/workflow/ad-video/AdVideoStartForm.test.tsx#L309) · [Lỗi thiếu ảnh trên nút chọn](../../../frontend/src/features/workflow/ad-video/AdVideoStartForm.test.tsx#L354) · [Lỗi tệp bị từ chối](../../../frontend/src/features/workflow/ad-video/AdVideoStartForm.test.tsx#L368)

### AV-CT-06

- **UC** — [UC-AV-01](README.md#uc-av-01--tạo-video-quảng-cáo-từ-thông-tin-sản-phẩm)
- **Mục tiêu** — Xác minh chú thích tên tệp dưới từng ảnh sản phẩm và giới hạn tối đa 3 ảnh.
- **Điều kiện** — Biểu mẫu Tạo video quảng cáo ở bước chọn ảnh sản phẩm.
- **Dữ liệu** — Ảnh tên ngắn `front.png`, tên dài `anh-mu-bao-hiem-royal-chinh-hang-goc-nghieng.png`, ảnh thứ 3 `back.png` và ảnh thứ 4 `extra.png`.
- **Bước** — Tải lần lượt 2 ảnh, ảnh thứ 3 rồi thử ảnh thứ 4.
- **Kết quả mong đợi** — Mỗi chú thích chỉ chứa tên tệp và giữ tên đầy đủ trong thuộc tính `title`; từ chối ảnh thứ 4 với thông báo vượt giới hạn 3 ảnh.
- **Liên kết assertion** — [Kiểm tra nội dung chú thích](../../../frontend/src/features/workflow/ad-video/AdVideoStartForm.test.tsx#L274)
- **Chờ tự động hóa** — Kiểm tra trên trình duyệt rằng tên dài rút gọn bằng dấu chấm lửng trên một dòng, các ô ảnh cao bằng nhau và lưới có ba cột từ 520 px.

### AV-CT-07

- **UC** — [UC-AV-01](README.md#uc-av-01--tạo-video-quảng-cáo-từ-thông-tin-sản-phẩm)
- **Mục tiêu** — Xác minh khung xem trước 9:16 và bảng tóm tắt khi chuyển sang mẫu MC và chọn bối cảnh có sẵn.
- **Điều kiện** — Cả hai mẫu Showroom và MC đều khả dụng trong danh mục mẫu.
- **Dữ liệu** — Bản nháp sản phẩm có 1 ảnh, mẫu `mc-v1`, MC có sẵn `mc-nu-tre`, bối cảnh `bg-studio-minimal`.
- **Bước** — Nhập dữ liệu ở Showroom, quay lại bước 1 chuyển sang mẫu MC, mở tùy chỉnh chọn bối cảnh có sẵn và kiểm tra vùng xem trước trước khi khởi chạy.
- **Kết quả mong đợi** — Ảnh sản phẩm là ảnh duy nhất trong phần xem trước; bảng tóm tắt hiển thị đúng tên MC và bối cảnh; dữ liệu sản phẩm được giữ nguyên khi chuyển mẫu.
- **Liên kết assertion** — [Kiểm tra phần xem trước](../../../frontend/src/features/workflow/ad-video/AdVideoStartForm.test.tsx#L624)
- **Chờ tự động hóa** — Trên trình duyệt, thử ảnh sản phẩm nằm ngang với cả mẫu Showroom và MC để kiểm tra ảnh hiển thị trọn vẹn; chọn ảnh MC và bối cảnh từ mẫu có sẵn rồi chuyển sang tải tệp để kiểm tra tên hiển thị cập nhật đúng.

### AV-CT-08

- **UC** — [UC-AV-06](README.md#uc-av-06--xem-video-kết-quả)
- **Mục tiêu** — Kiểm tra màn hình **Lượt chạy đã hoàn tất**, mở/thu gọn **Chi tiết lượt chạy**, ẩn khóa nội bộ và cơ chế bật/tắt tùy chọn **Làm lại cảnh** cùng **Đồng bộ lại khẩu hình**.
- **Điều kiện** — Lượt chạy Tạo video quảng cáo đã `completed` có tệp `video.mp4` và các đầu ra trung gian; biến `VITE_AD_VIDEO_SCENE_REDO_ENABLED` tắt hoặc bật.
- **Dữ liệu** — Lượt chạy 7 bước Showroom, lượt chạy mẫu MC có/không có `lipsync_video`, dữ liệu chứa trường nội bộ (`requestKey`, JSON lỗi) và phản hồi `402` khi xác nhận chi phí làm lại.
- **Bước** — Mở trang kết quả, tải video, mở **Chi tiết lượt chạy**, chọn từng bước (kịch bản, storyboard, giọng đọc, clip 1, clip 2), nhấn phím Enter để mở/thu gọn; kiểm tra nút làm lại khi cờ tắt và khi cờ bật.
- **Kết quả mong đợi** — Hiển thị tiêu đề, trạng thái, thời gian chạy, trình phát, một nút tải thành phẩm, nút tạo video khác và đánh giá gọn; chuyển giữa hai cảnh đóng trình phát cũ và tải đúng clip mới; mọi mã nội bộ bị ẩn; khi cờ làm lại cảnh tắt, lượt không có khớp khẩu hình ẩn nút **Làm lại**, lượt có `lipsync_video` chỉ hiện **Đồng bộ lại khẩu hình**; khi cờ bật cho chọn cảnh làm lại và xử lý xác nhận credit `402`.
- **Liên kết assertion** — [Màn hình kết quả](../../../frontend/src/features/workflow/RunProgressPage.test.tsx#L2582) · [Sơ đồ trên desktop](../../../frontend/src/features/workflow/RunProgressPage.test.tsx#L2766) · [Mặc định tắt](../../../frontend/src/features/workflow/ad-video/AdVideoShowcaseCard.test.tsx#L58) · [Khớp khẩu hình](../../../frontend/src/features/workflow/ad-video/AdVideoShowcaseCard.test.tsx#L70) · [Bật làm lại cảnh](../../../frontend/src/features/workflow/ad-video/AdVideoShowcaseCard.test.tsx#L82)

### AV-CT-09

- **UC** — [UC-AV-01](README.md#uc-av-01--tạo-video-quảng-cáo-từ-thông-tin-sản-phẩm), [UC-AV-04](README.md#uc-av-04--duyệt-ảnh-mở-đầu-mẫu-mc)
- **Mục tiêu** — Xác minh thông điệp hiển thị trên biểu mẫu khi chọn chế độ duyệt **Tự động** cho mẫu MC và mẫu Showroom.
- **Điều kiện** — Biểu mẫu Tạo video quảng cáo với mẫu MC và Showroom đều khả dụng.
- **Dữ liệu** — Tùy chọn radio `Auto-approve` trên từng mẫu.
- **Bước** — Vào mẫu MC rồi chọn **Tự động**; vào mẫu Showroom rồi chọn **Tự động**.
- **Kết quả mong đợi** — Mẫu MC nêu rõ kịch bản được tự duyệt nhưng lượt chạy vẫn dừng ở ảnh mở đầu; mẫu Showroom nêu video chạy liền mạch không dừng.
- **Liên kết assertion** — [MC](../../../frontend/src/features/workflow/ad-video/AdVideoStartForm.test.tsx#L542) · [Showroom](../../../frontend/src/features/workflow/ad-video/AdVideoStartForm.test.tsx#L553)

### AV-CT-10

- **UC** — [UC-AV-01](README.md#uc-av-01--tạo-video-quảng-cáo-từ-thông-tin-sản-phẩm)
- **Mục tiêu** — Kiểm tra ẩn/hiện tab tải ảnh MC theo cờ `mcUploadEnabled` trong khi vẫn giữ tải ảnh bối cảnh.
- **Điều kiện** — Phản hồi `GET /api/v1/ad-videos/templates` trả `mcUploadEnabled: false`, vắng mặt hoặc `true`.
- **Dữ liệu** — Mẫu `mc-v1` ở trạng thái khả dụng.
- **Bước** — Mở biểu mẫu mẫu MC và kiểm tra các tab của vùng chọn MC và vùng tùy chỉnh bối cảnh.
- **Kết quả mong đợi** — Khi `mcUploadEnabled` tắt hoặc vắng mặt, chỉ hiện MC có sẵn và vẫn tải được ảnh bối cảnh; khi bật thì hiển thị tab và input tải ảnh MC.
- **Liên kết assertion** — [Tắt hoặc thiếu](../../../frontend/src/features/workflow/ad-video/AdVideoStartForm.test.tsx#L514) · [Bật](../../../frontend/src/features/workflow/ad-video/AdVideoStartForm.test.tsx#L532)

### AV-CT-11

- **UC** — [UC-AV-01](README.md#uc-av-01--tạo-video-quảng-cáo-từ-thông-tin-sản-phẩm)
- **Mục tiêu** — Xác minh biểu mẫu vô hiệu hóa nút **Tạo video** và hiển thị đúng lý do khi khu vực bị chặn hoặc chạm giới hạn ngày.
- **Điều kiện** — `GET /api/v1/ad-videos/templates` trả các trạng thái `clipAvailability` khác nhau.
- **Dữ liệu** — `REGION`, `DAILY_LIMIT` (limit 5, mở lại 00:00), và `available: true`.
- **Bước** — Mở bước nhập liệu mẫu Showroom cho từng phản hồi `clipAvailability`.
- **Kết quả mong đợi** — Nút **Tạo video** bị tắt kèm mô tả `aria-describedby` tương ứng cho `REGION` và `DAILY_LIMIT` (nêu hạn mức và giờ mở lại); khi khả dụng nút bật và không có dòng lý do.
- **Liên kết assertion** — [Chặn khu vực](../../../frontend/src/features/workflow/ad-video/AdVideoStartForm.test.tsx#L1177) · [Giới hạn ngày](../../../frontend/src/features/workflow/ad-video/AdVideoStartForm.test.tsx#L1188) · [Khả dụng](../../../frontend/src/features/workflow/ad-video/AdVideoStartForm.test.tsx#L1207)

## Integration test

### AV-IT-01

- **UC** — [UC-AV-01](README.md#uc-av-01--tạo-video-quảng-cáo-từ-thông-tin-sản-phẩm)
- **Mục tiêu** — Kiểm tra hội tụ hai clip song song khi clip 2 hoàn tất trước, giữ đúng thứ tự clip 1 rồi clip 2 trong bước kết xuất.
- **Điều kiện** — Môi trường tích hợp Postgres, RabbitMQ và object store với `parallel-clips-enabled=true`.
- **Dữ liệu** — Lượt chạy mẫu MC đã duyệt kịch bản và ảnh mở đầu, hai tác vụ clip đang chạy song song.
- **Bước** — Kiểm tra RPC điều khiển trả `CONTINUE`; trả kết quả thành công cho clip 2 trước, xác nhận chưa phát bước tiếp; trả kết quả clip 1, hoàn tất `lipsync_video` và kiểm tra thông điệp `render_video` rồi hoàn tất kết xuất.
- **Kết quả mong đợi** — Hệ thống chờ clip 1 hoàn tất trước khi phát `lipsync_video` và `render_video`; đầu vào kết xuất chứa `generated_video_1` trước `generated_video_2`; mọi bước chuyển `completed` và không phát trùng tác vụ kết xuất.
- **Liên kết assertion** — [Thứ tự clip](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/AdVideoParallelRoundTripIT.java#L66)

### AV-IT-02

- **UC** — [UC-AV-01](README.md#uc-av-01--tạo-video-quảng-cáo-từ-thông-tin-sản-phẩm)
- **Mục tiêu** — Xác minh giao thức điều khiển qua RabbitMQ khi một clip thất bại.
- **Điều kiện** — Môi trường tích hợp với hai clip đang chạy song song.
- **Dữ liệu** — Clip 2 trả lỗi `provider_request_failed` (`"wan clip 2 error"`), clip 1 sau đó trả `sibling_failed`.
- **Bước** — Gửi kết quả lỗi clip 2, gọi RPC điều khiển cho cả hai clip, rồi gửi kết quả `sibling_failed` của clip 1.
- **Kết quả mong đợi** — Lượt chạy giữ lỗi gốc `"wan clip 2 error"`, clip 1 nhận `CANCEL_SIBLING_FAILED` và ghi `sibling_failed`, clip đã xong/lỗi nhận `DISCARD_STALE`, và không phát `lipsync_video` hay `render_video`.
- **Liên kết assertion** — [Lỗi clip](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/AdVideoParallelRoundTripIT.java#L122)

### AV-IT-03

- **UC** — [UC-AV-01](README.md#uc-av-01--tạo-video-quảng-cáo-từ-thông-tin-sản-phẩm)
- **Mục tiêu** — Kiểm tra luồng trọn vẹn từ khởi chạy, duyệt kịch bản, sinh storyboard, lời đọc đến kết xuất và bảo toàn tương thích profile `product_ad_v1` / `product_ad_storyboard_v1`.
- **Điều kiện** — Môi trường tích hợp Postgres, RabbitMQ, object store và consumer/capabilities của worker.
- **Dữ liệu** — Sản phẩm `"Bình giữ nhiệt"`, 1 ảnh tải lên, fixture kịch bản `product_ad_v1` và storyboard `product_ad_storyboard_v1`.
- **Bước** — Khởi chạy lượt chạy, hoàn tất kịch bản, duyệt bản sửa, hoàn tất storyboard, lời đọc, clip quay liền mạch và kết xuất; kiểm tra consumer và capability storyboard trong worker.
- **Kết quả mong đợi** — Toàn bộ chuỗi bước hoàn tất đúng hợp đồng, giữ nguyên profile `product_ad_v1` và `product_ad_storyboard_v1` trên các workflow, lượt chạy và phiên bản đã lưu.
- **Liên kết assertion** — [Luồng thành công](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/AdVideoRoundTripIT.java#L73) · [Job kịch bản qua consumer](../../../worker/tests/test_provider_consumer.py#L71) · [Kết quả storyboard](../../../worker/tests/test_provider_capabilities.py#L154)

### AV-IT-04

- **UC** — [UC-AV-03](README.md#uc-av-03--duyệt-kịch-bản-lượt-chạy)
- **Mục tiêu** — Kiểm tra lưu bản sửa kịch bản bất biến và chặn duyệt bản sửa cũ bằng `409 Conflict`.
- **Điều kiện** — Lượt chạy đang dừng ở điểm duyệt kịch bản với bản sửa số 1.
- **Dữ liệu** — Nội dung chỉnh sửa mới `"Sửa kịch bản: giảm giá 20%"` và ID bản sửa cũ cùng `reviewTaskVersion` mới nhất.
- **Bước** — Gọi `POST /api/v1/review-tasks/{taskId}/revisions` để tạo bản sửa số 2; thử duyệt bản sửa số 1 dù gửi `expectedVersion` mới nhất.
- **Kết quả mong đợi** — Tạo bản sửa số 2, giữ cả hai bản và cập nhật `currentRevisionId`; yêu cầu duyệt bản cũ nhận `409 Conflict` và lượt chạy giữ nguyên `waiting_approval`.
- **Liên kết assertion** — [Sửa kịch bản](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/ScriptRevisionApprovalIT.java#L75) · [Duyệt bản cũ](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/ScriptRevisionApprovalIT.java#L103)

### AV-IT-05

- **UC** — [UC-AV-03](README.md#uc-av-03--duyệt-kịch-bản-lượt-chạy)
- **Mục tiêu** — Đảm bảo không phát tác vụ lời đọc trước khi duyệt và dùng đúng nội dung bản đã duyệt sau khi duyệt.
- **Điều kiện** — Lượt chạy đang dừng ở điểm duyệt kịch bản.
- **Dữ liệu** — Bản sửa mới `"Kịch bản được duyệt"` khác với bản gốc ban đầu.
- **Bước** — Kiểm tra hàng đợi trước khi duyệt; lưu và duyệt bản sửa mới, hoàn tất storyboard rồi đọc thông điệp `generate_speech`.
- **Kết quả mong đợi** — Không có `MediaJobRequested` hay thông điệp provider nào trước khi duyệt; sau khi duyệt và xong storyboard, tác vụ `generate_speech` mang đúng nội dung `"Kịch bản được duyệt"` và không chứa bản gốc.
- **Liên kết assertion** — [Chờ duyệt](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/ScriptRevisionApprovalIT.java#L143) · [Dùng bản đã duyệt](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/ScriptRevisionApprovalIT.java#L154)

### AV-IT-06

- **UC** — [UC-AV-05](README.md#uc-av-05--dừng-lượt-chạy-tạo-video)
- **Mục tiêu** — Xác minh dừng lượt chạy khi hai clip đang chạy qua `POST /api/v1/runs/{runId}/cancel` và kênh điều khiển RabbitMQ.
- **Điều kiện** — Môi trường tích hợp bật `flowcortex.workflow.cancel.enabled=true`, hai clip đang chạy song song.
- **Dữ liệu** — Lượt chạy mẫu MC đang ở bước 7 và 8 (hai clip).
- **Bước** — Gọi `POST /api/v1/runs/{runId}/cancel`, kiểm tra RPC điều khiển cho hai clip, trả kết quả từng clip cho đến khi cả hai kết thúc.
- **Kết quả mong đợi** — Lượt chạy chuyển `cancelling`, bước 9 và 10 chuyển `skipped`, cả hai clip nhận `CANCEL_RUN`, không phát render, lượt chạy chỉ chuyển `cancelled` sau khi cả hai nhánh kết thúc và clip đã hoàn tất trước khi hủy có hiệu lực vẫn giữ `completed`.
- **Liên kết assertion** — [Dừng lượt chạy](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/AdVideoParallelRoundTripIT.java#L160)

## Kiểm thử giao diện

### AV-UI-01

- **UC** — [UC-AV-03](README.md#uc-av-03--duyệt-kịch-bản-lượt-chạy)
- **Mục tiêu** — Kiểm tra khôi phục bản nháp kịch bản, quản lý focus và đồng bộ phiên bản mới từ tab khác.
- **Điều kiện** — Trang `RunProgressPage` mở một `ReviewTask` kịch bản ở trạng thái `pending`.
- **Dữ liệu** — Bản sửa số 1 (`rev1`), bản sửa số 2 (`rev2`) phát sinh từ tab khác và chỉnh sửa chưa lưu trên trình soạn thảo.
- **Bước** — Sửa nội dung để kiểm tra nút **Khôi phục bản đã lưu**, chọn giữ chỉnh sửa hoặc xác nhận khôi phục (với 1 hoặc 2 bản sửa), hoàn tác nội dung; mô phỏng `rev2` từ tab khác khi trình sửa đang sạch và khi đang có bản nháp cũ.
- **Kết quả mong đợi** — Nút khôi phục chỉ hiện khi có thay đổi; chọn tiếp tục giữ bản nháp và trả focus về nút; xác nhận khôi phục với 1 bản trả focus về ô soạn thảo và không gọi API lưu; trình sửa sạch tự cập nhật `rev2`; có bản nháp cũ thì giữ nội dung, hiện **Nạp bản mới nhất** và chặn lưu/duyệt cho đến khi nạp bản mới.
- **Liên kết assertion** — [Đồng bộ bản hiện tại](../../../frontend/src/features/workflow/RunProgressPage.test.tsx#L1458) · [Bản nháp khi có xung đột](../../../frontend/src/features/workflow/RunProgressPage.test.tsx#L1477) · [Hiện nút khi có chỉnh sửa](../../../frontend/src/features/workflow/RunProgressPage.test.tsx#L1501) · [Khôi phục phiên bản](../../../frontend/src/features/workflow/RunProgressPage.test.tsx#L1539)

### AV-UI-02

- **UC** — [UC-AV-03](README.md#uc-av-03--duyệt-kịch-bản-lượt-chạy)
- **Mục tiêu** — Kiểm tra thử duyệt lại sau **Lưu & Duyệt** lỗi tạm thời và giữ phần nhập thêm khi lưu thủ công đang chờ phản hồi.
- **Điều kiện** — Trang `RunProgressPage` mở `ReviewTask` kịch bản với phản hồi duyệt trả `503` lần đầu hoặc phản hồi lưu trả chậm.
- **Dữ liệu** — Nội dung chỉnh sửa `Draft caption!` và văn bản gõ nối ` first` / ` second`.
- **Bước** — Bấm **Lưu & Duyệt**, chờ lỗi duyệt rồi bấm **Duyệt** lần hai; thực hiện lưu thủ công rồi gõ tiếp văn bản trước khi API trả kết quả.
- **Kết quả mong đợi** — Lần thử duyệt lại gửi đúng `revisionId` và `expectedVersion` vừa tạo mà chỉ phát tổng cộng một yêu cầu tạo bản sửa; khi lưu thủ công chậm, phần gõ thêm vẫn còn nguyên trong ô soạn thảo sau khi bản đã gửi được lưu.
- **Liên kết assertion** — [Thử duyệt lại](../../../frontend/src/features/workflow/RunProgressPage.test.tsx#L1302) · [Gõ tiếp trong khi lưu](../../../frontend/src/features/workflow/RunProgressPage.test.tsx#L1340)

## Nghiệm thu thủ công

### AV-AC-01

- **UC** — [UC-AV-01](README.md#uc-av-01--tạo-video-quảng-cáo-từ-thông-tin-sản-phẩm), [UC-AV-03](README.md#uc-av-03--duyệt-kịch-bản-lượt-chạy), [UC-AV-06](README.md#uc-av-06--xem-video-kết-quả)
- **Mục tiêu** — Xác nhận đầu ra video quảng cáo thực tế phát được đầy đủ hình ảnh, lời đọc, tỉ lệ và thời lượng trên môi trường đích.
- **Điều kiện** — Môi trường đã bật tính năng Tạo video quảng cáo, tài khoản thành viên đủ tín dụng.
- **Dữ liệu** — Thông tin sản phẩm mẫu và ảnh sản phẩm hợp lệ.
- **Bước** — Khởi chạy lượt chạy từ biểu mẫu, duyệt kịch bản (và ảnh mở đầu nếu chọn mẫu MC), chờ lượt chạy hoàn tất rồi mở trình phát và tải video.
- **Kết quả mong đợi** — Video phát được, có hình ảnh và lời đọc khớp kịch bản đã duyệt, đúng tỉ lệ 9:16 và dài 10 giây; lưu mã lượt chạy, phiên bản triển khai và ảnh hoặc video minh chứng.
- **Trạng thái** — **Thủ công / Chờ tự động hóa** trong danh mục này.
