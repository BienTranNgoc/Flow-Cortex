# Cộng đồng: hồ sơ công khai, theo dõi, chặn và bảng tin

Mỗi thành viên có thể bật một trang tại `/u/{tên người dùng}` gồm tên, ảnh, giới thiệu, tháng tham gia, các quy trình đã xuất bản và số liệu theo dõi. Bảng tin tại `/community` dành cho thành viên đã đăng nhập: đăng bài, trả lời, thích, lưu và chép liên kết. Tính năng nằm sau cờ `community` (`FLOWCORTEX_COMMUNITY_ENABLED`, mặc định tắt); khi tắt, mọi đường dẫn `/api/v1/community/**` trả 503 và không ghi gì.

## Ai xem được gì

Trang tắt cho đến khi chủ hồ sơ bật. Khi đã bật, bốn lựa chọn ở mục **Quyền riêng tư** quyết định phần còn lại:

| Lựa chọn | Tác dụng |
|---|---|
| Ai xem được hồ sơ | `everyone`: mọi thành viên, thêm khách chưa đăng nhập nếu chủ hồ sơ cho phép. `followers`: chỉ người đang theo dõi; người mới không tìm thấy trang. `only_me`: không ai khác. |
| Ai xem được hoạt động | Ai mở được danh sách người theo dõi và đang theo dõi. |
| Số liệu | Ẩn các con số, và đóng luôn hai danh sách vì danh sách đếm được. |
| Ai nhắn tin được | **Chưa có tác dụng**: thành viên chưa nhắn tin được cho nhau. |

Người lạ nhận cùng một lỗi 404 khi tên không tồn tại, trang tắt, tài khoản bị khóa, tài khoản đang chờ xóa, hoặc một trong hai bên đã chặn bên kia. API không trả email, số điện thoại, mã nội bộ của thành viên hay số quy trình riêng tư. Ảnh đại diện được trả bằng byte vì liên kết ký sẵn chứa mã thành viên.

Tên hiển thị trùng với phần trước `@` của email, hoặc là một địa chỉ email, được thay bằng tên người dùng ở mọi trang, danh sách và thông báo. Đây là trường hợp nhà cung cấp đăng nhập không gửi tên. Quy tắc nằm trong hàm SQL `app_user_public_name` nên áp dụng cho cả tên đã lưu từ trước. Trang chia sẻ quy trình, thẻ ở trang Khám phá, đánh giá và danh sách người vào bằng đường dẫn dùng cùng hàm này qua `UserDirectory.findNamesByIds`; ở đó, người chưa có tên người dùng hiện là *Một thành viên* theo ngôn ngữ người đọc. Màn hình quản trị vẫn hiện tên đã lưu. Giới hạn: nếu email đã đổi thì phần đầu của email cũ không còn nhận ra được.

Bài viết, trả lời và số trả lời theo cùng quy tắc: ai xem được hồ sơ của tác giả thì đọc được bài. Riêng tác giả luôn thấy, sửa và xóa được bài của mình, thấy và xóa được trả lời của mình, kể cả khi đã tắt trang. Chặn ẩn bài và trả lời của cả hai bên với nhau. Số lượt thích là tổng, không nêu tên ai. Chặn chỉ áp dụng khi đã đăng nhập: hồ sơ mở cho khách vẫn đọc được khi đăng xuất, và hộp thoại chặn nói rõ điều này.

## Luồng

