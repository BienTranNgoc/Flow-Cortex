# Tài khoản và xác thực

Khách có thể đăng ký, xác minh email, đăng nhập hoặc khôi phục mật khẩu theo cấu hình hệ thống. Thành viên đã xác thực quản lý phiên và hồ sơ cá nhân tại `/profile`. Quản trị viên đăng nhập qua ứng dụng quản trị và quản lý trạng thái tài khoản theo phân quyền. Luồng hướng dẫn người dùng mới nằm tại [Onboarding](../onboarding/README.md).

## UC-AUTH-01 — Đăng ký và xác minh tài khoản

- **Tác nhân** — Khách.
- **Điều kiện trước** — Truy cập màn hình đăng ký, email chưa gắn với tài khoản đã xác minh.
- **Luồng chính** — Khách nhập email, mật khẩu và tên ở màn hình đăng ký. Backend kiểm tra định dạng, tính duy nhất của email (không phân biệt chữ hoa/thường), tạo tài khoản `AppUser` vai trò `MEMBER` và cấp token (hoặc yêu cầu mở liên kết xác nhận email nếu cấu hình bắt buộc xác minh).
- **Luồng thay thế** — Nếu đăng ký lại trên một email đã tạo trước đó nhưng chưa xác minh email, hệ thống thay thế thông tin chưa được chứng minh (`replaceUnconfirmedRegistration`). Tài khoản đăng nhập lần đầu bằng Google (`googleSignedUp`) được tạo ở trạng thái email đã xác minh và chưa có mật khẩu.
- **Ngoại lệ** — Dữ liệu thiếu/không hợp lệ hoặc trùng email đã tồn tại bị từ chối với `Problem Detail`.
- **Kết quả** — Tài khoản mới được tạo ở trạng thái `ACTIVE`, vai trò `MEMBER` và có thể đăng nhập.
- **Kiểm thử** — [AUTH-IT-01](testing.md#auth-it-01) · [AUTH-AC-01](testing.md#auth-ac-01)

## UC-AUTH-02 — Đăng nhập tài khoản

- **Tác nhân** — Khách, Thành viên, Quản trị viên.
- **Điều kiện trước** — Tài khoản đã tồn tại, đang ở trạng thái `ACTIVE` và không nằm trong khoảng khóa tạm thời do nhập sai nhiều lần.
- **Luồng chính** — Người dùng gửi email và mật khẩu từ màn hình đăng nhập (ứng dụng thành viên hoặc màn hình đăng nhập riêng của ứng dụng quản trị). Backend kiểm tra mật khẩu, đặt lại bộ đếm đăng nhập sai (`resetFailedLoginAttempts`), cấp `accessToken` cùng `RefreshToken` theo `familyId`, sau đó giao diện gọi `GET /api/v1/auth/me` để lấy thông tin người dùng hiện tại.
- **Luồng thay thế** — Nếu tài khoản bật xác thực hai lớp (TOTP), hệ thống yêu cầu bước xác minh mã TOTP hoặc mã khôi phục trước khi hoàn tất phiên.
- **Ngoại lệ** — Sai mật khẩu hoặc email không tồn tại trả `401` (`application/problem+json`) và tăng bộ đếm `failedLoginAttempts` (khóa tạm thời `lockedUntil` khi chạm ngưỡng). Tài khoản `SUSPENDED` trả `403` (`application/problem+json`), kể cả khi gọi các API bảo vệ bằng JWT đã cấp trước đó.
- **Kết quả** — Phiên đăng nhập hợp lệ được mở; quản trị viên truy cập được các chức năng đúng theo quyền vai trò.
- **Kiểm thử** — [AUTH-IT-02](testing.md#auth-it-02) · [AUTH-IT-04](testing.md#auth-it-04) · [AUTH-AC-01](testing.md#auth-ac-01)

## UC-AUTH-03 — Khôi phục mật khẩu

- **Tác nhân** — Khách, Thành viên.
- **Điều kiện trước** — Backend bật cờ tính năng `passwordReset` trong `GET /api/v1/features`.
- **Luồng chính** — Màn hình đăng nhập hiển thị liên kết **Forgot password?** tới `/forgot-password`. Người dùng gửi yêu cầu đặt lại, mở liên kết nhận được để đặt mật khẩu mới; sau khi thành công, trang đăng nhập điền sẵn email và hiển thị thông báo đã đăng xuất các thiết bị khác.
- **Luồng thay thế** — Khi cờ `passwordReset` tắt, mục **Forgot password?** hiển thị dưới dạng văn bản vô hiệu hóa thay vì liên kết.
- **Ngoại lệ** — Liên kết đặt lại hết hạn hoặc không hợp lệ bị từ chối và yêu cầu tạo yêu cầu mới.
- **Kết quả** — Mật khẩu mới có hiệu lực và các phiên làm mới cũ bị thu hồi.
- **Kiểm thử** — [AUTH-CT-01](testing.md#auth-ct-01) · [AUTH-AC-01](testing.md#auth-ac-01)

## UC-AUTH-04 — Quản lý phiên và hồ sơ cá nhân

- **Tác nhân** — Thành viên, Quản trị viên.
- **Điều kiện trước** — Có phiên xác thực hợp lệ và tài khoản đang `ACTIVE`.
- **Luồng chính** — Thành viên mở `/profile`. Giao diện tải `GET /api/v1/auth/me`, `GET /api/v1/auth/profile` và một lượt duy nhất `GET /api/v1/auth/totp` dùng chung cho thẻ tóm tắt và mục cài đặt 2FA. Thẻ tóm tắt hiển thị ảnh bìa, avatar, tên, email, vai trò, số dư Credit, username, trạng thái tài khoản và 2FA (nằm trước phần cài đặt trên màn hình hẹp). Thành viên lưu tên hiển thị/họ tên qua `PUT /api/v1/auth/profile`, lưu username riêng qua `PUT /api/v1/auth/profile/username`, đổi quyền riêng tư tự lưu qua `PATCH /api/v1/auth/profile/preferences/privacy`, và đổi ảnh đại diện/ảnh bìa qua hộp thoại chọn và cắt ảnh.
- **Luồng thay thế** — Xác minh điện thoại phụ thuộc cờ tính năng; API token chỉ xuất hiện cho `ADMIN` khi được bật; nút yêu cầu xóa tài khoản chỉ hiện khi máy chủ bật tính năng.
- **Ngoại lệ** — Yêu cầu tới API bảo vệ khi chưa xác thực trả `401 Problem Detail`. Nếu tài khoản bị quản trị viên chuyển sang `SUSPENDED`, mọi yêu cầu tiếp theo bị từ chối `403 Problem Detail`. Khi tải hoặc tải lại 2FA lỗi (`500`), thẻ tóm tắt hiển thị trạng thái chưa rõ (`Unavailable`) thay vì báo tắt hoặc giữ trạng thái cũ. Đổi username bị trùng trả `409` ngay dưới ô nhập; lỗi lưu quyền riêng tư (`500`) khôi phục lại giá trị đã lưu.
- **Kết quả** — Thông tin hồ sơ, username (kèm thời gian chờ 30 ngày cho lần đổi kế tiếp) và tùy chọn quyền riêng tư được cập nhật đồng bộ.
- **Kiểm thử** — [AUTH-IT-03](testing.md#auth-it-03) · [AUTH-IT-04](testing.md#auth-it-04) · [AUTH-CT-02](testing.md#auth-ct-02) · [AUTH-CT-03](testing.md#auth-ct-03) · [AUTH-AC-01](testing.md#auth-ac-01)

## Quy tắc nghiệp vụ và tài liệu liên quan

- Đối chiếu [route giao diện](../../../frontend/src/App.tsx), [Giao diện Hồ sơ](../../../frontend/src/features/auth/ProfilePage.tsx), [Figma](https://www.figma.com/design/KUYFs1mIACGwzKSpspH9BN?node-id=4027-3), [API](../../openapi.yaml) và [ERD](../../ERD.md).
- `RefreshToken` xoay vòng theo `familyId`; phát hiện dùng lại token đã sử dụng sẽ thu hồi cả họ phiên.
- Tài khoản `SUSPENDED` được kiểm tra lại trên từng yêu cầu ở backend nên bị chặn ngay lập tức dù JWT chưa hết hạn.

## Sơ đồ use case

![Use case tài khoản và xác thực](diagrams/images/use-case.svg)

Các luồng đăng ký, xác minh, đăng nhập, 2FA, khôi phục mật khẩu, hồ sơ cá nhân và quản trị trạng thái tài khoản. [Nguồn PlantUML](diagrams/source/use-case.puml)

## Sơ đồ hoạt động

![Activity tài khoản và xác thực](diagrams/images/activity.svg)

Luồng phân nhánh đăng ký, khôi phục mật khẩu và đăng nhập có kiểm tra trạng thái tài khoản và TOTP. [Nguồn PlantUML](diagrams/source/activity.puml)

## Sơ đồ tuần tự

![Sequence tài khoản và xác thực](diagrams/images/sequence.svg)

Tương tác giữa giao diện, backend và PostgreSQL khi đăng nhập, tải hồ sơ/2FA và cập nhật tên, username, quyền riêng tư. [Nguồn PlantUML](diagrams/source/sequence.puml)

## Sơ đồ lớp miền

![Các lớp miền của tài khoản và xác thực](diagrams/images/domain-class.svg)

Mô hình lớp miền từ mã nguồn `com.flowcortex.user.domain` gồm `AppUser`, `Role`, `UserStatus` và `RefreshToken`. [Nguồn PlantUML](diagrams/source/domain-class.puml) · [AppUser.java](../../../backend/modules/user/src/main/java/com/flowcortex/user/domain/AppUser.java) · [RefreshToken.java](../../../backend/modules/user/src/main/java/com/flowcortex/user/domain/RefreshToken.java)

## Kiểm thử

Danh mục ca kiểm thử đầy đủ nằm tại [testing.md](testing.md):

- [AUTH-IT-01](testing.md#auth-it-01) — Đăng ký email mới trả `201`, tạo `MEMBER` và đăng nhập được.
- [AUTH-IT-02](testing.md#auth-it-02) — Đăng nhập sai mật khẩu trả `401 Problem Detail`.
- [AUTH-IT-03](testing.md#auth-it-03) — API `/me` từ chối yêu cầu chưa xác thực và cập nhật hồ sơ phản ánh đồng bộ.
- [AUTH-IT-04](testing.md#auth-it-04) — Tài khoản bị đình chỉ trả `403` cả lúc đăng nhập và khi dùng token cũ.
- [AUTH-CT-01](testing.md#auth-ct-01) — Hiển thị/vô hiệu hóa liên kết khôi phục mật khẩu theo cờ `passwordReset`.
- [AUTH-CT-02](testing.md#auth-ct-02) — Thẻ hồ sơ dùng chung một truy vấn 2FA và xử lý lỗi tải/refetch.
- [AUTH-CT-03](testing.md#auth-ct-03) — Lưu tách biệt tên và username, xử lý trùng `409` và hoàn tác lỗi quyền riêng tư.
