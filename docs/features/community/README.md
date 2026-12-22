# Cộng đồng: hồ sơ công khai, theo dõi và chặn

Mỗi thành viên có thể bật một trang tại `/u/{tên người dùng}` gồm tên, ảnh, giới thiệu, tháng tham gia, các quy trình đã xuất bản và số liệu theo dõi. Tính năng nằm sau cờ `community` (`FLOWCORTEX_COMMUNITY_ENABLED`, mặc định tắt); khi tắt, mọi đường dẫn `/api/v1/community/**` trả 503 và không ghi gì.

## Ai xem được gì

Trang tắt cho đến khi chủ hồ sơ bật. Khi đã bật, bốn lựa chọn ở mục **Quyền riêng tư** quyết định phần còn lại:

| Lựa chọn | Tác dụng |
|---|---|
| Ai xem được hồ sơ | `everyone`: mọi thành viên, thêm khách chưa đăng nhập nếu chủ hồ sơ cho phép. `followers`: chỉ người đang theo dõi; người mới không tìm thấy trang. `only_me`: không ai khác. |
| Ai xem được hoạt động | Ai mở được danh sách người theo dõi và đang theo dõi. |
| Số liệu | Ẩn các con số, và đóng luôn hai danh sách vì danh sách đếm được. |
| Ai nhắn tin được | **Chưa có tác dụng**: thành viên chưa nhắn tin được cho nhau. |

Người lạ nhận cùng một lỗi 404 khi tên không tồn tại, trang tắt, tài khoản bị khóa, tài khoản đang chờ xóa, hoặc một trong hai bên đã chặn bên kia. API không trả email, số điện thoại, mã nội bộ của thành viên hay số quy trình riêng tư. Ảnh đại diện được trả bằng byte vì liên kết ký sẵn chứa mã thành viên.

## Luồng

- **UC-CM-01 — Bật trang.** Trang Hồ sơ, mục *Trang công khai của bạn*. Cần có tên người dùng trước (422 `COMMUNITY_USERNAME_REQUIRED`). Giới thiệu là văn bản thường, tối đa 300 ký tự.
- **UC-CM-02 — Xem trang.** Khách bị giới hạn số lần đọc theo địa chỉ mạng.
- **UC-CM-03 — Theo dõi.** Người theo dõi phải bật trang của mình (422 `COMMUNITY_PROFILE_REQUIRED`), không tự theo dõi mình (422 `COMMUNITY_SELF`), và có giới hạn mỗi giờ (429 kèm `Retry-After`). Lượt theo dõi tạm ngưng tác dụng khi người theo dõi tắt trang.
- **UC-CM-04 — Chặn.** Xóa theo dõi hai chiều, ẩn hai chiều, không báo cho bên kia. Bỏ chặn trong cùng mục của trang Hồ sơ; lượt theo dõi cũ không quay lại.
- **UC-CM-05 — Thông báo.** Một thông báo gộp cho mỗi ngày (giờ Việt Nam); mỗi người theo dõi được nhắc một lần mỗi ngày. Tắt riêng bằng lựa chọn *Người theo dõi mới*.

Xóa tài khoản xóa mọi hàng cộng đồng theo khóa ngoại. Theo dõi và chặn không phải việc dang dở nên không chặn yêu cầu xóa tài khoản; trang biến mất ngay khi yêu cầu được gửi.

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
| Giao diện | [`community.test.tsx`](../../../frontend/src/features/community/community.test.tsx) |

## Sơ đồ use case

![Use case cộng đồng](diagrams/images/use-case.svg)

[Nguồn PlantUML](diagrams/source/use-case.puml)

## Sơ đồ hoạt động

![Activity xem hồ sơ, theo dõi và chặn](diagrams/images/activity.svg)

[Nguồn PlantUML](diagrams/source/activity.puml)