- **UC-CM-01 — Bật trang.** Trang Hồ sơ, mục *Trang công khai của bạn*. Cần có tên người dùng trước (422 `COMMUNITY_USERNAME_REQUIRED`). Giới thiệu là văn bản thường, tối đa 300 ký tự.
- **UC-CM-02 — Xem trang.** Khách bị giới hạn số lần đọc theo địa chỉ mạng.
- **UC-CM-03 — Theo dõi.** Người theo dõi phải bật trang của mình (422 `COMMUNITY_PROFILE_REQUIRED`), không tự theo dõi mình (422 `COMMUNITY_SELF`), và có giới hạn mỗi giờ (429 kèm `Retry-After`). Lượt theo dõi tạm ngưng tác dụng khi người theo dõi tắt trang. Bỏ theo dõi luôn xóa lượt theo dõi, kể cả khi trang của người kia đã tắt, bị khóa hoặc đang chờ xóa.
- **UC-CM-04 — Chặn.** Xóa theo dõi hai chiều, ẩn hai chiều, không báo cho bên kia. Bỏ chặn trong cùng mục của trang Hồ sơ; lượt theo dõi cũ không quay lại.
- **UC-CM-05 — Thông báo.** Một thông báo gộp cho mỗi ngày (giờ Việt Nam); mỗi người theo dõi được nhắc một lần mỗi ngày. Tắt riêng bằng lựa chọn *Người theo dõi mới*. Mỗi trả lời là một thông báo; lượt thích gộp theo bài và ngày; hai loại này cũng có lựa chọn tắt riêng. Tác giả không nhận thông báo khi không được xem hồ sơ của người thao tác.
- **UC-CM-06 — Đọc bảng tin.** Bốn thứ tự: mới nhất, đang theo dõi, phổ biến (nhiều lượt thích nhất trong các bài đăng 30 ngày gần đây) và đã lưu. Con trỏ giữ vị trí nên bài mới không làm lặp hay mất bài ở trang sau. Riêng thứ tự phổ biến chỉ đếm lượt thích tới lúc mở trang đầu; nếu lượt thích bị rút giữa chừng, giao diện bỏ bài bị lặp. Liên kết của bài là `/community/posts/{id}`, người mở phải đăng nhập.
- **UC-CM-07 — Đăng bài.** Văn bản thường tối đa 4000 ký tự, tối đa 4 ảnh, một quy trình đã xuất bản cho mọi người. Cần bật trang của mình (422 `COMMUNITY_PROFILE_REQUIRED`); giới hạn mỗi giờ theo `FLOWCORTEX_COMMUNITY_POSTS_PER_HOUR`. Nội dung chỉ gồm khoảng trắng, kể cả khoảng trắng Unicode và ký tự không hiển thị, bị từ chối (400); trả lời cũng vậy. Ảnh được giữ lại hẳn trước khi ghi bài; không giữ được ảnh thì bài không được đăng. Sửa chỉ đổi phần chữ. Xóa là xóa hẳn cùng ảnh, trả lời và lượt thích. Quy trình bị ẩn, gỡ xuất bản hoặc xóa hiện là không còn khả dụng, không kèm tên và mã.
- **UC-CM-08 — Trả lời và thích.** Trả lời một cấp, tối đa 1000 ký tự, giới hạn theo `FLOWCORTEX_COMMUNITY_REPLIES_PER_HOUR`; người viết xóa được, chưa sửa được. Cột `status` (`visible`, `hidden`) của bài và trả lời được mọi truy vấn tôn trọng; giá trị này do màn hình kiểm duyệt đặt.
- **UC-CM-09 — Báo xấu.** Nút *Báo xấu* có trên bài và trả lời của người khác. Thành viên chọn một lý do (spam, gây hại, lừa đảo, không phù hợp, khác) và có thể ghi chú tối đa 1000 ký tự. Báo lại cùng nội dung không ghi thêm và nhận cùng câu trả lời. Nội dung của chính mình: 403; nội dung không xem được: 404 như khi đọc. Mỗi người tối đa 10 lần mỗi giờ (429 kèm `Retry-After`).
- **UC-CM-10 — Kiểm duyệt.** Trang quản trị *Báo cáo cộng đồng* (`/community-reports`) có một dòng cho mỗi bài hoặc trả lời bị báo: chữ, ảnh, tác giả, số báo cáo đang chờ, các lý do kèm số lượng, ghi chú và trạng thái hiển thị. Bộ lọc *Chờ xử lý* lấy lý do và ghi chú từ các báo cáo đang mở, *Đã xử lý* lấy từ mọi báo cáo.

Chưa có: đính kèm kết quả chạy (kho mã chưa có khái niệm chia sẻ kết quả chạy), mục bài viết trên trang hồ sơ, sửa trả lời, đổi ảnh hoặc quy trình khi sửa bài.

Xóa tài khoản xóa mọi hàng cộng đồng theo khóa ngoại. Theo dõi và chặn không phải việc dang dở nên không chặn yêu cầu xóa tài khoản; trang biến mất ngay khi yêu cầu được gửi.

## Kiểm duyệt

| Thao tác | Quyền | Kết quả |
|---|---|---|
| Xem danh sách | `moderation.report.view` | Không nêu tên người báo. |
| Ẩn (có hỏi lại) | `moderation.report.resolve` và `moderation.content.hide` | Nội dung rời mọi danh sách, kể cả với tác giả; báo cáo đang mở được đóng; tác giả nhận một thông báo, không kèm người báo, lý do hay ghi chú. |
| Khôi phục | như Ẩn | Nội dung hiện lại. Không gửi thông báo. |
| Bỏ qua | `moderation.report.resolve` | Đóng các báo cáo đang mở, giữ nguyên nội dung. Báo cáo mới của người khác mở lại dòng này. |

Lặp lại một thao tác không gây thay đổi. Mỗi thao tác được ghi vào nhật ký kiểm toán theo tên thao tác và mã nội dung, không kèm chữ hay ghi chú.

Giới hạn:

