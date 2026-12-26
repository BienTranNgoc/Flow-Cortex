# Tạo video quảng cáo

Tính năng Tạo video quảng cáo cho phép thành viên tạo video dọc 9:16 dài 10 giây từ thông tin và ảnh sản phẩm theo hai mẫu Showroom (`showroom-v1`) và MC (`mc-v1`), đồng thời cho phép quản trị viên điều khiển bước kiểm tra ảnh bằng AI (`image.inspect`). Danh mục kiểm thử chi tiết nằm tại [testing.md](testing.md).

## UC-AV-01 — Tạo video quảng cáo từ thông tin sản phẩm

- **Tác nhân** — Thành viên.
- **Điều kiện trước** — Thành viên đã đăng nhập, tính năng Tạo video quảng cáo và dịch vụ media đang bật, mẫu đã chọn khả dụng theo `GET /api/v1/ad-videos/templates`, khu vực và hạn mức ngày cho phép tạo clip, đủ tín dụng dự kiến (hoặc đã xác nhận chi phí), và ảnh tham chiếu hợp lệ đã được tải lên theo yêu cầu biểu mẫu.
- **Luồng chính** —
  1. Trước khi nhập thông tin sản phẩm, thành viên có thể xem thử mẫu bằng cách rê chuột qua thẻ hoặc dùng nút **Xem thử mẫu** trên màn hình cảm ứng (chạm lại nút để dừng), rồi chọn thẻ mẫu để tiếp tục.
  2. Thành viên nhập thông tin sản phẩm, chọn 1–3 ảnh sản phẩm, chọn giọng đọc hoặc chế độ âm thanh, MC và bối cảnh tùy chọn. Mỗi ảnh đã chọn hiển thị một dòng tên tệp bên dưới ảnh xem trước (rút gọn bằng dấu chấm lửng khi vượt chiều rộng ô, rê chuột để xem tên đầy đủ). Khung xem trước 9:16 hiển thị toàn bộ ảnh sản phẩm đầu tiên; bảng tóm tắt hiển thị tên MC và bối cảnh đã chọn.
  3. Khi bấm **Tạo video**, hệ thống thực hiện [UC-AV-02](#uc-av-02--kiểm-tra-ảnh-đầu-vào) sau khi tải ảnh lên.
  4. Giao diện gửi `POST /api/v1/ad-videos/runs` (kèm header `Idempotency-Key` tùy chọn dài 1–80 ký tự sau khi cắt khoảng trắng). Backend sao chép ảnh đầu vào theo thứ tự `image_1`, `image_2`, `image_3` (cùng `mc`, `background` nếu có), lưu `WorkflowRun` và bản chụp bất biến `AdVideoInput`, rồi phát tác vụ sinh kịch bản.
  5. Sau khi kịch bản được duyệt (hoặc tự duyệt), hệ thống sinh storyboard và lời đọc, ghép và chờ duyệt ảnh mở đầu nếu là mẫu MC, điều phối song song hai tác vụ tạo clip video, khớp khẩu hình (với mẫu MC) và kết xuất video theo đúng thứ tự clip 1 trước clip 2.
- **Luồng thay thế** —
  - **Duyệt tự động kịch bản (`autoApprove`)** — Thành viên có thể bật `autoApprove` khi khởi chạy để tự động duyệt bước duyệt kịch bản: lượt chạy không chuyển sang `waiting_approval` ở bước này, bản kịch bản vẫn được lưu thành bản sửa số 1 để các bước sau dùng đúng bản đã duyệt. Với mẫu Showroom, lượt chạy đi đến hết không dừng; với mẫu MC, lượt chạy vẫn dừng ở bước duyệt ảnh mở đầu ([UC-AV-04](#uc-av-04--duyệt-ảnh-mở-đầu-mẫu-mc)). Khi `autoApprove` vắng mặt hoặc là `false`, hành vi duyệt thủ công giữ nguyên; bước `qa.review` không bao giờ tự duyệt. Nếu lượt chạy đã bị dừng hoặc bước đã được luồng khác xử lý, hệ thống không tạo tác vụ duyệt.
  - **Khóa lặp lại (`Idempotency-Key`)** — Gửi lại cùng khóa trả về cùng lượt chạy mà không tạo lượt chạy mới và không chạy lại kiểm tra chi phí hay sao chép ảnh.
- **Ngoại lệ** —
  - Tính năng hoặc media tắt: trả `503`, không tra cứu ảnh tải lên và không tạo lượt chạy.
  - Thiếu ảnh hoặc trường bắt buộc, tệp sai định dạng (chỉ nhận JPG, PNG, WebP) hoặc vượt quá 10 MiB: biểu mẫu báo lỗi và không gửi yêu cầu.
  - Khóa `Idempotency-Key` rỗng hoặc dài hơn 80 ký tự, thiếu nguồn MC cho mẫu MC, preset không hợp lệ, hoặc gửi `mcUploadId` khi `FLOWCORTEX_AD_VIDEO_MC_UPLOAD_ENABLED` tắt: trả `400` (với lỗi theo trường tương ứng), không tạo lượt chạy và không trừ tín dụng.
  - Khu vực bị chặn (`CLIP_REGION_BLOCKED`) trả `403`; vượt giới hạn lượt clip mỗi ngày (`CLIP_DAILY_LIMIT` kèm `limit` và `reopensAt`) trả `429`.
  - Thiếu tín dụng ở clip 1 chặn điều phối clip 2; thiếu tín dụng ở clip 2 kích hoạt hủy clip 1.
  - Một clip thất bại: backend ghi lỗi gốc, gửi quyết định `cancel_sibling_failed` để hủy nhánh còn lại (hoàn tín dụng cho nhánh bị hủy với mã `sibling_failed`), bỏ qua kết quả đến muộn và không gửi tác vụ kết xuất.
  - Bộ lắng nghe điều khiển của backend không phản hồi: worker thử lại tối đa `CONTROL_INITIAL_CHECK_TIMEOUT_SECONDS` (mặc định 180 giây) rồi trả tác vụ về hàng đợi như lỗi tạm thời; hết ngân sách thử lại, tác vụ kết thúc với `provider_request_failed` thay vì treo vô hạn.
  - Kết xuất thất bại: backend ghi lỗi kết xuất cho lượt chạy.
- **Kết quả** — Lượt chạy được tạo và điều phối đến khi có video kết xuất 9:16 dài 10 giây (sẵn sàng xem tại [UC-AV-06](#uc-av-06--xem-video-kết-quả)) hoặc kết thúc kèm mã lỗi gốc.
- **Kiểm thử** — [AV-UT-01](testing.md#av-ut-01) đến [AV-UT-09](testing.md#av-ut-09), [AV-UT-11](testing.md#av-ut-11) đến [AV-UT-16](testing.md#av-ut-16), [AV-CT-01](testing.md#av-ct-01) đến [AV-CT-07](testing.md#av-ct-07), [AV-CT-09](testing.md#av-ct-09) đến [AV-CT-11](testing.md#av-ct-11), [AV-IT-01](testing.md#av-it-01) đến [AV-IT-03](testing.md#av-it-03), [AV-AC-01](testing.md#av-ac-01).

## UC-AV-02 — Kiểm tra ảnh đầu vào

- **Tác nhân** — Thành viên.
- **Điều kiện trước** — Thành viên đã chọn và tải ảnh lên kho tạm (`POST /api/v1/uploads`) và bấm **Tạo video**.
- **Luồng chính** —
  1. Giao diện gọi `POST /api/v1/ad-videos/input-checks`.
  2. Backend xác minh quyền truy cập ảnh, xác định loại ảnh theo nội dung tệp thay vì phần mở rộng (tệp `photo.png` chứa dữ liệu WebP được nhận và xử lý như WebP), kiểm tra giới hạn 25 megapixel và phát hiện các tệp trùng dữ liệu kể cả khi thuộc hai vai trò khác nhau (`duplicate_image`).
  3. Khi mọi tệp hợp lệ và Quản trị viên đang bật `image.inspect`, AI xem ảnh theo vai trò và đối chiếu thông tin sản phẩm hoặc bối cảnh.
  4. Khi không có lỗi tệp và không có cảnh báo, hệ thống cho phép tiếp tục khởi chạy lượt chạy.
- **Luồng thay thế** —
  - **Tự tải lại ảnh hết hạn** — Nếu mọi lỗi trả về đều là `expired_image`, giao diện tự tải lại các ảnh đó và kiểm tra thêm một lần cho mỗi lần bấm **Tạo video**. Nếu thành viên sửa biểu mẫu trong lúc tải lại, lần gửi đó sẽ dừng.
  - **Cảnh báo AI hoặc AI gián đoạn** — Cảnh báo mở dialog Nodi, cho phép quay về sửa ảnh hoặc bấm **Vẫn tiếp tục** (tái sử dụng mã ảnh đã tải mà không tải lại). Nếu AI chưa kiểm tra được (`unavailable`), thành viên có thể chọn **Thử lại**.
  - **AI kiểm tra ảnh tắt** — Khi Quản trị viên tắt `image.inspect`, kiểm tra tệp vẫn hoạt động và phần AI trả `skipped`.
- **Ngoại lệ** —
  - Lỗi tệp (`invalid_image` khi nội dung không phải JPG/PNG/WebP hợp lệ, `image_too_large` khi ảnh vượt quá 25 megapixel, `expired_image` vẫn còn sau lần tự tải lại, hoặc `duplicate_image`): API trả `status: "blocked"` kèm mã lỗi theo từng ảnh; thành viên phải sửa trước khi tạo video. API tạo lượt chạy cũng kiểm tra lại dữ liệu dùng cho bản sao của lượt chạy.
  - Gửi `mcUploadId` khi tải ảnh MC bị tắt: trả `400` trước khi đọc ảnh hoặc gọi AI.
  - Vượt giới hạn tần suất kiểm tra đầu vào (12 lần/phút/thành viên) hoặc hết 16 giây chờ AI (ví dụ máy chỉ chạy model bằng CPU): trả `unavailable`.
- **Kết quả** — Trả kết quả kiểm tra (`clear`, `warning`, `unavailable`, `skipped` hoặc `blocked`). Bước kiểm tra không tạo lượt chạy và không trừ tín dụng tạo video.
- **Kiểm thử** — [AV-INPUT-01](testing.md#av-input-01), [AV-INPUT-02](testing.md#av-input-02), [AV-UT-13](testing.md#av-ut-13).

## UC-AV-03 — Duyệt kịch bản lượt chạy

- **Tác nhân** — Thành viên.
- **Điều kiện trước** — Lượt chạy đang tạm dừng ở `waiting_approval` tại bước duyệt kịch bản (`APPROVAL_CHECKPOINT`) với một `ReviewTask` đang `pending` và đã có bản sửa số 1 (`ScriptRevision`).
- **Luồng chính** —
  1. Thành viên xem kịch bản hiện tại, có thể chọn các phiên bản trong lịch sử để đối chiếu.
  2. Thành viên bấm **Duyệt**, gửi `POST /api/v1/review-tasks/{taskId}/approve` kèm `revisionId` và `expectedVersion`.
  3. Backend xác nhận bản sửa đang là bản hiện tại, đánh dấu tác vụ duyệt `approved`, lưu `approvedRevisionId` và điều phối tiếp storyboard cùng bước tạo lời đọc sử dụng đúng nội dung bản đã duyệt.
- **Luồng thay thế** —
  - **Sửa kịch bản trước khi duyệt** — Thành viên chỉnh sửa và bấm **Lưu bản sửa** (`POST /api/v1/review-tasks/{taskId}/revisions`). Hệ thống lưu bản sửa mới, giữ mọi bản cũ và trỏ `currentRevisionId` tới bản mới. Khi lưu thủ công, phần nhập thêm trong lúc chờ phản hồi vẫn nằm trong bản nháp.
  - **Lưu & Duyệt** — Lưu nội dung đã gửi rồi duyệt đúng phiên bản vừa tạo. Nếu đã lưu thành công nhưng yêu cầu duyệt thất bại, thành viên có thể bấm **Duyệt** để thử lại trên đúng phiên bản vừa lưu mà không tạo thêm bản sửa mới.
  - **Khôi phục bản đã lưu** — Khi có chỉnh sửa chưa lưu, nút **Khôi phục bản đã lưu** hiện cạnh **Lưu bản sửa**, kể cả khi lịch sử chỉ có một phiên bản. Hộp thoại xác nhận cho phép giữ bản nháp hoặc thay thế.
  - **Đồng bộ giữa nhiều tab** — Khi có bản mới từ tab khác, trình sửa đang sạch tự hiển thị bản mới. Nếu đang chỉnh trên bản cũ, trình sửa giữ nội dung đã nhập và hiện **Nạp bản mới nhất** trước khi cho phép lưu hoặc duyệt.
  - **Mở lại duyệt kịch bản** — Khi bước `generate_speech` lỗi `speech_too_long` hoặc `provider_request_failed` và chưa có bước tạo ảnh mở đầu, clip hay khớp khẩu hình hoàn tất, thành viên có thể gọi `POST /api/v1/ad-videos/runs/{runId}/script/reopen` để đưa lượt chạy về `waiting_approval` và chỉnh lại kịch bản.
- **Ngoại lệ** —
  - Gửi `expectedVersion` đã cũ, duyệt `revisionId` không còn là bản hiện tại hoặc tác vụ không còn `pending`: API trả `409 Conflict` và giữ nguyên trạng thái chờ duyệt.
  - Trước khi có bản sửa được duyệt, hệ thống không phát tác vụ tạo lời đọc.
- **Kết quả** — Kịch bản được chốt ở `approvedRevisionId`; lượt chạy chuyển về `running` và dùng đúng bản đã duyệt cho storyboard và lời đọc.
- **Kiểm thử** — [AV-IT-04](testing.md#av-it-04), [AV-IT-05](testing.md#av-it-05), [AV-UI-01](testing.md#av-ui-01), [AV-UI-02](testing.md#av-ui-02).

## UC-AV-04 — Duyệt ảnh mở đầu mẫu MC

- **Tác nhân** — Thành viên.
- **Điều kiện trước** — Lượt chạy mẫu MC (`mc-v1`) đã hoàn tất bước ghép ảnh mở đầu (`generate_keyframe`) và dừng ở `waiting_approval` tại bước `approve_mc_keyframe` (`kind: "keyframe_review"`).
- **Luồng chính** —
  1. Thành viên kiểm tra ảnh mở đầu đã ghép.
  2. Thành viên bấm duyệt (`POST /api/v1/review-tasks/{taskId}/approve`).
  3. Backend xác nhận tác vụ duyệt và bắt đầu điều phối hai tác vụ tạo clip song song với ảnh mở đầu làm khung hình đầu (`firstFrameKey`).
- **Luồng thay thế** —
  - **Tạo lại ảnh mở đầu** — Thành viên gửi `POST /api/v1/ad-videos/runs/{runId}/keyframes/regenerate` (có thể đổi `backgroundPresetId` hoặc `sceneNote`). Backend xóa tác vụ duyệt hiện tại, đặt lại bước `generate_keyframe` sang `attempt` tiếp theo, cập nhật đầu vào các bước tạo clip còn chờ nếu đổi ảnh bối cảnh và phát lại tác vụ ghép ảnh.
- **Ngoại lệ** —
  - Mỗi lượt chạy MC mới luôn dừng ở `waiting_approval` sau khi ghép xong ảnh mở đầu và không tạo clip nào trước khi thành viên duyệt, kể cả khi bật `autoApprove` (migration `V2026.12.23.971` bỏ cấu hình tự duyệt mà `V2026.12.23.955` đã đặt; lượt chạy khởi chạy trước đó giữ nguyên hành vi cũ).
  - Preset bối cảnh không hợp lệ trả `400`; thiếu tín dụng trả `402`; khu vực bị chặn trả `403`; lượt chạy không còn ở bước chờ duyệt ảnh mở đầu trả `409`.
- **Kết quả** — Ảnh mở đầu được duyệt để điều phối hai clip video, hoặc ảnh mở đầu mới được sinh lại để thành viên duyệt tiếp.
- **Kiểm thử** — [AV-UT-07](testing.md#av-ut-07), [AV-UT-08](testing.md#av-ut-08), [AV-UT-09](testing.md#av-ut-09), [AV-CT-09](testing.md#av-ct-09).

## UC-AV-05 — Dừng lượt chạy tạo video

- **Tác nhân** — Thành viên (chủ sở hữu lượt chạy; quản trị viên có thể dừng ở phạm vi vận hành).
- **Điều kiện trước** — Lượt chạy đang ở trạng thái `running` hoặc `waiting_approval` và tính năng hủy lượt chạy đang bật.
- **Luồng chính** —
  1. Thành viên gửi `POST /api/v1/runs/{id}/cancel`.
  2. Backend chuyển lượt chạy sang `cancelling`, bỏ qua (`skipped`) các bước chưa chạy và gửi quyết định `cancel_run` qua kênh điều khiển cho mọi clip video đang chạy.
  3. Worker hủy tác vụ tại nhà cung cấp (kể cả khi chưa xác nhận được việc hủy) và trả lỗi `run_cancelled`.
  4. Khi các clip đang chạy kết thúc, backend chuyển lượt chạy sang `cancelled` và không phát bước kết xuất.
- **Luồng thay thế** —
  - Nếu không có bước nào đang chạy khi nhận lệnh dừng, lượt chạy chuyển thẳng sang `cancelled`.
  - Clip đã hoàn tất trước khi lệnh hủy có hiệu lực vẫn được giữ trạng thái `completed`.
  - Gửi lặp lại yêu cầu dừng khi lượt chạy đã `cancelling` hoặc `cancelled` trả `200` không thay đổi trạng thái.
- **Ngoại lệ** —
  - Lượt chạy đã kết thúc (`completed` hoặc `error`): trả `409`.
  - Lượt chạy không tồn tại hoặc không thuộc thành viên: trả `404`.
  - Công tắc hủy lượt chạy đang tắt: trả `503`.
  - Hành vi cũ "để cả hai clip chạy tiếp tới khi xong" không còn áp dụng.
- **Kết quả** — Các bước chưa chạy bị bỏ qua, các clip đang chạy dừng với `run_cancelled` (hoặc giữ clip đã xong) và lượt chạy kết thúc ở `cancelled`.
- **Kiểm thử** — [AV-UT-10](testing.md#av-ut-10), [AV-IT-06](testing.md#av-it-06).

## UC-AV-06 — Xem video kết quả

- **Tác nhân** — Thành viên.
- **Điều kiện trước** — Lượt chạy Tạo video quảng cáo đã hoàn tất (`completed`) và có tệp video kết xuất.
- **Luồng chính** —
  1. Trang **Lượt chạy đã hoàn tất** hiển thị trạng thái, thời gian chạy nếu có, trình phát video, thông số, nút tải thành phẩm và nút tạo video khác.
  2. Thành viên có thể đánh giá ngay trong khối video.
  3. Thành viên mở **Chi tiết lượt chạy** để xem sơ đồ và đầu vào (mặc định thu gọn), chọn từng bước (bằng chuột hoặc phím Enter) để đọc kịch bản, xem phân cảnh, nghe giọng đọc hoặc xem trước hình và clip nếu có; bấm lại bước đang xem để thu gọn. Các khóa xử lý nội bộ không xuất hiện trong khung kết quả.
- **Luồng thay thế** —
  - **Đồng bộ lại khẩu hình và làm lại cảnh** — Thành viên có thể đồng bộ lại khẩu hình nếu lượt chạy có bước `lipsync_video`, hoặc chọn cảnh làm lại khi bật cờ hiển thị `VITE_AD_VIDEO_SCENE_REDO_ENABLED=true` (mặc định tùy chọn **Làm lại cảnh** bị ẩn). Yêu cầu `POST /api/v1/ad-videos/runs/{runId}/redo` tạo lượt chạy mới tái sử dụng các bước hợp lệ đã hoàn tất và chạy lại các bước đã chọn cùng các bước phụ thuộc phía sau.
  - Nếu lượt chạy hoàn tất nhưng không có tệp kết xuất cuối, giao diện hiển thị khung kết quả theo từng bước chuẩn.
- **Ngoại lệ** —
  - Bước yêu cầu làm lại không thuộc `generate_video` / `lipsync_video` hoặc lượt chạy không đủ điều kiện: trả `400` hoặc `409`.
  - Tệp đầu vào hoặc đầu ra của bước tái sử dụng không còn tồn tại trong kho lưu trữ: trả `409`.
  - Không đủ tín dụng khi làm lại: trả `402` yêu cầu xác nhận chi phí. Khu vực bị chặn trả `403`, vượt hạn mức ngày trả `429`.
- **Kết quả** — Thành viên xem, tải, đánh giá video thành phẩm và có thể khởi tạo lượt chạy làm lại phân đoạn phù hợp.
- **Kiểm thử** — [AV-CT-08](testing.md#av-ct-08).

## UC-AV-07 — Cấu hình kiểm tra ảnh AI

- **Tác nhân** — Quản trị viên.
- **Điều kiện trước** — Quản trị viên đã đăng nhập với quyền quản trị AI Catalog và năng lực `image.inspect` đã có trong `capability_catalog`.
- **Luồng chính** —
  1. Quản trị viên mở AI Catalog và bật hoặc tắt năng lực `image.inspect`.
  2. Hệ thống lưu trạng thái mới cho `image.inspect`.
  3. Khi tắt, bước kiểm tra ảnh đầu vào ([UC-AV-02](#uc-av-02--kiểm-tra-ảnh-đầu-vào)) không gọi mô hình AI (trả `skipped`) nhưng vẫn giữ nguyên toàn bộ kiểm tra tệp. Khi bật, backend gọi LLM slot `image-inspection` để kiểm tra ảnh theo vai trò.
- **Luồng thay thế** —
  - Migration `V2026.12.21.201` mặc định bật `image.inspect` trên cả cơ sở dữ liệu mới và cơ sở dữ liệu đã áp dụng `V2026.12.21.200`; quản trị viên có thể tắt sau đó.
  - Mô hình dùng cho slot `image-inspection` mặc định là Ollama cục bộ (không cần khóa) và có thể thay đổi qua biến môi trường `FLOWCORTEX_IMAGE_INSPECTION_MODELS`.
- **Ngoại lệ** —
  - Không có mô hình khả dụng cho slot `image-inspection` hoặc quá giới hạn 16 giây cho mỗi yêu cầu (ví dụ máy chỉ chạy model bằng CPU): API kiểm tra ảnh trả `unavailable` và không chặn thành viên tiếp tục nếu ảnh đã qua kiểm tra tệp.
- **Kết quả** — Trạng thái bật/tắt `image.inspect` có hiệu lực ngay cho các lượt kiểm tra ảnh kế tiếp.
- **Kiểm thử** — [AV-INPUT-01](testing.md#av-input-01).

## Quy tắc nghiệp vụ

### Thời lượng, mẫu video và MC có sẵn

- Video kết xuất có tỉ lệ `9:16` và thời lượng cố định 10 giây theo [định nghĩa thời lượng](../../../backend/modules/workflow/src/main/java/com/flowcortex/workflow/api/AdVideoWorkflow.java). Biểu mẫu nhận 1–3 ảnh sản phẩm không trùng nhau.
- **MC có sẵn** — Mặc định MC chỉ lấy từ ba MC có sẵn (`mc-nu-tre`, `mc-nu-thanh-lich`, `mc-nam-nang-dong`). Đặt `FLOWCORTEX_AD_VIDEO_MC_UPLOAD_ENABLED=true` để mở tải ảnh MC lên. Khi tắt, khởi chạy và kiểm tra ảnh có `mcUploadId` bị từ chối `400`, không tạo lượt chạy, không trừ tín dụng, và biểu mẫu không có chỗ tải ảnh MC (ảnh bối cảnh vẫn tải được). `GET /api/v1/ad-videos/templates` trả `mcUploadEnabled`. ([AV-UT-13](testing.md#av-ut-13) · [AV-CT-10](testing.md#av-ct-10))
- **Nhà cung cấp cho mẫu MC** — Ảnh mở đầu và khớp miệng chạy trên Replicate, nên cả `provider-worker` và `provider-video-worker` nhận `REPLICATE_API_TOKEN` (trả phí theo lượt, được dùng cả khi nhà cung cấp clip là `fixture`).

### Bối cảnh và góc quay của mẫu Showroom

Khi thành viên không chọn bối cảnh, không ghi chú và không gửi ảnh bối cảnh, storyboard Showroom lấy bối cảnh, màu sắc và ánh sáng từ ảnh sản phẩm đầu tiên. Video chỉ quay các mặt sản phẩm có trong ảnh: nếu không ảnh nào chụp mặt sau thì máy quay và sản phẩm không xoay tới mặt sau. Đây là chỉ dẫn gửi cho mô hình, không phải bảo đảm về video tạo ra. ([AV-UT-15](testing.md#av-ut-15))

### Ảnh gửi tới dịch vụ H3

Khi `VIDEO_PROVIDER=h3`, worker gửi mọi ảnh của bước tạo clip dưới dạng liên kết ký sẵn, hết hạn sau đúng thời gian chạy tối đa của tác vụ clip và không quá một giờ ([AV-UT-14](testing.md#av-ut-14)). Ảnh được chỉ định bằng `firstFrameKey` (keyframe của mẫu MC) là khung hình đầu, các ảnh còn lại là ảnh tham chiếu. Khi không có `firstFrameKey`, ảnh sản phẩm đầu tiên là khung hình đầu. Dịch vụ nhận tối đa 9 ảnh tham chiếu và không có độ phân giải `768p`; yêu cầu vượt các giới hạn này bị từ chối với `contract_violation` trước khi gọi dịch vụ. Clip H3 cũ tạo từ nhiều ảnh nhưng chỉ dùng ảnh đầu tiên không được dùng lại. ([AV-UT-12](testing.md#av-ut-12))

### Chặn khu vực và giới hạn lượt chạy clip

Hai quy tắc dưới đây chỉ áp dụng khi `VIDEO_PROVIDER=h3`; với nhà cung cấp khác hệ thống không chặn và không đếm gì.

- **Chặn khu vực** — Giấy phép của dịch vụ H3 không cho phục vụ người dùng ở Hoa Kỳ, Liên minh châu Âu, Vương quốc Anh và Hàn Quốc. Mọi lần bắt đầu có chạy bước `generate_video` (tạo video, làm lại, thử lại bước, tạo lại keyframe, lượt chạy theo lịch, chạy hàng loạt, bước gọi quy trình con) bị từ chối `403` với `code` là `CLIP_REGION_BLOCKED` khi quốc gia của IP máy khách nằm trong danh sách chặn (`FLOWCORTEX_CLIP_GUARD_BLOCKED_COUNTRIES`, mặc định US, GB, KR và 27 nước EU). Bật lịch có bước clip từ khu vực bị chặn cũng bị từ chối; tắt lịch thì không. Không có tệp quốc gia, IP nội bộ hoặc IP không tra được thì cho qua.
- **Giới hạn mỗi ngày** — Mỗi thành viên có tối đa `FLOWCORTEX_CLIP_GUARD_DAILY_RUNS` lượt chạy clip mỗi ngày (mặc định 5, `0` tắt giới hạn). Ngày tính theo giờ `Asia/Ho_Chi_Minh`, đặt lại lúc 00:00. Lượt thứ sáu bị từ chối `429` với `code` là `CLIP_DAILY_LIMIT`, kèm `limit` và `reopensAt`. Lượt chạy lỗi do phía dịch vụ (lỗi nhà cung cấp, quá thời gian, hàng đợi, mất lease) không bị tính; lượt bị hủy vẫn tính. Thử lại bước và tạo lại keyframe chỉ kiểm tra, không chiếm thêm lượt; làm lại và thử lại cả lượt là lượt mới và chiếm một lượt.
- **Trước khi bắt đầu** — `GET /api/v1/ad-videos/templates` trả `clipAvailability` (`available`, `reason` là `REGION` hoặc `DAILY_LIMIT`, `limit`, `reopensAt`, `coldStartNotice`). Biểu mẫu tắt nút tạo video và hiện lý do; khu vực được ưu tiên hơn giới hạn ngày. Thông báo không nêu tên nhà cung cấp, giấy phép hay địa chỉ IP. ([AV-UT-16](testing.md#av-ut-16) · [AV-CT-11](testing.md#av-ct-11))
- **Vận hành và ghi nguồn** — Quốc gia được tra từ tệp MaxMind-format cục bộ `country.mmdb` (`FLOWCORTEX_GEOIP_DB_PATH`, trong Docker là `/geoip/country.mmdb` gắn từ `FLOWCORTEX_GEOIP_DIR`). Tệp không nằm trong repository; lệnh tải hằng tháng nằm trong `.env.example`. Thiếu tệp thì mọi người được phép và backend ghi một cảnh báo. Máy chủ chỉ tin `X-Forwarded-For` từ proxy tin cậy. Dữ liệu IP-sang-quốc-gia dùng DB-IP Lite theo CC BY 4.0: IP Geolocation by DB-IP, https://db-ip.com. Bảng `clip_run_claim` ghi các lượt đã chiếm ([ERD](../../ERD.md)).

### Thứ tự triển khai

Triển khai worker trước backend. Worker cũ không phân tích được quyết định `cancel_run` và sẽ lỗi khi backend dừng một lượt chạy. Kiểm thử liên quan: [AV-UT-07](testing.md#av-ut-07) đến [AV-UT-10](testing.md#av-ut-10), [AV-IT-06](testing.md#av-it-06).

## Cấu hình

| Khóa cấu hình / Biến môi trường | Mặc định | Tác dụng |
|---|---|---|
| `flowcortex.ad-video.enabled` | `false` | Bật hoặc tắt tính năng Tạo video quảng cáo. |
| `flowcortex.ad-video.mc-enabled` | `false` | Bật hoặc tắt mẫu MC (`mc-v1`). |
| `FLOWCORTEX_AD_VIDEO_MC_UPLOAD_ENABLED` (`flowcortex.ad-video.mc-upload-enabled`) | `false` | Mở tải ảnh MC tùy chỉnh thay vì chỉ dùng ba MC có sẵn. |
| `VITE_AD_VIDEO_SCENE_REDO_ENABLED` | Ẩn (build frontend) | Hiển thị lại tùy chọn **Làm lại cảnh** trên màn hình kết quả. |
| `REPLICATE_API_TOKEN` | Không đặt | Khóa Replicate cho `provider-worker` và `provider-video-worker` (ảnh mở đầu và khớp khẩu hình mẫu MC). |
| `CONTROL_INITIAL_CHECK_TIMEOUT_SECONDS` | `180` | Giới hạn thời gian (giây) worker chờ quyết định điều khiển ban đầu từ backend trước khi trả tác vụ về hàng đợi. |
| `FLOWCORTEX_IMAGE_INSPECTION_MODELS` | Ollama cục bộ | Chọn mô hình cho LLM slot `image-inspection` (mỗi yêu cầu có tối đa 16 giây cho AI). |
| `VIDEO_PROVIDER` | Theo môi trường | Chọn nhà cung cấp tạo clip; giá trị `h3` kích hoạt quy tắc gửi ảnh H3, chặn khu vực và giới hạn lượt ngày. |
| `FLOWCORTEX_CLIP_GUARD_BLOCKED_COUNTRIES` | US, GB, KR và 27 nước EU | Danh sách mã quốc gia bị chặn `CLIP_REGION_BLOCKED` khi `VIDEO_PROVIDER=h3`. |
| `FLOWCORTEX_CLIP_GUARD_DAILY_RUNS` | `5` (`0` = tắt) | Số lượt chạy clip tối đa mỗi thành viên trong một ngày (`Asia/Ho_Chi_Minh`) khi `VIDEO_PROVIDER=h3`. |
| `FLOWCORTEX_GEOIP_DB_PATH` / `FLOWCORTEX_GEOIP_DIR` | `/geoip/country.mmdb` (Docker) | Đường dẫn tệp MaxMind-format `country.mmdb` dùng để tra quốc gia theo IP máy khách. |

## Sơ đồ use case

![Use case tạo video quảng cáo](diagrams/images/use-case.svg)

Các thao tác của thành viên và quản trị viên trong ranh giới tính năng, kèm quan hệ `<<include>>` bắt buộc và `<<extend>>` có điều kiện. [Nguồn PlantUML](diagrams/source/use-case.puml)

## Sơ đồ hoạt động

![Activity tạo video quảng cáo](diagrams/images/activity.svg)

Luồng từ kiểm tra ảnh đầu vào, duyệt kịch bản (hoặc tự duyệt), duyệt ảnh mở đầu mẫu MC đến hai nhánh tạo clip song song hội tụ trước khi khớp khẩu hình và kết xuất. [Nguồn PlantUML](diagrams/source/activity.puml) · [Migration storyboard](../../../backend/boot/app/src/main/resources/db/migration/V2026.10.17.002__product_video_visual_storyboard.sql) · [AV-IT-03](testing.md#av-it-03)

## Sơ đồ tuần tự

![Sequence tạo video quảng cáo](diagrams/images/sequence.svg)

Tương tác giữa giao diện, backend, RabbitMQ và worker: kiểm tra đầu vào, duyệt kịch bản, duyệt ảnh mở đầu mẫu MC, điều phối song song hai clip (ví dụ clip 2 trả trước nhưng backend vẫn gửi clip 1 trước clip 2 khi kết xuất), nhánh một clip thất bại và nhánh thành viên dừng lượt chạy. [Nguồn PlantUML](diagrams/source/sequence.puml) · [AV-IT-01](testing.md#av-it-01) · [AV-IT-02](testing.md#av-it-02) · [AV-IT-06](testing.md#av-it-06)

## Sơ đồ lớp miền

![Các lớp miền của tính năng tạo video quảng cáo](diagrams/images/domain-class.svg)

Áp dụng sơ đồ lớp vì tính năng sở hữu thực thể chụp đầu vào `AdVideoInput` gắn vòng đời 1:0..1 với `WorkflowRun` và phối hợp chuỗi quan hệ `WorkflowRun` → `RunStep` → `ReviewTask` → `ScriptRevision` có khóa lạc quan (`version`), trạng thái vòng đời (`RunStatus`, `RunStepStatus`, `ReviewTaskStatus`) và cơ chế tái sử dụng bước (`reusedFromStepId`). [Nguồn PlantUML](diagrams/source/domain-class.puml) · [ERD](../../ERD.md) · [Kiến trúc dùng chung](../../ARCHITECTURE.md)

## Kiểm thử

Danh mục ca kiểm thử tiêu biểu (Unit, Component, Integration, kiểm thử giao diện và nghiệm thu thủ công) cùng liên kết assertion nằm trong [testing.md](testing.md), tuân theo [hướng dẫn kiểm thử](../../TESTING.md).
