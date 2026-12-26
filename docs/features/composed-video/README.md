# Video theo kịch bản cảnh (composed video)

Từ một kịch bản cảnh mà thành viên đã duyệt, backend báo giá từng bước rồi chạy đúng một lượt trên engine workflow để ra một video dọc (9:16, 720 × 1280). Đây là cổng nội bộ `ComposedVideos` (`quote`, `start`) cho các module backend; bên gọi duy nhất là thẻ kịch bản của trò chuyện khi công tắc bật ([UC-CHAT-08](../member-chat/README.md#uc-chat-08--soạn-kịch-bản-video)), với request key `chat-card:<id tin của thẻ>`.

## UC-COMP-01 — Báo giá kịch bản cảnh

- **Tác nhân** — Thành viên đã đăng nhập (thông qua thẻ kịch bản trong trò chuyện).
- **Điều kiện trước** — Ba công tắc `FLOWCORTEX_COMPOSED_VIDEO_ENABLED`, chạy workflow và bộ xử lý media đều đang bật; model ảnh cấu hình hỗ trợ tỉ lệ 9:16.
- **Luồng chính** — Thẻ trò chuyện gửi kịch bản đã duyệt vào `ComposedVideos.quote(ownerId, plan)`. `ComposedVideoPlan.of` kiểm tra giới hạn tiêu đề, giọng đọc và 1–6 cảnh. Bộ biên dịch (`ComposedVideoCompiler`) dịch kịch bản thành danh sách bước (`generate_speech` nếu có giọng, `image.gen` cho cảnh mô tả bằng prompt, `still` cho từng cảnh và `concat_video` ở cuối) rồi định giá từng bước cùng tổng credit trả về `WorkflowEstimateView`.
- **Luồng thay thế** — Nếu có bước chưa định được giá, `quote` trả về kết quả đánh dấu chưa đầy đủ (`complete = false`) để ngăn bắt đầu ở bước sau. Báo giá không lưu bản ghi, không trừ tín dụng và không đọc ảnh tải lên.
- **Ngoại lệ** — Kịch bản ngoài giới hạn (0 hoặc > 6 cảnh, lời đọc > 300 ký tự, thiếu lời khi có giọng, cảnh có cả ảnh và prompt hoặc thiếu cả hai, ký tự điều khiển/NUL) bị từ chối `400` nêu rõ tên trường sai trước khi định giá. Một trong ba công tắc tắt trả `503`.
- **Kết quả** — Thành viên biết trước tổng credit và chi phí từng bước khớp chính xác với lúc chạy.
- **Kiểm thử liên quan** — [COMP-UT-01](testing.md#comp-ut-01), [COMP-UT-02](testing.md#comp-ut-02), [COMP-UT-03](testing.md#comp-ut-03), [COMP-IT-01](testing.md#comp-it-01).

## UC-COMP-02 — Khởi chạy và ghép video dọc từ kịch bản đã duyệt

- **Tác nhân** — Thành viên đã đăng nhập (thông qua thẻ kịch bản trong trò chuyện).
- **Điều kiện trước** — Thành viên đã xem báo giá, đồng ý tổng `agreedCredits` và các công tắc liên quan đang bật.
- **Luồng chính** — Thẻ trò chuyện gọi `ComposedVideos.start(ownerId, plan, agreedCredits, acknowledgeCost, requestKey)`. Backend kiểm tra tính hợp lệ kịch bản, kiểm tra request key chống lặp, đối chiếu lại tổng giá hiện tại với `agreedCredits`, áp dụng kiểm tra sẵn sàng/tín dụng, sao chép ảnh upload của thành viên vào lượt chạy và khởi tạo `WorkflowRun` dưới workflow hệ thống riêng tư `Video theo kịch bản`. Engine điều phối tuần tự/song song các bước `generate_speech` (`provider.jobs`), `image.gen` (`ImageGeneration`), `still` (`media.render.jobs`, phóng to cảnh lẻ / thu nhỏ cảnh chẵn) và `concat_video` (`media.render.jobs`, 9:16, `match_audio`) để xuất `video.mp4`.
- **Luồng thay thế** — Gửi lại hoặc gửi đồng thời cùng chủ và cùng `requestKey` trả lại đúng lượt chạy đầu tiên mà không tạo trùng hay trừ phí thêm. Khi `audio = NONE`, lượt chạy bỏ qua bước `generate_speech` và cảnh không lời mặc định dài 5 giây.
- **Ngoại lệ** — Tổng giá thay đổi so với `agreedCredits` hoặc bước thiếu giá bị từ chối với xung đột `COMPOSED_VIDEO_PRICE_CHANGED`; ảnh thuộc người khác hoặc đã hết hạn trả `UploadRejectedException`; thiếu credit trả `InsufficientCreditsException`; công tắc tắt trả `503`. Mọi trường hợp bị từ chối đều không tạo lượt chạy và không trừ credit. Khi bước vẽ ảnh hoặc render lỗi do hệ thống, bước đó được hoàn phí và các bước sau không bị trừ.
- **Kết quả** — Một tệp `video.mp4` 720 × 1280 được xuất ra, ghi vào lịch sử chạy của chủ với tiêu đề kịch bản và trừ đúng tổng credit đã báo giá.
- **Kiểm thử liên quan** — [COMP-UT-03](testing.md#comp-ut-03), [COMP-UT-04](testing.md#comp-ut-04), [COMP-UT-05](testing.md#comp-ut-05), [COMP-IT-01](testing.md#comp-it-01), [COMP-IT-02](testing.md#comp-it-02), [COMP-IT-04](testing.md#comp-it-04), [COMP-IT-05](testing.md#comp-it-05), [COMP-WK-01](testing.md#comp-wk-01), [COMP-WK-02](testing.md#comp-wk-02).

## UC-COMP-03 — Thử lại bước hoặc chạy lại lượt composed video

- **Tác nhân** — Thành viên là chủ lượt chạy.
- **Điều kiện trước** — Lượt chạy composed video đã có bước lỗi hoặc đã kết thúc và thành viên muốn thử lại bước hoặc chạy lại từ một bước.
- **Luồng chính** — Thành viên gọi thử lại bước (`POST /api/v1/runs/{runId}/steps/{stepId}/retry`) hoặc thử lại cả lượt từ một bước (`POST /api/v1/runs/{runId}/retry` với `fromStepOrder`). Với bước chuyển động (`still`) của cảnh dùng ảnh tải lên, backend luôn nạp lại đúng tệp ảnh của cảnh đó (`runs/{runId}/inputs/image_k`). Khi thử lại cả lượt từ bước ghép, các đầu ra trước đó được sao chép/tái sử dụng sang lượt mới.
- **Luồng thay thế** — Nếu quản trị viên tắt `FLOWCORTEX_COMPOSED_VIDEO_ENABLED` sau khi lượt đã bắt đầu, lượt đang chạy và thao tác thử lại của lượt đó vẫn tiếp tục hoàn tất bình thường.
- **Ngoại lệ** — Thành viên không phải chủ lượt chạy nhận `404`. Workflow hệ thống `Video theo kịch bản` luôn trả `404` khi truy cập/chạy/sao chép/đặt lịch trực tiếp và `409` khi quản trị viên cố sửa/xóa.
- **Kết quả** — Bước lỗi hoặc lượt chạy được phục hồi chính xác mà không làm lệch ảnh giữa các cảnh.
- **Kiểm thử liên quan** — [COMP-UT-06](testing.md#comp-ut-06), [COMP-IT-03](testing.md#comp-it-03).

## Công tắc và cấu hình

| Thuộc tính | Biến môi trường | Mặc định | Ý nghĩa |
|---|---|---|---|
| `flowcortex.composed-video.enabled` | `FLOWCORTEX_COMPOSED_VIDEO_ENABLED` | `false` | Bật báo giá và bắt đầu lượt chạy, và cho trợ lý trò chuyện soạn kịch bản video. |
| `flowcortex.composed-video.image-model` | `FLOWCORTEX_COMPOSED_VIDEO_IMAGE_MODEL` | `nano-banana-2-lite` | Model vẽ ảnh cho cảnh không có ảnh tải lên; phải vẽ được 9:16. |

`quote` và `start` trả 503 khi công tắc này, công tắc chạy workflow hoặc bộ xử lý media đang tắt. Khi công tắc này bật mà model không tồn tại hoặc không vẽ được 9:16, ứng dụng không khởi động. Tắt công tắc không dừng các lượt đã bắt đầu, kể cả khi thử lại chúng.

## Giới hạn của kịch bản

- `title`: 1 đến 120 ký tự, không có ký tự điều khiển.
- `audio`: `VOICE_FEMALE`, `VOICE_MALE` hoặc `NONE`.
- `scenes`: 1 đến 6 cảnh, theo thứ tự phát. Mỗi cảnh có `narration` tối đa 300 ký tự (bắt buộc khi có giọng đọc) và đúng một nguồn ảnh: id một ảnh thành viên đã tải lên, hoặc mô tả ảnh tiếng Anh tối đa 2.000 ký tự. Hai cảnh được dùng chung một ảnh.
- Video luôn là 9:16, 720 × 1280.

Kịch bản ngoài giới hạn bị từ chối (400, nêu tên trường sai) trước khi có gì được tính giá, lưu, chép hay trừ tín dụng.

## Các bước của một lượt chạy

Code, không phải model, dịch kịch bản thành các bước: một bước giọng đọc (trừ khi `NONE`); với mỗi cảnh, một bước vẽ ảnh nếu cảnh không có ảnh tải lên, rồi một bước chuyển động (phóng to ở cảnh lẻ, thu nhỏ ở cảnh chẵn); cuối cùng một bước ghép.

Mỗi cảnh dài `số từ / 3,5 + 0,5` giây, làm tròn 0,1, trong khoảng 3 đến 20 giây; cảnh không lời dài 5 giây. Lời của mọi cảnh được nối thành một bản đọc cho cả phim; khi bản đọc dài hơn hình, khung hình cuối được giữ đến hết. Riêng lượt composed video được nhận bản đọc dài hơn 10 giây; mọi workflow khác vẫn báo `speech_too_long`.

## Giá và tính phí

- `quote` trả tổng và giá từng bước, định giá từ đúng các bước và cùng cách tính mà `start` dùng. Báo giá không lưu, không trừ tín dụng và không đọc ảnh tải lên.
- `start` nhận tổng thành viên đã đồng ý, cờ chấp nhận vượt số dư và một request key. Tổng hiện tại khác tổng đã đồng ý, hoặc có bước chưa định được giá, thì bị từ chối bằng xung đột `COMPOSED_VIDEO_PRICE_CHANGED`. Sau đó các kiểm tra bắt đầu lượt chạy như mọi workflow được áp dụng (năng lực bị tắt, sẵn sàng, tín dụng), rồi mới chép ảnh và tạo lượt chạy. Bị từ chối thì không có lượt chạy và không trừ gì.
- Cùng chủ và cùng request key trả lại lượt chạy đầu tiên, kể cả khi hai yêu cầu đến cùng lúc.
- Trong lượt chạy, tính phí và hoàn phí theo quy tắc của engine: trừ khi bước bắt đầu, hoàn khi bước lỗi do hệ thống.

## Lượt chạy và quyền xem

Mọi lượt composed video thuộc một workflow hệ thống riêng tư (`Video theo kịch bản`), do migration tạo, không có bước lưu sẵn. Thành viên không thấy nó trong danh sách, marketplace hay số đếm; đọc, chạy, sao chép hoặc đặt lịch theo id của nó trả 404. Quản trị viên cũng không sửa, công khai hay xóa được workflow này (`409`). Lượt chạy hiện trong lịch sử của chủ với tiêu đề của kịch bản, giữ kịch bản đã duyệt làm đầu vào, và chỉ chủ đọc được.

Thử lại một bước hoặc thử lại cả lượt chạy (chủ lượt chạy) luôn đưa cho bước chuyển động đúng ảnh của cảnh đó.

## Chưa có

Màn hình riêng ngoài thẻ trò chuyện, clip video AI, phụ đề, nhạc nền, làm lại riêng một cảnh, lưu video thành workflow. Ảnh chuyển theo thời lượng ước lượng, không khớp từng lời đọc. Ảnh tải lên không đúng 9:16 có viền đen.

## Sơ đồ use case

![Use case video theo kịch bản cảnh](diagrams/images/use-case.svg)

[Nguồn PlantUML](diagrams/source/use-case.puml)

## Sơ đồ hoạt động

![Hoạt động báo giá và chạy video theo kịch bản cảnh](diagrams/images/activity.svg)

[Nguồn PlantUML](diagrams/source/activity.puml)

## Sơ đồ tuần tự

![Tuần tự báo giá, điều phối và ghép video theo cảnh](diagrams/images/sequence.svg)

[Nguồn PlantUML](diagrams/source/sequence.puml)

## Sơ đồ lớp miền

![Các lớp miền của video theo kịch bản cảnh](diagrams/images/domain-class.svg)

Sơ đồ mô tả hợp đồng cổng `ComposedVideos`, kịch bản đã kiểm tra hợp lệ `ComposedVideoPlan` (`Audio`, `Scene`), báo giá từng bước `WorkflowEstimateView` và lượt chạy sinh ra `RunView`. [Nguồn PlantUML](diagrams/source/domain-class.puml)

## Kiểm thử

Danh mục chi tiết từng ca kiểm thử Unit, Integration, Worker và Thủ công nằm tại [testing.md](testing.md):

- **Unit test (backend):** [COMP-UT-01](testing.md#comp-ut-01) đến [COMP-UT-06](testing.md#comp-ut-06) (tiêu biểu: [Từ chối kịch bản không có cảnh hoặc có bảy cảnh](../../../backend/modules/workflow/src/test/java/com/flowcortex/workflow/api/ComposedVideoPlanTest.java#L31)).
- **Integration test (backend):** [COMP-IT-01](testing.md#comp-it-01) đến [COMP-IT-05](testing.md#comp-it-05).
- **Worker test (ffmpeg thật):** [COMP-WK-01](testing.md#comp-wk-01), [COMP-WK-02](testing.md#comp-wk-02).
- **Nghiệm thu thủ công:** [COMP-AC-01](testing.md#comp-ac-01).