- Đường dẫn quản trị vẫn trả lời khi cờ `community` tắt, để nhân viên xử lý tiếp được.
- Báo cáo mất theo nội dung bị xóa và theo tài khoản của người báo. Nếu mọi người đã báo một nội dung đều xóa tài khoản, dòng đó rời danh sách và nội dung đã ẩn không khôi phục được từ màn hình này.
- Thông báo bị ẩn không có lựa chọn tắt riêng; chỉ tắt được cùng mọi thông báo trong ứng dụng.
- Chưa có: báo xấu hồ sơ, khiếu nại, ghi chú nội bộ, khóa quyền đăng bài, tự động ẩn.

```mermaid
flowchart LR
  member([Thành viên]) --- report["UC-CM-09 Báo xấu bài hoặc trả lời"]
  staff([Nhân viên kiểm duyệt]) --- queue["UC-CM-10 Xem danh sách bị báo"]
  staff --- hide["Ẩn hoặc khôi phục"]
  staff --- dismiss["Bỏ qua báo cáo"]
  author([Tác giả]) --- notice["Nhận thông báo bị ẩn"]
```

```mermaid
flowchart TD
  start([Thành viên bấm Báo xấu]) --> seen{Xem được nội dung?}
  seen -- Không --> e404[404]
  seen -- Có --> own{Của chính mình?}
  own -- Có --> e403[403]
  own -- Không --> again{Đã báo trước đó?}
  again -- Có --> sent[Báo đã gửi]
  again -- Không --> bound{Còn lượt trong giờ?}
  bound -- Không --> e429[429]
  bound -- Có --> store[Ghi báo cáo đang mở] --> sent
  store --> row[Dòng trong danh sách chờ xử lý] --> decide{Nhân viên quyết định}
  decide -- Ẩn --> hidden[Ẩn nội dung, đóng báo cáo, báo tác giả]
  decide -- Bỏ qua --> kept[Đóng báo cáo, giữ nội dung]
  hidden -- Khôi phục --> shown[Hiện lại nội dung]
  kept -- Người khác báo --> row
```

## Kiểm thử

