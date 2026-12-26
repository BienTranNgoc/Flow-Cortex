# Cộng đồng: hồ sơ công khai, theo dõi, chặn và bảng tin

Mỗi thành viên có thể bật một trang tại `/u/{tên người dùng}` gồm tên, ảnh, giới thiệu, tháng tham gia, các quy trình đã xuất bản và số liệu theo dõi. Bảng tin tại `/community` dành cho thành viên đã đăng nhập: đăng bài, trả lời, thích, lưu và chép liên kết. Tính năng nằm sau cờ `community` (`FLOWCORTEX_COMMUNITY_ENABLED`, mặc định tắt); khi tắt, mọi đường dẫn `/api/v1/community/**` trả `503` và không ghi gì.

## UC-CM-01 — Bật và chỉnh trang hồ sơ công khai

- **Tác nhân** — Chủ hồ sơ (Thành viên).
- **Điều kiện trước** — Thành viên đã đăng nhập, tài khoản đang hoạt động, đã xác minh email, không chờ xóa và đã đặt tên người dùng (`username`).
- **Luồng chính** — Tại trang Hồ sơ, mục *Trang công khai của bạn*, thành viên bật trang công khai, chọn có mở cho khách chưa đăng nhập hay không và nhập giới thiệu văn bản thường tối đa 300 ký tự.
- **Luồng thay thế** — Thành viên có thể tắt trang công khai bất kỳ lúc nào; khi tắt, người lạ không còn mở được `/u/{username}` và lượt theo dõi đi tới người khác tạm ngưng hiệu lực mở quyền riêng tư `followers`.
- **Ngoại lệ** — Bật trang khi chưa có tên người dùng bị từ chối `422 COMMUNITY_USERNAME_REQUIRED`.
- **Kết quả** — Hồ sơ công khai được tạo hoặc cập nhật trong `community_profile`.
- **Kiểm thử** — [CM-IT-01](testing.md#cm-it-01) · [CM-CT-01](testing.md#cm-ct-01)

## UC-CM-02 — Xem trang hồ sơ công khai

- **Tác nhân** — Khách chưa đăng nhập, Thành viên.
- **Điều kiện trước** — Cờ `community` đang bật; chủ hồ sơ đã bật trang và cấu hình quyền riêng tư cho phép người xem truy cập.
- **Luồng chính** — Người xem mở `/u/{tên người dùng}` để xem tên công khai, ảnh đại diện (trả bằng byte thay vì liên kết ký sẵn chứa mã thành viên), giới thiệu, tháng tham gia, các quy trình đã xuất bản công khai và số liệu/danh sách theo dõi nếu được phép.
- **Luồng thay thế** — Khách chưa đăng nhập chỉ đọc được khi chủ hồ sơ đặt `everyone` và bật mở cho khách, có giới hạn tần suất đọc theo địa chỉ IP.
- **Ngoại lệ** — Mọi lý do không hiển thị (tên không tồn tại, trang tắt, `only_me`, `followers` với người chưa theo dõi, tài khoản bị khóa, tài khoản đang chờ xóa, hoặc chặn hai chiều) đều trả cùng một phản hồi `404`. API không trả email, số điện thoại, mã nội bộ hay số quy trình riêng tư.
- **Kết quả** — Người xem nhận đúng phạm vi thông tin theo quyền riêng tư và quy tắc tên công khai `app_user_public_name`.
- **Kiểm thử** — [CM-IT-01](testing.md#cm-it-01) · [CM-IT-05](testing.md#cm-it-05) · [CM-IT-06](testing.md#cm-it-06)

## UC-CM-03 — Theo dõi hoặc bỏ theo dõi thành viên

- **Tác nhân** — Thành viên.
- **Điều kiện trước** — Cờ `community` đang bật; người theo dõi đã bật trang hồ sơ của chính mình và không bị chặn hai chiều với đối tượng.
- **Luồng chính** — Thành viên bấm Theo dõi; backend khóa cặp bằng `pg_advisory_xact_lock`, kiểm tra chặn hai chiều và chèn vào `community_follow`. Thành viên bấm Bỏ theo dõi để xóa bản ghi tương ứng.
- **Luồng thay thế** — Bỏ theo dõi luôn xóa được lượt theo dõi kể cả khi trang đối phương đã tắt, bị khóa hoặc đang chờ xóa. Lặp lại thao tác theo dõi người đang theo dõi không tốn thêm hạn mức giờ.
- **Ngoại lệ** — Chưa bật trang của mình trả `422 COMMUNITY_PROFILE_REQUIRED`; tự theo dõi mình trả `422 COMMUNITY_SELF`; vượt giới hạn mỗi giờ trả `429` kèm `Retry-After`.
- **Kết quả** — Quan hệ theo dõi được cập nhật an toàn trước đua tranh với lệnh chặn.
- **Kiểm thử** — [CM-IT-02](testing.md#cm-it-02)

## UC-CM-04 — Chặn hoặc bỏ chặn thành viên

- **Tác nhân** — Thành viên.
- **Điều kiện trước** — Đã đăng nhập và cờ `community` đang bật; đối tượng là thành viên xem được hoặc đang theo dõi mình.
- **Luồng chính** — Thành viên xác nhận chặn trong hộp thoại. Backend khóa cặp (`lockPair`), xóa mọi lượt theo dõi hai chiều giữa hai bên, lưu bản ghi vào `community_block` kèm bản chụp tên tại thời điểm chặn và không gửi thông báo cho bên bị chặn. Hai bên không còn thấy hồ sơ, bài viết, trả lời hay số đếm của nhau.
- **Luồng thay thế** — Chỉ người chặn mới mở danh sách chặn và gỡ chặn được trong trang Hồ sơ; lượt theo dõi cũ không tự khôi phục sau khi bỏ chặn.
- **Ngoại lệ** — Chặn chỉ có hiệu lực khi đăng nhập: hồ sơ mở cho khách vẫn đọc được khi đăng xuất (hộp thoại chặn thông báo rõ điểm này).
- **Kết quả** — Hai tài khoản được cách ly hai chiều hoàn toàn trên mọi tuyến cộng đồng khi đăng nhập.
- **Kiểm thử** — [CM-IT-02](testing.md#cm-it-02) · [CM-IT-03](testing.md#cm-it-03)

## UC-CM-05 — Nhận thông báo theo dõi, trả lời và thích

- **Tác nhân** — Chủ hồ sơ (Thành viên).
- **Điều kiện trước** — Có lượt theo dõi mới, trả lời bài viết hoặc lượt thích hợp lệ và tác giả được phép xem hồ sơ của người thao tác.
- **Luồng chính** — Hệ thống gộp lượt theo dõi mới thành một thông báo mỗi ngày (giờ Việt Nam, mỗi người theo dõi nhắc một lần/ngày), gửi từng thông báo riêng cho mỗi trả lời mới và gộp lượt thích theo từng bài viết trong ngày.
- **Luồng thay thế** — Thành viên bật/tắt độc lập ba lựa chọn *Người theo dõi mới*, *Trả lời bài viết* và *Lượt thích* trong tùy chọn thông báo.
- **Ngoại lệ** — Tác giả không nhận thông báo nếu không được xem hồ sơ của người thao tác (tránh rò rỉ danh tính người bị giới hạn quyền riêng tư).
- **Kết quả** — Chủ hồ sơ nhận thông báo đúng mức gom nhóm và tôn trọng tùy chọn riêng tư.
- **Kiểm thử** — [CM-IT-02](testing.md#cm-it-02) · [CM-IT-03](testing.md#cm-it-03)

## UC-CM-06 — Đọc bảng tin và lưu bài viết

- **Tác nhân** — Thành viên.
- **Điều kiện trước** — Đã đăng nhập và cờ `community` đang bật.
- **Luồng chính** — Thành viên mở `/community` và đọc bảng tin theo bốn thứ tự: mới nhất, đang theo dõi, phổ biến (nhiều lượt thích nhất trong các bài đăng 30 ngày gần đây) và đã lưu. Phân trang bằng con trỏ giữ vị trí ổn định khi có bài mới; riêng thứ tự phổ biến chỉ đếm lượt thích tới mốc mở trang đầu và giao diện lọc trùng nếu lượt thích bị rút giữa chừng. Thành viên có thể lưu bài hoặc sao chép liên kết `/community/posts/{id}`.
- **Luồng thay thế** — Bài viết chỉ hiển thị nếu trạng thái là `visible` và người đọc được xem hồ sơ tác giả; tác giả luôn thấy bài của chính mình kể cả khi đã tắt trang.
- **Ngoại lệ** — Chưa đăng nhập truy cập `/community/posts/**` bị từ chối `401`.
- **Kết quả** — Thành viên duyệt bảng tin ổn định, lưu bài và mở thẳng liên kết chi tiết bài viết.
- **Kiểm thử** — [CM-IT-03](testing.md#cm-it-03) · [CM-CT-01](testing.md#cm-ct-01)

## UC-CM-07 — Đăng, sửa và xóa bài viết

- **Tác nhân** — Chủ hồ sơ (Thành viên).
- **Điều kiện trước** — Đã bật trang hồ sơ công khai của mình và còn hạn mức đăng bài trong giờ (`FLOWCORTEX_COMMUNITY_POSTS_PER_HOUR`).
- **Luồng chính** — Thành viên đăng bài văn bản thường tối đa 4000 ký tự, kèm tối đa 4 ảnh và tối đa 1 quy trình đã xuất bản công khai. Ảnh được xác nhận giữ lại hẳn qua `MediaJobs` trước khi ghi bài. Sửa bài chỉ đổi phần chữ và ghi `edited_at`; xóa bài xóa hẳn cùng ảnh, trả lời và lượt thích.
- **Luồng thay thế** — Tác giả đã tắt trang vẫn thấy, sửa và xóa được bài của mình. Nếu quy trình đính kèm bị ẩn, gỡ xuất bản hoặc xóa, bài hiển thị trạng thái quy trình không còn khả dụng mà không lộ tên hay mã.
- **Ngoại lệ** — Chưa bật trang trả `422 COMMUNITY_PROFILE_REQUIRED`; vượt giới hạn mỗi giờ trả `429`; nội dung chỉ gồm khoảng trắng (kể cả Unicode và ký tự không hiển thị) bị từ chối `400`; không giữ được ảnh thì bài không được đăng; người khác sửa/xóa bài trả `404`.
- **Kết quả** — Bài viết hợp lệ được xuất bản trên bảng tin kèm ảnh và quy trình công khai.
- **Kiểm thử** — [CM-UT-01](testing.md#cm-ut-01) · [CM-IT-03](testing.md#cm-it-03) · [CM-CT-01](testing.md#cm-ct-01)

## UC-CM-08 — Trả lời và thích bài viết

- **Tác nhân** — Chủ hồ sơ (Thành viên).
- **Điều kiện trước** — Xem được bài viết mục tiêu, đã bật trang hồ sơ của mình và còn hạn mức trả lời trong giờ (`FLOWCORTEX_COMMUNITY_REPLIES_PER_HOUR`).
- **Luồng chính** — Thành viên gửi trả lời một cấp (tối đa 1000 ký tự) hoặc bật/tắt lượt thích trên bài viết. Số lượt thích chỉ hiển thị tổng, không liệt kê danh tính. Người viết trả lời có thể xóa trả lời của mình (chưa hỗ trợ sửa trả lời).
- **Luồng thay thế** — Mọi truy vấn liệt kê và đếm trả lời đều lọc theo trạng thái `visible` và quyền xem hồ sơ tác giả.
- **Ngoại lệ** — Trả lời chỉ gồm khoảng trắng Unicode bị từ chối `400`; vượt giới hạn mỗi giờ trả `429`; bài viết không xem được hoặc đã bị ẩn/xóa trả `404`.
- **Kết quả** — Trả lời và lượt thích được lưu và phát thông báo theo quy tắc `UC-CM-05`.
- **Kiểm thử** — [CM-IT-03](testing.md#cm-it-03)

## UC-CM-09 — Báo xấu bài viết hoặc trả lời

- **Tác nhân** — Thành viên.
- **Điều kiện trước** — Đã đăng nhập, xem được bài viết hoặc trả lời của người khác và còn hạn mức tối đa 10 báo cáo mỗi giờ.
- **Luồng chính** — Thành viên bấm *Báo xấu*, chọn một lý do (`spam`, `harmful`, `scam`, `inappropriate`, `other`) và nhập ghi chú tùy chọn tối đa 1000 ký tự. Backend khóa dòng nội dung `visible` (`FOR SHARE`) và ghi vào `community_report`.
- **Luồng thay thế** — Báo lại cùng một nội dung không ghi thêm bản ghi mới và trả cùng kết quả `204 No Content`.
- **Ngoại lệ** — Báo nội dung của chính mình trả `403`; nội dung không xem được trả `404` thống nhất như khi đọc; lý do sai hoặc ghi chú quá 1000 ký tự trả `400`; lần báo thứ 11 trong giờ trả `429` kèm `Retry-After`.
- **Kết quả** — Nội dung bị báo xuất hiện (hoặc mở lại) trong hàng đợi kiểm duyệt quản trị.
- **Kiểm thử** — [CM-IT-04](testing.md#cm-it-04) · [CM-CT-01](testing.md#cm-ct-01)

## UC-CM-10 — Kiểm duyệt hàng đợi báo cáo cộng đồng

- **Tác nhân** — Nhân viên kiểm duyệt (`moderation.report.view`, `moderation.report.resolve`, `moderation.content.hide`).
- **Điều kiện trước** — Đã đăng nhập ứng dụng quản trị và mở `/community-reports` (vẫn hoạt động cả khi cờ `community` tắt).
- **Luồng chính** — Trang hiển thị một dòng cho mỗi bài viết hoặc trả lời bị báo gồm chữ, ảnh, tác giả, số báo cáo đang mở, tổng hợp lý do, ghi chú và trạng thái hiển thị (không nêu danh tính người báo). Nhân viên lọc *Chờ xử lý* (chỉ lý do/ghi chú từ báo cáo đang mở) hoặc *Đã xử lý* (mọi báo cáo), và thực hiện **Ẩn** (có hộp hỏi lại), **Khôi phục** hoặc **Bỏ qua**.
- **Luồng thay thế** — **Ẩn** chuyển `status = hidden` (rời mọi danh sách kể cả với tác giả), đóng báo cáo mở và gửi một thông báo cho tác giả không kèm người báo, lý do hay ghi chú. **Khôi phục** hiện lại nội dung không gửi thông báo. **Bỏ qua** đóng các báo cáo mở và giữ nguyên nội dung; báo cáo mới của người khác sẽ mở lại dòng này. Lặp lại cùng thao tác không gây thay đổi.
- **Ngoại lệ** — Thiếu từng khóa quyền `moderation.*` bị từ chối `403`. Mỗi thao tác ghi nhật ký kiểm toán theo tên thao tác và mã nội dung, không kèm văn bản hay ghi chú.
- **Kết quả** — Trạng thái hiển thị của nội dung cộng đồng và các báo cáo liên quan được xử lý đúng phân quyền.
- **Kiểm thử** — [CM-IT-04](testing.md#cm-it-04) · [CM-IT-05](testing.md#cm-it-05) · [CM-CT-02](testing.md#cm-ct-02) · [CM-AC-01](testing.md#cm-ac-01)

## Quy tắc nghiệp vụ và quyền riêng tư

Trang tắt cho đến khi chủ hồ sơ bật. Khi đã bật, bốn lựa chọn ở mục **Quyền riêng tư** quyết định phạm vi hiển thị:

| Lựa chọn | Tác dụng |
|---|---|
| Ai xem được hồ sơ | `everyone`: mọi thành viên, thêm khách chưa đăng nhập nếu chủ hồ sơ cho phép. `followers`: chỉ người đang theo dõi; người mới không tìm thấy trang. `only_me`: không ai khác. |
| Ai xem được hoạt động | Ai mở được danh sách người theo dõi và đang theo dõi. |
| Số liệu | Ẩn các con số, và đóng luôn hai danh sách vì danh sách đếm được. |
| Ai nhắn tin được | **Chưa có tác dụng**: thành viên chưa nhắn tin được cho nhau. |

Quy tắc tên công khai và phạm vi kiểm duyệt:

- Tên hiển thị trùng với phần trước `@` của email, hoặc là một địa chỉ email, được thay bằng tên người dùng qua hàm SQL `app_user_public_name` trên mọi trang cộng đồng, danh sách, thông báo và dùng chung ở trang chia sẻ quy trình, thẻ Khám phá, đánh giá qua `UserDirectory.findNamesByIds` (người chưa có tên người dùng hiện *Một thành viên* theo ngôn ngữ người đọc; màn hình quản trị vẫn hiện tên đã lưu). Giới hạn: nếu email đã đổi thì phần đầu email cũ không còn nhận ra được.
- Xóa tài khoản xóa mọi hàng cộng đồng theo khóa ngoại (`ON DELETE CASCADE`). Theo dõi và chặn không chặn yêu cầu xóa tài khoản; trang biến mất ngay khi yêu cầu được gửi.
- Quyền kiểm duyệt: Xem danh sách (`moderation.report.view`); Ẩn và Khôi phục (`moderation.report.resolve` + `moderation.content.hide`); Bỏ qua (`moderation.report.resolve`).
- Chưa có: đính kèm kết quả chạy, mục bài viết trên trang hồ sơ, sửa trả lời, đổi ảnh hoặc quy trình khi sửa bài, báo xấu hồ sơ, khiếu nại, ghi chú nội bộ, khóa quyền đăng bài, tự động ẩn.
- Giới hạn kiểm duyệt: báo cáo mất theo nội dung bị xóa và theo tài khoản người báo (nếu mọi người báo đều xóa tài khoản, dòng rời danh sách và nội dung đã ẩn không khôi phục được từ màn hình này); thông báo bị ẩn chỉ tắt được cùng mọi thông báo trong ứng dụng.

## Sơ đồ use case

![Use case cộng đồng](diagrams/images/use-case.svg)

Phân tách tác vụ của khách, thành viên, chủ hồ sơ và nhân viên kiểm duyệt qua `UC-CM-01` đến `UC-CM-10`. [Nguồn PlantUML](diagrams/source/use-case.puml)

## Sơ đồ hoạt động

![Activity xem hồ sơ, theo dõi và chặn](diagrams/images/activity.svg)

Luồng mở hồ sơ công khai, kiểm tra cờ `community`, `404` thống nhất, khóa cặp khi theo dõi và chặn hai chiều. [Nguồn PlantUML](diagrams/source/activity.puml)

![Activity đọc bảng tin, đăng bài, trả lời và thích](diagrams/images/feed-activity.svg)

Luồng đọc bảng tin, đăng bài kèm ảnh/quy trình, trả lời, thích và quy tắc gom thông báo. [Nguồn PlantUML](diagrams/source/feed-activity.puml)

## Sơ đồ tuần tự

![Sequence cộng đồng và kiểm duyệt](diagrams/images/sequence.svg)

Tương tác giữa giao diện thành viên, giao diện quản trị, backend, `MediaJobs` và PostgreSQL cho bảng tin, đăng bài có giữ ảnh, chặn thành viên, báo xấu và kiểm duyệt. [Nguồn PlantUML](diagrams/source/sequence.puml)

## Sơ đồ lớp miền

![Các lớp miền của cộng đồng](diagrams/images/domain-class.svg)

Mô hình các kiểu dữ liệu miền từ `com.flowcortex.community.infrastructure` (`Member`, `Block`, `Post`, `PostImage`, `Reply`, `ReportedContent`, `ReportLine`, `Kind`). [Nguồn PlantUML](diagrams/source/domain-class.puml) · [PostRepository.java](../../../backend/modules/community/src/main/java/com/flowcortex/community/infrastructure/PostRepository.java) · [ReportRepository.java](../../../backend/modules/community/src/main/java/com/flowcortex/community/infrastructure/ReportRepository.java) · [ERD](../../ERD.md#cộng-đồng-v20261223500--v20261223504-v20261223700)

## Kiểm thử

Danh mục ca kiểm thử chi tiết nằm tại [testing.md](testing.md):

- [CM-UT-01](testing.md#cm-ut-01) — Giữ ảnh hẳn trước khi ghi bài viết (`PostServiceTest`).
- [CM-IT-01](testing.md#cm-it-01) — `404` thống nhất, không lộ dữ liệu nội bộ, khách và 4 tùy chọn riêng tư ([Khách chỉ đọc được phần chủ hồ sơ đã mở](../../../backend/boot/app/src/test/java/com/flowcortex/app/community/CommunityProfileIT.java#L85)).
- [CM-IT-02](testing.md#cm-it-02) — Theo dõi, chặn hai chiều im lặng, đua tranh đồng thời, hạn mức và thông báo gộp (`CommunityRelationsIT`).
- [CM-IT-03](testing.md#cm-it-03) — Bảng tin, quyền sửa/xóa, phân trang ổn định, chặn hai chiều và quy trình đính kèm (`CommunityFeedIT`).
- [CM-IT-04](testing.md#cm-it-04) — Báo xấu, giới hạn 10 lần/giờ, hàng đợi kiểm duyệt, ẩn/khôi phục/bỏ qua và nhật ký kiểm toán (`CommunityReportsIT`).
- [CM-IT-05](testing.md#cm-it-05) — Cờ `community` tắt trả `503` cho thành viên nhưng vẫn giữ hàng đợi kiểm duyệt (`CommunitySwitchedOffIT`).
- [CM-IT-06](testing.md#cm-it-06) — Tên công khai và ẩn quy trình bị kiểm duyệt trên các bề mặt liên module.
- [CM-CT-01](testing.md#cm-ct-01) · [CM-CT-02](testing.md#cm-ct-02) — Kiểm thử giao diện thành viên và trang quản trị kiểm duyệt.
