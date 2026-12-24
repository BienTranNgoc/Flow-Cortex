# Tạo video quảng cáo

## UC-PV-01 — Tạo video từ thông tin sản phẩm

- **Tác nhân** — Thành viên khởi chạy và duyệt kịch bản của lượt chạy.
- **Điều kiện trước** — Thành viên đã đăng nhập, tính năng khả dụng và ảnh tham chiếu đã được tải lên theo yêu cầu của biểu mẫu.
- **Luồng chính** — Thành viên gửi thông tin sản phẩm và theo dõi lượt chạy. Hệ thống sinh kịch bản và chờ duyệt. Sau khi thành viên duyệt, hệ thống sinh storyboard và lời đọc, điều phối hai tác vụ tạo clip rồi kết xuất.
- **Luồng thay thế** — Thành viên có thể sửa kịch bản trước khi duyệt. Hệ thống lưu bản sửa mới và yêu cầu duyệt đúng bản hiện tại. Nếu thao tác duyệt dùng phiên bản đã cũ, API trả `409`. Nếu một clip lỗi, backend ghi lỗi gốc, yêu cầu hủy nhánh còn lại và bỏ qua kết quả đến muộn.
- **Duyệt ảnh mở đầu (mẫu MC)** — Mỗi lượt chạy MC mới dừng ở `waiting_approval` sau khi ghép xong ảnh mở đầu (`approve_mc_keyframe`) và không tạo clip nào trước khi thành viên duyệt, kể cả khi bật duyệt tự động. Migration `V2026.12.23.971` bỏ cấu hình tự duyệt mà `V2026.12.23.955` đã đặt; lượt chạy đã khởi chạy trước đó giữ nguyên hành vi cũ. [PV-UT-09](testing.md#pv-ut-09) · [PV-CT-09](testing.md#pv-ct-09)
- **MC có sẵn** — Mặc định MC chỉ lấy từ ba MC có sẵn. `FLOWCORTEX_AD_VIDEO_MC_UPLOAD_ENABLED=true` mở tải ảnh MC lên. Khi tắt, khởi chạy và kiểm tra ảnh có `mcUploadId` bị từ chối `400`, không tạo lượt chạy, không trừ tín dụng, và biểu mẫu không có chỗ tải ảnh MC (ảnh bối cảnh vẫn tải được). `GET /api/v1/ad-videos/templates` trả `mcUploadEnabled`. [PV-UT-13](testing.md#pv-ut-13) · [PV-CT-10](testing.md#pv-ct-10)
- **Mẫu Phim sản phẩm** — Mẫu thứ ba, mặc định tắt. Quy tắc riêng nằm ở mục [Phim sản phẩm](#phim-sản-phẩm).
- **Nhà cung cấp cho mẫu MC** — Ảnh mở đầu và khớp miệng chạy trên Replicate, nên cả `provider-worker` và `provider-video-worker` nhận `REPLICATE_API_TOKEN` (trả phí theo lượt, được dùng cả khi nhà cung cấp clip là `fixture`).
- **Duyệt tự động (tùy chọn)** — Thành viên có thể bật `autoApprove` khi khởi chạy để tự động duyệt bước duyệt kịch bản: lượt chạy không chuyển sang `waiting_approval` ở bước này, bản kịch bản vẫn được lưu thành bản sửa số 1 để các bước sau dùng đúng bản đã duyệt. Với mẫu Showroom lượt chạy đi đến hết không dừng. Khi `autoApprove` vắng mặt hoặc là `false`, hành vi duyệt kịch bản thủ công giữ nguyên; bước `qa.review` không bao giờ tự duyệt. Nếu lượt chạy đã bị dừng hoặc bước đã được xử lý bởi luồng khác, hệ thống không tạo tác vụ duyệt.
- **Dừng lượt chạy** — Khi thành viên dừng lượt chạy, lượt chạy chuyển sang `cancelling`, các bước chưa chạy bị bỏ qua và backend gửi quyết định `cancel_run` cho mọi clip video đang chạy. Worker hủy tác vụ ở nhà cung cấp, kể cả khi chưa xác nhận được việc hủy, và trả lỗi `run_cancelled`; lượt chạy chuyển sang `cancelled` khi các clip kết thúc. Clip đã hoàn tất trước khi lệnh hủy có hiệu lực vẫn được giữ. Hành vi cũ "để cả hai clip chạy tiếp tới khi xong" không còn áp dụng.
- **Kiểm tra điều khiển có giới hạn** — Mọi tác vụ video đều hỏi backend một quyết định điều khiển ban đầu trước khi gửi tác vụ. Nếu bộ lắng nghe điều khiển của backend không phản hồi, worker thử lại tối đa `CONTROL_INITIAL_CHECK_TIMEOUT_SECONDS` (mặc định 180 giây) rồi trả tác vụ về hàng đợi như lỗi tạm thời; hết ngân sách thử lại, tác vụ kết thúc với `provider_request_failed` thay vì treo vô hạn.
- **Khóa lặp lại** — `POST /api/v1/ad-videos/runs` nhận header `Idempotency-Key` tùy chọn (1–80 ký tự sau khi cắt khoảng trắng). Gửi lại cùng khóa trả về cùng lượt chạy mà không tạo lượt chạy mới; khóa rỗng hoặc dài hơn 80 ký tự bị từ chối `400` với lỗi theo trường `Idempotency-Key`.
- **Kết quả** — Khi có tệp kết xuất, trang **Lượt chạy đã hoàn tất** hiển thị trạng thái, thời gian chạy nếu có, trình phát, thông số, nút tải và nút tạo video khác. Thành viên có thể đánh giá ngay trong khối video và đồng bộ lại khẩu hình nếu lượt chạy có bước phù hợp. Tùy chọn **Làm lại cảnh** mặc định ẩn. Đặt `VITE_AD_VIDEO_SCENE_REDO_ENABLED=true` khi build frontend để hiển thị lại. Mở **Chi tiết lượt chạy** để xem sơ đồ và đầu vào, rồi chọn bước để đọc kịch bản, xem phân cảnh, nghe giọng đọc hoặc xem trước hình và clip nếu có. Bấm lại bước đang xem để thu gọn. Các khóa xử lý nội bộ không xuất hiện trong khung kết quả. [Kiểm thử màn hình kết quả](testing.md#pv-ct-04) · [Định nghĩa thời lượng](../../../backend/modules/workflow/src/main/java/com/flowcortex/workflow/api/ProductVideoWorkflow.java)

Thành viên có thể chọn phiên bản trong lịch sử. Khi có chỉnh sửa chưa lưu, nút **Khôi phục bản đã lưu** hiện cạnh **Lưu bản sửa**, kể cả khi lịch sử chỉ có một phiên bản. Hộp thoại xác nhận cho phép giữ bản nháp. Khi có bản mới từ tab khác, trình sửa đang sạch sẽ hiển thị bản mới. Nếu đang chỉnh bản hiện tại cũ, trình sửa giữ nội dung đã nhập và hiện **Nạp bản mới nhất** trước khi cho phép lưu hoặc duyệt. [Ca kiểm thử](testing.md#pv-ui-01)

**Lưu & Duyệt** lưu nội dung đã gửi rồi duyệt đúng phiên bản vừa tạo. Nếu đã lưu thành công nhưng yêu cầu duyệt thất bại, thành viên có thể bấm **Duyệt** để thử lại trên phiên bản vừa lưu. Khi lưu thủ công, phần nhập thêm trong lúc chờ phản hồi vẫn nằm trong bản nháp. [Ca kiểm thử](testing.md#pv-ui-02)

Trước khi nhập thông tin sản phẩm, thành viên có thể xem thử mẫu bằng cách rê chuột qua thẻ hoặc dùng nút **Xem thử mẫu** trên màn hình cảm ứng. Chạm lại nút để dừng. Chọn thẻ để tiếp tục. [Kiểm tra thao tác xem thử](testing.md#pv-ct-04)

Mỗi ảnh đã chọn hiển thị một dòng tên tệp bên dưới ảnh xem trước. Tên vượt quá chiều rộng ô được rút gọn bằng dấu chấm lửng. Rê chuột lên tên để xem tên đầy đủ. [Kiểm tra chú thích ảnh](testing.md#pv-ct-06)

Khung xem trước 9:16 (16:9 với mẫu Phim sản phẩm) hiển thị toàn bộ ảnh sản phẩm đầu tiên. Bảng tóm tắt hiển thị tên MC và bối cảnh đã chọn. [Kiểm tra khung xem trước](testing.md#pv-ct-07)

## Phim sản phẩm

Mẫu `film-v1` tạo một phim ngang 16:9 dài khoảng 30 giây từ ba cảnh do thành viên tự viết. Phim có nhạc nền, không có giọng đọc và không có bước duyệt.

- **Công tắc** — `FLOWCORTEX_AD_VIDEO_FILM_ENABLED` mặc định `false`. Khi tắt, `GET /api/v1/ad-videos/templates` trả `available: false` nên thẻ mẫu ghi «Sắp ra mắt»; khởi chạy và kiểm tra ảnh bị từ chối trước khi đọc ảnh hoặc tạo lượt chạy. [PV-UT-16](testing.md#pv-ut-16)
- **Đầu vào** — Tên, mô tả, 1 đến 3 ảnh sản phẩm và đúng ba cảnh, mỗi cảnh 10 đến 500 ký tự sau khi cắt khoảng trắng. API trả `400` khi thiếu cảnh, khi tỉ lệ khác 16:9 hoặc khi yêu cầu có giọng đọc, MC, bối cảnh, `sceneNote` hay `audioMode`. Hai mẫu còn lại vẫn chỉ nhận 9:16 và không nhận `sceneTexts`. [PV-UT-16](testing.md#pv-ut-16) · [PV-CT-11](testing.md#pv-ct-11)
- **Các bước** — Ba bước `generate_video`, mỗi bước 10 giây, chạy lần lượt theo thứ tự cảnh; sau đó `concat_video` ghép ba clip, thay âm thanh bằng nhạc nền và vẽ dòng ghi chú video do AI tạo. Prompt của mỗi clip giữ nguyên văn cảnh, không chứa giá hoặc khuyến mãi; mô tả dài bị rút gọn. Mọi ảnh sản phẩm là ảnh tham chiếu, không ảnh nào là khung hình đầu. [PV-UT-17](testing.md#pv-ut-17) · [PV-IT-07](testing.md#pv-it-07)
- **Nhà cung cấp** — Chỉ `h3` và `fixture` nhận tỉ lệ 16:9 và ảnh tham chiếu theo kiểu này. Với nhà cung cấp khác, worker từ chối trước khi gọi dịch vụ. Clip của `fixture` là clip mẫu dọc 5 giây nên phim thử ngắn hơn và có viền hai bên.
- **Chi phí** — Giá ước tính tính từ danh sách bước (650 tín dụng với bảng giá mặc định). Một phim chiếm một lượt trong giới hạn lượt chạy clip mỗi ngày.
- **Trang lượt chạy** — Các bước clip mang số cảnh, trình phát có tỉ lệ 16:9. Khi một clip lỗi, các bước sau không chạy và clip đã xong vẫn xem được. Làm lại một cảnh tạo clip của cảnh đó rồi ghép lại phim; nút làm lại cảnh theo cờ `VITE_AD_VIDEO_SCENE_REDO_ENABLED` như các mẫu khác. [PV-CT-12](testing.md#pv-ct-12)
- **Triển khai** — Triển khai worker trước backend, rồi mới bật công tắc. Worker cũ không hiểu các trường mới của clip và bước ghép.

## Kiểm tra ảnh trước khi tạo video

- Khi bấm **Tạo video**, giao diện gọi `POST /api/v1/ad-videos/input-checks` sau khi tải ảnh lên. Backend xác minh quyền truy cập ảnh và phát hiện các tệp cùng dữ liệu, kể cả khi chúng thuộc hai vai trò khác nhau. API tạo lượt chạy kiểm tra lại dữ liệu dùng cho bản sao của lượt chạy.
- Loại ảnh được xác định theo nội dung tệp, không theo phần mở rộng: tệp `photo.png` chứa dữ liệu WebP được nhận và xử lý như ảnh WebP. Lỗi tệp có ba mã: `invalid_image` khi nội dung không phải JPG, PNG hoặc WebP hợp lệ, `image_too_large` khi ảnh vượt quá 25 megapixel và `expired_image` khi ảnh đã tải lên không còn. Nếu mọi lỗi đều là `expired_image`, giao diện tự tải lại các ảnh đó và kiểm tra thêm một lần cho mỗi lần bấm **Tạo video**; nếu vẫn hết hạn, giao diện báo lỗi và không tạo lượt chạy. [Ca kiểm thử](testing.md#pv-input-02)
- Khi Admin bật `image.inspect`, AI xem ảnh theo vai trò và đối chiếu thông tin sản phẩm hoặc bối cảnh. Cảnh báo mở dialog Nodi, cho phép quay về ảnh hoặc **Vẫn tiếp tục**. Nếu AI chưa kiểm tra được, thành viên có thể **Thử lại**. Lỗi tệp phải được sửa trước khi tạo. Bước kiểm tra không tạo lượt chạy hoặc trừ tín dụng tạo video. [Ca kiểm thử](testing.md#pv-input-01)
- Migration `V2026.12.21.201` bật `image.inspect` trên cả cơ sở dữ liệu mới và cơ sở dữ liệu đã áp dụng `V2026.12.21.200`. Sau đó, quản trị viên có thể tắt trong AI Catalog và kiểm tra tệp vẫn hoạt động. LLM slot `image-inspection` mặc định dùng model Ollama cục bộ, không cần khóa; đổi model bằng `FLOWCORTEX_IMAGE_INSPECTION_MODELS`. Mỗi yêu cầu có 16 giây cho AI, nên máy chạy model chỉ bằng CPU có thể trả "chưa kiểm tra được".

## Bối cảnh và góc quay của mẫu Showroom

Khi thành viên không chọn bối cảnh, không ghi chú và không gửi ảnh bối cảnh, storyboard Showroom lấy bối cảnh, màu sắc và ánh sáng từ ảnh sản phẩm đầu tiên. Video chỉ quay các mặt sản phẩm có trong ảnh: nếu không ảnh nào chụp mặt sau thì máy quay và sản phẩm không xoay tới mặt sau. Đây là chỉ dẫn gửi cho mô hình, không phải bảo đảm về video tạo ra. [Ca kiểm thử](testing.md#pv-ut-15)

## Ảnh gửi tới dịch vụ H3

Khi `VIDEO_PROVIDER=h3`, worker gửi mọi ảnh của bước tạo clip dưới dạng liên kết ký sẵn, hết hạn sau đúng thời gian chạy tối đa của tác vụ clip và không quá một giờ ([PV-UT-14](testing.md#pv-ut-14)). Ảnh được chỉ định bằng `firstFrameKey` (keyframe của mẫu MC) là khung hình đầu, các ảnh còn lại là ảnh tham chiếu. Khi không có `firstFrameKey`, ảnh sản phẩm đầu tiên là khung hình đầu; riêng mẫu Phim sản phẩm gửi mọi ảnh làm ảnh tham chiếu. Dịch vụ nhận tối đa 9 ảnh tham chiếu và không có độ phân giải `768p`; yêu cầu vượt các giới hạn này bị từ chối với `contract_violation` trước khi gọi dịch vụ. Clip H3 cũ tạo từ nhiều ảnh nhưng chỉ dùng ảnh đầu tiên không được dùng lại. [Ca kiểm thử](testing.md#pv-ut-12)

## Chặn khu vực và giới hạn lượt chạy clip

Hai quy tắc dưới đây chỉ áp dụng khi `VIDEO_PROVIDER=h3`; với nhà cung cấp khác hệ thống không chặn và không đếm gì.

- **Chặn khu vực** — Giấy phép của dịch vụ H3 không cho phục vụ người dùng ở Hoa Kỳ, Liên minh châu Âu, Vương quốc Anh và Hàn Quốc. Mọi lần bắt đầu có chạy bước `generate_video` (tạo video, làm lại, thử lại bước, tạo lại keyframe, lượt chạy theo lịch, chạy hàng loạt, bước gọi quy trình con) bị từ chối `403` với `code` là `CLIP_REGION_BLOCKED` khi quốc gia của IP máy khách nằm trong danh sách chặn (`FLOWCORTEX_CLIP_GUARD_BLOCKED_COUNTRIES`, mặc định US, GB, KR và 27 nước EU). Bật lịch có bước clip từ khu vực bị chặn cũng bị từ chối; tắt lịch thì không. Không có tệp quốc gia, IP nội bộ hoặc IP không tra được thì cho qua.
- **Giới hạn mỗi ngày** — Mỗi thành viên có tối đa `FLOWCORTEX_CLIP_GUARD_DAILY_RUNS` lượt chạy clip mỗi ngày (mặc định 5, `0` tắt giới hạn). Ngày tính theo giờ Asia/Ho_Chi_Minh, đặt lại lúc 00:00. Lượt thứ sáu bị từ chối `429` với `code` là `CLIP_DAILY_LIMIT`, kèm `limit` và `reopensAt`. Lượt chạy lỗi do phía dịch vụ (lỗi nhà cung cấp, quá thời gian, hàng đợi, mất lease) không bị tính; lượt bị hủy vẫn tính. Thử lại bước và tạo lại keyframe chỉ kiểm tra, không chiếm thêm lượt; làm lại và thử lại cả lượt là lượt mới và chiếm một lượt.
- **Trước khi bắt đầu** — `GET /api/v1/ad-videos/templates` trả `clipAvailability` (`available`, `reason` là `REGION` hoặc `DAILY_LIMIT`, `limit`, `reopensAt`). Biểu mẫu tắt nút tạo video và hiện lý do; khu vực được ưu tiên hơn giới hạn ngày. Thông báo không nêu tên nhà cung cấp, giấy phép hay địa chỉ IP.
- **Vận hành** — Quốc gia được tra từ tệp MaxMind-format cục bộ `country.mmdb` (`FLOWCORTEX_GEOIP_DB_PATH`, trong Docker là `/geoip/country.mmdb` gắn từ `FLOWCORTEX_GEOIP_DIR`). Tệp không nằm trong repository; lệnh tải hằng tháng nằm trong `.env.example`. Thiếu tệp thì mọi người được phép và backend ghi một cảnh báo. Máy chủ chỉ tin `X-Forwarded-For` từ proxy tin cậy.
- **Ghi nguồn** — Dữ liệu IP-sang-quốc-gia dùng DB-IP Lite theo CC BY 4.0: IP Geolocation by DB-IP, https://db-ip.com. Bảng `clip_run_claim` ghi các lượt đã chiếm ([ERD](../../ERD.md)).

## Thứ tự triển khai

Triển khai worker trước backend. Worker cũ không phân tích được quyết định `cancel_run` và sẽ lỗi khi backend dừng một lượt chạy. Kiểm thử liên quan: [PV-UT-07](testing.md#pv-ut-07) đến [PV-UT-10](testing.md#pv-ut-10), [PV-IT-06](testing.md#pv-it-06).

## Sơ đồ use case

![Use case tạo video quảng cáo](diagrams/images/use-case.svg)

Các thao tác của thành viên nằm trong ranh giới tính năng. [Nguồn PlantUML](diagrams/source/use-case.puml)

## Sơ đồ hoạt động

![Activity tạo video quảng cáo](diagrams/images/activity.svg)

Hai nhánh tạo clip hội tụ trước khi kết xuất. [Nguồn PlantUML](diagrams/source/activity.puml) · [Migration storyboard](../../../backend/boot/app/src/main/resources/db/migration/V2026.10.17.002__product_video_visual_storyboard.sql) · [PV-IT-03](testing.md#pv-it-03)

## Sơ đồ tuần tự

![Sequence tạo video quảng cáo](diagrams/images/sequence.svg)

Ví dụ thành công cho thấy clip 2 trả trước nhưng backend vẫn gửi clip 1 trước clip 2 trong đầu vào kết xuất. Nhánh lỗi cho thấy cách backend xử lý một clip thất bại. [Nguồn PlantUML](diagrams/source/sequence.puml) · [PV-IT-01](testing.md#pv-it-01) · [PV-IT-02](testing.md#pv-it-02)

## Sơ đồ lớp miền

![Các lớp miền của tính năng tạo video quảng cáo](diagrams/images/domain-class.svg)

Sơ đồ mô tả dữ liệu đầu vào, lượt chạy, các bước, tác vụ duyệt và lịch sử bản sửa. [Nguồn PlantUML](diagrams/source/domain-class.puml) · [ERD](../../ERD.md) · [Kiến trúc dùng chung](../../ARCHITECTURE.md)