| Trường hợp | Kiểm thử |
|---|---|
| Mọi trang bị ẩn trả cùng một 404 | [`CommunityProfileIT.aStrangerGetsTheSame404ForEveryMemberWhoIsNotShown`](../../../backend/boot/app/src/test/java/com/flowcortex/app/community/CommunityProfileIT.java) |
| Không lộ dữ liệu nội bộ | `CommunityProfileIT.aMemberReadsThePageAndNothingInternal` |
| Khách chỉ đọc trang được mở | `CommunityProfileIT.aVisitorReadsOnlyWhatTheOwnerOpened` |
| Bốn lựa chọn riêng tư | `CommunityProfileIT.theFourPrivacySettingsDecideWhatAFollowerAndAStrangerSee` |
| Chặn hai chiều, im lặng | [`CommunityRelationsIT.aBlockEndsFollowsBothWaysAndHidesBothWaysWithoutAWord`](../../../backend/boot/app/src/test/java/com/flowcortex/app/community/CommunityRelationsIT.java) |
| Theo dõi và chặn cùng lúc | `CommunityRelationsIT.aFollowRacingABlockNeverOutlivesIt` |
| Giới hạn mỗi giờ, tự theo dõi | `CommunityRelationsIT.followingIsLimitedPerHourNeedsAPageAndCannotNameOneself` |
| Phân trang bằng con trỏ | `CommunityRelationsIT.pagesStayStableWhileFollowsArrive` |
| Thông báo gộp và lựa chọn tắt | `CommunityRelationsIT.followersOfOneDayShareANotificationAndEachIsNamedOnce`, `theNewFollowerChoiceSilencesOnlyThisNotification` |
| Xóa tài khoản | `CommunityRelationsIT.removingTheAccountRemovesItsCommunityData` |
| Cờ tắt | [`CommunitySwitchedOffIT`](../../../backend/boot/app/src/test/java/com/flowcortex/app/community/CommunitySwitchedOffIT.java) |
| Bỏ theo dõi người không còn hiển thị | `CommunityRelationsIT.unfollowRemovesTheFollowOfAMemberWhoIsNoLongerShown` |
| Không lộ phần đầu của email | `CommunityRelationsIT.aNameTakenFromTheEmailIsNeverShown`, [`WorkflowShareEndpointsIT.aVisitorReadsTheOwnersUsernameOrANeutralWordInsteadOfPartOfTheEmail`](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/WorkflowShareEndpointsIT.java), [`MarketplaceEndpointsIT.aCardNeverShowsPartOfTheAuthorsEmail`](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/MarketplaceEndpointsIT.java), [`WorkflowReviewEndpointsIT.aReviewNeverShowsPartOfItsWritersEmail`](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/WorkflowReviewEndpointsIT.java) |
| Tác giả đã tắt trang vẫn thấy và xóa được bài | `CommunityFeedIT.anAuthorWhoTurnedTheirPageOffStillSeesAndDeletesTheirPostsAndReplies` |
| Không đăng bài khi không giữ được ảnh | [`PostServiceTest`](../../../backend/modules/community/src/test/java/com/flowcortex/community/application/PostServiceTest.java): `aPostWhoseImagesCannotBeKeptIsNotWritten`, `aFailedWriteLetsItsImagesExpire`, `aWriteThatWentThroughDespiteItsErrorKeepsItsImages` |
| Nội dung chỉ gồm khoảng trắng Unicode | `CommunityFeedIT.textOfNothingButUnicodeSpacesIsRefused` |
| Quy trình bị kiểm duyệt rời mọi danh sách của chợ | [`WorkflowModerationGateIT.moderatedWorkflowLeavesEveryMarketplaceRead`](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/WorkflowModerationGateIT.java) |
| Bảng tin cần đăng nhập; người khác không sửa, xóa được | [`CommunityFeedIT`](../../../backend/boot/app/src/test/java/com/flowcortex/app/community/CommunityFeedIT.java): `everyRouteNeedsASignedInMember`, `anotherMemberCannotEditOrDeleteAPostOrReply` |
| Chặn và quyền riêng tư với bài viết | `CommunityFeedIT.aBlockHidesPostsRepliesAndCountsBothWays`, `postsFollowTheProfileChoicesOfTheirAuthor` |
| Bài và trả lời bị ẩn | `CommunityFeedIT.aPostOrReplyHiddenByModerationIsNotRead` |
| Kiểm tra dữ liệu vào, giới hạn mỗi giờ | `CommunityFeedIT.inputIsCheckedAndHourlyLimitsHold` |
| Phân trang ổn định khi có bài và lượt thích mới | `CommunityFeedIT.everyOrderStaysStableWhilePostsAndLikesArrive` |
| Quy trình đính kèm không còn khả dụng; ảnh | `CommunityFeedIT.anAttachedWorkflowShowsAsUnavailableOnceItIsNotPublished`, `imagesAreKeptInOrderServedByLinkAndBelongToTheirUploader` |
| Thông báo trả lời và thích | `CommunityFeedIT.likesOfADayAreGroupedRepliesAreNotAndEachHasItsOwnChoice`, `anAuthorIsNotToldTheNameOfAMemberWhosePageIsClosedToThem` |
| Báo xấu: nội dung của mình, không xem được, dữ liệu sai | [`CommunityReportsIT`](../../../backend/boot/app/src/test/java/com/flowcortex/app/community/CommunityReportsIT.java): `ownUnseenAndUnknownContentIsRefusedAndNothingIsStored` |
| Báo lại chỉ ghi một lần, giới hạn mỗi giờ | `CommunityReportsIT.aRepeatedReportIsStoredOnceAndTheEleventhOfAnHourIsRefused` |
| Một dòng cho mỗi nội dung, không nêu người báo | `CommunityReportsIT.theQueueHoldsOneRowPerContentWithCountsImagesAndNoReporter` |
| Ẩn, khôi phục, thông báo cho tác giả | `CommunityReportsIT.aHiddenPostLeavesEveryReadUntilItIsRestored`, `aHiddenReplyLeavesTheListAndTheCount` |
| Bỏ qua rồi có báo cáo mới | `CommunityReportsIT.aDismissalLeavesTheContentAndANewReportOpensTheRowAgain` |
| Thiếu từng quyền; nhật ký kiểm toán | `CommunityReportsIT.eachMissingPermissionIs403`, `eachActionIsAuditedByContentIdWithoutTextOrNote` |
| Cờ tắt, nhân viên vẫn vào được | `CommunitySwitchedOffIT.staffStillReachTheReportQueue` |
| Giao diện báo xấu và trang kiểm duyệt | [`report.test.tsx`](../../../frontend/src/features/community/report.test.tsx), [`CommunityReportsPage.test.tsx`](../../../admin/src/features/communityReports/CommunityReportsPage.test.tsx) |
| Giao diện | [`community.test.tsx`](../../../frontend/src/features/community/community.test.tsx), [`feed.test.tsx`](../../../frontend/src/features/community/feed.test.tsx) |

## Sơ đồ use case

![Use case cộng đồng](diagrams/images/use-case.svg)

[Nguồn PlantUML](diagrams/source/use-case.puml)

## Sơ đồ hoạt động

![Activity xem hồ sơ, theo dõi và chặn](diagrams/images/activity.svg)

[Nguồn PlantUML](diagrams/source/activity.puml)

![Activity đọc bảng tin, đăng bài, trả lời và thích](diagrams/images/feed-activity.svg)

[Nguồn PlantUML](diagrams/source/feed-activity.puml)
