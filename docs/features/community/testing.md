# Kiểm thử cộng đồng

Danh mục ca kiểm thử tiêu biểu cho [Cộng đồng: hồ sơ công khai, theo dõi, chặn và bảng tin](README.md). Liên kết trỏ tới các suite Unit, Integration và Component thật trong mã nguồn.

## Unit test

### CM-UT-01

- **UC liên quan** — [UC-CM-07](README.md#uc-cm-07--đăng-sửa-và-xóa-bài-viết).
- **Mục tiêu** — Xác nhận bài viết chỉ được ghi sau khi ảnh đính kèm đã được giữ lại hẳn qua `MediaJobs`; nếu không giữ được ảnh thì không ghi bài, nếu ghi bài thất bại thì ảnh tự hết hạn, và nếu ghi bài đã lọt qua bất chấp lỗi sau đó thì ảnh vẫn được giữ.
- **Điều kiện** — Mock `MediaJobs`, `PostRepository`, `MemberRepository`, `RelationRepository`.
- **Dữ liệu** — Ảnh upload hợp lệ và ảnh bị từ chối `UploadRejectedException`.
- **Các bước** — Gọi `PostService.create` trong các kịch bản giữ ảnh thành công, giữ ảnh lỗi và ghi bài lỗi.
- **Kết quả mong đợi** — `keepProfileImage` và `confirmProfileImages` chạy đúng thứ tự trước khi hoàn tất; không ghi bài khi giữ ảnh thất bại.
- **Liên kết kiểm thử** — [Giữ ảnh trước khi ghi bài](../../../backend/modules/community/src/test/java/com/flowcortex/community/application/PostServiceTest.java#L107)

## Integration test

### CM-IT-01

- **UC liên quan** — [UC-CM-01](README.md#uc-cm-01--bật-và-chỉnh-trang-hồ-sơ-công-khai), [UC-CM-02](README.md#uc-cm-02--xem-trang-hồ-sơ-công-khai).
- **Mục tiêu** — Xác nhận mọi hồ sơ không được hiển thị (không tồn tại, trang tắt, `only_me`, `followers`, tài khoản bị khóa/chờ xóa, chặn hai chiều) trả cùng một phản hồi `404`; không rò rỉ ID nội bộ/email/số điện thoại; khách chỉ đọc được phần chủ hồ sơ mở; bốn lựa chọn quyền riêng tư quyết định đúng khả năng đọc của người theo dõi và người lạ.
- **Điều kiện** — `flowcortex.community.enabled=true`, PostgreSQL thực.
- **Dữ liệu** — Các tài khoản ở đủ trạng thái riêng tư, khóa, chờ xóa và chặn.
- **Các bước** — Gửi yêu cầu `GET /api/v1/community/members/{username}` và các danh sách con từ khách, người theo dõi và người lạ.
- **Kết quả mong đợi** — Mọi nhánh ẩn trả cùng một payload `404`; phản hồi hợp lệ không chứa `id`, `email`, `phone`; khách chỉ thấy hồ sơ và danh sách được mở công khai.
- **Liên kết kiểm thử** — [Cùng một 404 cho mọi trang bị ẩn](../../../backend/boot/app/src/test/java/com/flowcortex/app/community/CommunityProfileIT.java#L31) · [Không lộ dữ liệu nội bộ](../../../backend/boot/app/src/test/java/com/flowcortex/app/community/CommunityProfileIT.java#L62) · [Khách chỉ đọc phần chủ hồ sơ đã mở](../../../backend/boot/app/src/test/java/com/flowcortex/app/community/CommunityProfileIT.java#L85) · [Bốn lựa chọn quyền riêng tư](../../../backend/boot/app/src/test/java/com/flowcortex/app/community/CommunityProfileIT.java#L109)

### CM-IT-02

- **UC liên quan** — [UC-CM-03](README.md#uc-cm-03--theo-dõi-hoặc-bỏ-theo-dõi-thành-viên), [UC-CM-04](README.md#uc-cm-04--chặn-hoặc-bỏ-chặn-thành-viên), [UC-CM-05](README.md#uc-cm-05--nhận-thông-báo-theo-dõi-trả-lời-và-thích).
- **Mục tiêu** — Xác nhận chặn xóa theo dõi hai chiều và ẩn hai chiều im lặng (không gửi thông báo); chỉ người chặn gỡ chặn được và không khôi phục theo dõi cũ; theo dõi đồng thời với chặn không bao giờ sống sót sau lệnh chặn; giới hạn theo dõi mỗi giờ (`429 Retry-After`), cấm tự theo dõi (`422`), gộp thông báo theo dõi trong ngày, xóa dữ liệu cộng đồng khi xóa tài khoản và bỏ theo dõi được cả khi trang đối phương đã tắt.
- **Điều kiện** — `flowcortex.community.follows-per-hour=3`, PostgreSQL thực.
- **Dữ liệu** — Cặp người dùng theo dõi/chặn, luồng chạy song song `CompletableFuture`, vượt hạn mức lượt thứ 4 trong giờ.
- **Các bước** — Thực thi chuỗi API theo dõi, bỏ theo dõi, chặn, bỏ chặn và đua tranh song song.
- **Kết quả mong đợi** — Không còn hàng `community_follow` giữa cặp đã chặn; không có thông báo loại `blocked`; quá giới hạn trả `429` kèm `Retry-After`.
- **Liên kết kiểm thử** — [Chặn hai chiều im lặng](../../../backend/boot/app/src/test/java/com/flowcortex/app/community/CommunityRelationsIT.java#L31) · [Chỉ người chặn gỡ được](../../../backend/boot/app/src/test/java/com/flowcortex/app/community/CommunityRelationsIT.java#L58) · [Đua tranh theo dõi và chặn](../../../backend/boot/app/src/test/java/com/flowcortex/app/community/CommunityRelationsIT.java#L88) · [Giới hạn mỗi giờ và tự theo dõi](../../../backend/boot/app/src/test/java/com/flowcortex/app/community/CommunityRelationsIT.java#L104)

### CM-IT-03

- **UC liên quan** — [UC-CM-06](README.md#uc-cm-06--đọc-bảng-tin-và-lưu-bài-viết), [UC-CM-07](README.md#uc-cm-07--đăng-sửa-và-xóa-bài-viết), [UC-CM-08](README.md#uc-cm-08--trả-lời-và-thích-bài-viết).
- **Mục tiêu** — Xác nhận mọi đường dẫn bảng tin yêu cầu đăng nhập (`401`), không lộ phần trước `@` của email làm tên hiển thị, người khác không sửa/xóa được bài hoặc trả lời, chặn ẩn bài/trả lời/số đếm hai chiều, phân trang ổn định ở cả 4 thứ tự, từ chối nội dung chỉ có khoảng trắng Unicode, quy trình đính kèm bị gỡ xuất bản hiển thị không khả dụng và thông báo thích gộp theo bài/ngày trong khi trả lời báo từng lần.
- **Điều kiện** — `flowcortex.community.enabled=true`, `posts-per-hour=5`, `replies-per-hour=2`.
- **Dữ liệu** — Bài viết, trả lời, ảnh, quy trình công khai và các tài khoản có quan hệ chặn/riêng tư.
- **Các bước** — Gọi API đọc bảng tin, đăng/sửa/xóa bài, trả lời, thích, lưu bài ở các trạng thái xác thực và quyền riêng tư khác nhau.
- **Kết quả mong đợi** — Khách bị từ chối `401`; người khác sửa/xóa bị từ chối `404`; chặn ẩn hoàn toàn hai chiều; tác giả đã tắt trang vẫn thấy và xóa được bài của mình.
- **Liên kết kiểm thử** — [Yêu cầu đăng nhập](../../../backend/boot/app/src/test/java/com/flowcortex/app/community/CommunityFeedIT.java#L50) · [Tên công khai không lộ email](../../../backend/boot/app/src/test/java/com/flowcortex/app/community/CommunityFeedIT.java#L65) · [Quyền sửa/xóa bài và trả lời](../../../backend/boot/app/src/test/java/com/flowcortex/app/community/CommunityFeedIT.java#L83) · [Chặn ẩn bài và số đếm hai chiều](../../../backend/boot/app/src/test/java/com/flowcortex/app/community/CommunityFeedIT.java#L105)

### CM-IT-04

- **UC liên quan** — [UC-CM-09](README.md#uc-cm-09--báo-xấu-bài-viết-hoặc-trả-lời), [UC-CM-10](README.md#uc-cm-10--kiểm-duyệt-hàng-đợi-báo-cáo-cộng-đồng).
- **Mục tiêu** — Xác nhận từ chối báo xấu nội dung của chính mình (`403`), nội dung không xem được (`404`), dữ liệu sai (`400`), ghi đúng một lần khi báo lại, chặn báo cáo thứ 11 trong giờ (`429 Retry-After`), hàng đợi gom một dòng cho mỗi nội dung không nêu tên người báo, thao tác ẩn/khôi phục/bỏ qua tôn trọng quyền `moderation.*` và ghi nhật ký kiểm toán không kèm nội dung chữ hay ghi chú.
- **Điều kiện** — `flowcortex.community.enabled=true`, tài khoản `OPERATION_MANAGER` và thành viên báo xấu.
- **Dữ liệu** — 11 bài viết, báo cáo trùng và lý do `spam`/`scam`.
- **Các bước** — Gửi báo xấu hợp lệ và không hợp lệ; đọc hàng đợi `/api/v1/admin/community-reports`; thực thi ẩn, khôi phục, bỏ qua và kiểm tra thiếu quyền (`403`).
- **Kết quả mong đợi** — Hàng đợi chỉ có 1 dòng/nội dung, không chứa thông tin người báo; ẩn đóng báo cáo mở và báo tác giả; bỏ qua rồi có báo cáo mới mở lại dòng.
- **Liên kết kiểm thử** — [Từ chối báo xấu không hợp lệ](../../../backend/boot/app/src/test/java/com/flowcortex/app/community/CommunityReportsIT.java#L47) · [Chống trùng và giới hạn 10 lần/giờ](../../../backend/boot/app/src/test/java/com/flowcortex/app/community/CommunityReportsIT.java#L72) · [Hàng đợi gom theo nội dung không lộ người báo](../../../backend/boot/app/src/test/java/com/flowcortex/app/community/CommunityReportsIT.java#L99)

### CM-IT-05

- **UC liên quan** — [UC-CM-02](README.md#uc-cm-02--xem-trang-hồ-sơ-công-khai), [UC-CM-10](README.md#uc-cm-10--kiểm-duyệt-hàng-đợi-báo-cáo-cộng-đồng).
- **Mục tiêu** — Khi cờ `community` tắt, mọi đường dẫn `/api/v1/community/**` trả `503` và không ghi dữ liệu, trong khi đường dẫn quản trị hàng đợi báo cáo vẫn hoạt động để nhân viên xử lý tiếp.
- **Điều kiện** — `flowcortex.community.enabled=false`.
- **Dữ liệu** — Yêu cầu tới API cộng đồng và API hàng đợi báo cáo quản trị.
- **Các bước** — Gọi các tuyến cộng đồng và tuyến kiểm duyệt quản trị khi cờ tắt.
- **Kết quả mong đợi** — Tuyến thành viên trả `503`; tuyến quản trị vẫn trả kết quả hợp lệ.
- **Liên kết kiểm thử** — [CommunitySwitchedOffIT](../../../backend/boot/app/src/test/java/com/flowcortex/app/community/CommunitySwitchedOffIT.java)

### CM-IT-06

- **UC liên quan** — [UC-CM-02](README.md#uc-cm-02--xem-trang-hồ-sơ-công-khai), [UC-CM-07](README.md#uc-cm-07--đăng-sửa-và-xóa-bài-viết).
- **Mục tiêu** — Đảm bảo quy tắc tên công khai `app_user_public_name` áp dụng nhất quán sang trang chia sẻ quy trình, thẻ Khám phá và đánh giá, đồng thời quy trình bị kiểm duyệt rời khỏi mọi danh sách chợ.
- **Điều kiện** — Tích hợp liên module giữa `community` và `workflow`.
- **Dữ liệu** — Tài khoản có tên trùng phần đầu email; quy trình công khai bị ẩn bởi kiểm duyệt.
- **Các bước** — Đọc liên kết chia sẻ, thẻ chợ, đánh giá và danh sách sau kiểm duyệt.
- **Kết quả mong đợi** — Không bao giờ lộ phần đầu email; quy trình bị kiểm duyệt không xuất hiện trên danh sách công khai.
- **Liên kết kiểm thử** — [WorkflowShareEndpointsIT](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/WorkflowShareEndpointsIT.java) · [MarketplaceEndpointsIT](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/MarketplaceEndpointsIT.java) · [WorkflowReviewEndpointsIT](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/WorkflowReviewEndpointsIT.java) · [WorkflowModerationGateIT](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/WorkflowModerationGateIT.java)

## Component test

### CM-CT-01

- **UC liên quan** — [UC-CM-01](README.md#uc-cm-01--bật-và-chỉnh-trang-hồ-sơ-công-khai), [UC-CM-06](README.md#uc-cm-06--đọc-bảng-tin-và-lưu-bài-viết), [UC-CM-07](README.md#uc-cm-07--đăng-sửa-và-xóa-bài-viết), [UC-CM-09](README.md#uc-cm-09--báo-xấu-bài-viết-hoặc-trả-lời).
- **Mục tiêu** — Xác nhận hành vi giao diện trang hồ sơ công khai, bảng tin, đăng/sửa/xóa bài và hộp thoại báo xấu phía thành viên.
- **Điều kiện** — Ứng dụng thành viên (`frontend`) với cờ `community` bật.
- **Dữ liệu** — Dữ liệu giả lập cho hồ sơ, bảng tin và thao tác báo xấu.
- **Các bước** — Thực thi các bộ test giao diện cộng đồng phía thành viên.
- **Kết quả mong đợi** — Hồ sơ, bảng tin và hộp thoại báo xấu hiển thị và gửi yêu cầu đúng đặc tả.
- **Liên kết kiểm thử** — [community.test.tsx](../../../frontend/src/features/community/community.test.tsx) · [feed.test.tsx](../../../frontend/src/features/community/feed.test.tsx) · [report.test.tsx](../../../frontend/src/features/community/report.test.tsx)

### CM-CT-02

- **UC liên quan** — [UC-CM-10](README.md#uc-cm-10--kiểm-duyệt-hàng-đợi-báo-cáo-cộng-đồng).
- **Mục tiêu** — Xác nhận giao diện trang quản trị `/community-reports` hiển thị hàng đợi báo cáo, phân quyền thao tác ẩn/khôi phục/bỏ qua và hộp xác nhận trước khi ẩn.
- **Điều kiện** — Ứng dụng quản trị (`admin`) với các vai trò kiểm duyệt khác nhau.
- **Dữ liệu** — Danh sách báo cáo đang chờ xử lý và đã xử lý.
- **Các bước** — Mở `/community-reports`, lọc trạng thái và thực hiện ẩn/khôi phục/bỏ qua.
- **Kết quả mong đợi** — Hiển thị đúng quyền, hỏi xác nhận trước khi ẩn và không lộ danh tính người báo.
- **Liên kết kiểm thử** — [CommunityReportsPage.test.tsx](../../../admin/src/features/communityReports/CommunityReportsPage.test.tsx)

## Nghiệm thu thủ công

### CM-AC-01

- **UC liên quan** — [UC-CM-01](README.md#uc-cm-01--bật-và-chỉnh-trang-hồ-sơ-công-khai) đến [UC-CM-10](README.md#uc-cm-10--kiểm-duyệt-hàng-đợi-báo-cáo-cộng-đồng).
- **Trạng thái** — **Chưa tự động hóa (nghiệm thu thủ công cuối-đến-cuối).**
- **Mục tiêu** — Kiểm tra trọn vòng đời trên môi trường chạy thật: bật trang hồ sơ công khai, đăng bài kèm 4 ảnh và quy trình, tương tác theo dõi/chặn giữa hai tài khoản, báo xấu rồi kiểm duyệt ẩn và khôi phục từ `/community-reports`.
- **Điều kiện** — Bật `FLOWCORTEX_COMMUNITY_ENABLED=true`, hai tài khoản thành viên và một tài khoản nhân viên kiểm duyệt.
- **Các bước** — Thực hiện đăng bài, báo xấu từ tài khoản thứ hai, ẩn từ `/community-reports`, kiểm tra thông báo cho tác giả rồi khôi phục.
- **Kết quả mong đợi** — Nội dung ẩn biến mất khỏi mọi danh sách và tác giả nhận một thông báo không lộ người báo; khôi phục làm nội dung hiện lại mà không gửi thông báo mới.
