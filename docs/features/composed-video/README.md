# Video theo kịch bản cảnh (composed video)

Từ một kịch bản cảnh mà thành viên đã duyệt, backend báo giá từng bước rồi chạy đúng một lượt trên engine workflow để ra một video dọc. Đây là cổng nội bộ `ComposedVideos` (`quote`, `start`) cho các module backend. Bên gọi duy nhất là thẻ kịch bản của trò chuyện, khi công tắc dưới đây bật: thành viên soạn, xem giá và bấm chạy trên thẻ ([UC-CHAT-08](../member-chat/README.md#uc-chat-08--soạn-kịch-bản-video)). Request key của lượt chạy là `chat-card:<id tin của thẻ>`. Sơ đồ Use Case và Activity của phần chạy chưa được vẽ.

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

Code, không phải model, dịch kịch bản thành các bước: một bước giọng đọc (trừ khi `NONE`); với mỗi cảnh, một bước vẽ ảnh nếu cảnh không có ảnh tải lên, rồi một bước chuyển động (phóng to ở cảnh lẻ, thu nhỏ ở cảnh chẵn); cuối cùng một bước ghép. Kịch bản chỉ có một cảnh được chia thành hai nửa chuyển động, vì bước ghép cần ít nhất hai đoạn.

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

[Kiểm thử](testing.md)
