# Kiểm thử tài khoản và xác thực

Danh mục ca kiểm thử tiêu biểu cho [Tài khoản và xác thực](README.md). Xem [hướng dẫn kiểm thử](../../TESTING.md) để chạy suite và ghi nhận kết quả thực tế.

## Component test

### AUTH-CT-01

- **UC liên quan** — [UC-AUTH-03](README.md#uc-auth-03--khôi-phục-mật-khẩu).
- **Mục tiêu** — Xác nhận trạng thái mục “Forgot password?” trên màn hình đăng nhập bám theo cờ tính năng `passwordReset` từ `/api/v1/features`.
- **Điều kiện** — Màn hình `/login` nhận phản hồi `GET /api/v1/features`.
- **Dữ liệu** — `passwordReset: true` và `passwordReset: false`.
- **Các bước** — Mở `/login` với hai cấu hình cờ bật và tắt.
- **Kết quả mong đợi** — Khi bật, hiển thị liên kết tới `/forgot-password`; khi tắt, hiển thị văn bản vô hiệu hóa (`forgot-password-link--disabled`) thay vì liên kết.
- **Liên kết kiểm thử** — [Khôi phục được bật](../../../frontend/src/features/auth/LoginPage.test.tsx#L80) · [Khôi phục bị tắt](../../../frontend/src/features/auth/LoginPage.test.tsx#L89)

### AUTH-CT-02

- **UC liên quan** — [UC-AUTH-04](README.md#uc-auth-04--quản-lý-phiên-và-hồ-sơ-cá-nhân).
- **Mục tiêu** — Xác nhận thẻ tóm tắt hồ sơ hiển thị username, trạng thái tài khoản, số dư Credit và trạng thái 2FA dùng chung một lượt gọi `/api/v1/auth/totp`; khi tải lần đầu hoặc tải lại 2FA lỗi thì hiển thị trạng thái chưa rõ.
- **Điều kiện** — Thành viên đã đăng nhập, mở `/profile`.
- **Dữ liệu** — `balance: 9600`, `username: "member_one"`, phản hồi `/api/v1/auth/totp` thành công (`enabled: true`, `recoveryCodesLeft: 4`) và lỗi `500`.
- **Các bước** — Mở `/profile` trong ba kịch bản: 2FA bật, tải lần đầu `500`, và refetch nền `500`.
- **Kết quả mong đợi** — Chỉ gọi `/api/v1/auth/totp` đúng 1 lần cho cả thẻ tóm tắt và mục cài đặt; khi lỗi lần đầu hoặc lỗi refetch thì thẻ hiển thị `Unavailable` thay vì `Off` hay trạng thái cũ.
- **Liên kết kiểm thử** — [Dữ liệu thẻ hồ sơ](../../../frontend/src/features/auth/ProfilePage.test.tsx#L65) · [Lỗi tải 2FA](../../../frontend/src/features/auth/ProfilePage.test.tsx#L107) · [Lỗi tải lại 2FA khi đã có dữ liệu](../../../frontend/src/features/auth/ProfilePage.test.tsx#L119)

### AUTH-CT-03

- **UC liên quan** — [UC-AUTH-04](README.md#uc-auth-04--quản-lý-phiên-và-hồ-sơ-cá-nhân).
- **Mục tiêu** — Xác nhận lưu tên hiển thị/họ tên và lưu username thực hiện qua hai thao tác tách biệt, hiển thị ngày được đổi username tiếp theo, báo lỗi `409` khi trùng username và hoàn tác lựa chọn quyền riêng tư khi lưu thất bại.
- **Điều kiện** — Thành viên đã đăng nhập, mở `/profile`.
- **Dữ liệu** — `name: "Renamed"`, `username: "new_name"` (khóa tới `2099-01-15`), `username: "taken_one"` (`409`), lựa chọn quyền riêng tư `only_me` (`500`).
- **Các bước** — Lưu biểu mẫu tên, lưu biểu mẫu username (thành công và bị `409`), và đổi mục chọn quyền riêng tư khi máy chủ trả `500`.
- **Kết quả mong đợi** — `PUT /api/v1/auth/profile` lưu tên độc lập; `PUT /api/v1/auth/profile/username` cập nhật thẻ tóm tắt và khóa ô nhập kèm ngày đổi tiếp; lỗi `409` hiện dưới ô username; lỗi `500` ở quyền riêng tư trả lại giá trị cũ `everyone`.
- **Liên kết kiểm thử** — [Lưu tên](../../../frontend/src/features/auth/ProfilePage.test.tsx#L500) · [Lưu username](../../../frontend/src/features/auth/ProfilePage.test.tsx#L548) · [Trùng username 409](../../../frontend/src/features/auth/ProfilePage.test.tsx#L584) · [Lỗi lưu quyền riêng tư](../../../frontend/src/features/auth/ProfilePage.test.tsx#L602)

## Integration test

### AUTH-IT-01

- **UC liên quan** — [UC-AUTH-01](README.md#uc-auth-01--đăng-ký-và-xác-minh-tài-khoản).
- **Mục tiêu** — Đăng ký bằng email mới trả về `201`, tạo tài khoản vai trò `MEMBER`, cấp token và cho phép đăng nhập lại bằng tài khoản vừa tạo.
- **Điều kiện** — Backend chạy cùng cơ sở dữ liệu kiểm thử.
- **Dữ liệu** — Email mới duy nhất, mật khẩu `"register-password-1"`, tên `"Self Registered"`.
- **Các bước** — Gửi đăng ký qua API, gọi `GET /api/v1/auth/me` bằng token trả về, sau đó đăng nhập lại bằng email và mật khẩu vừa đăng ký.
- **Kết quả mong đợi** — Phản hồi `201 Created`, `accessToken` không rỗng, `me.role` là `MEMBER`, đăng nhập lại thành công.
- **Liên kết kiểm thử** — [registerNewEmailReturns201WithTokenAndTheAccountCanLogIn](../../../backend/boot/app/src/test/java/com/flowcortex/app/user/UserAuthEndpointsIT.java#L235)

### AUTH-IT-02

- **UC liên quan** — [UC-AUTH-02](README.md#uc-auth-02--đăng-nhập-tài-khoản).
- **Mục tiêu** — Đăng nhập sai mật khẩu trả `401 Unauthorized` với định dạng `application/problem+json`.
- **Điều kiện** — Tài khoản đã tồn tại trong cơ sở dữ liệu.
- **Dữ liệu** — Mật khẩu sai `"not-the-right-password"`.
- **Các bước** — Gửi yêu cầu đăng nhập với mật khẩu sai.
- **Kết quả mong đợi** — HTTP `401`, `Content-Type` là `application/problem+json`.
- **Liên kết kiểm thử** — [loginWrongPasswordReturns401ProblemDetail](../../../backend/boot/app/src/test/java/com/flowcortex/app/user/UserAuthEndpointsIT.java#L126)

### AUTH-IT-03

- **UC liên quan** — [UC-AUTH-04](README.md#uc-auth-04--quản-lý-phiên-và-hồ-sơ-cá-nhân).
- **Mục tiêu** — Gọi API bảo vệ lấy người dùng hiện tại khi chưa xác thực bị từ chối `401` dạng `application/problem+json`; cập nhật hồ sơ phản ánh lên cả `/me` và `/profile`.
- **Điều kiện** — Yêu cầu không mang token hoặc mang token hợp lệ của thành viên.
- **Dữ liệu** — Không có header `Authorization`; cập nhật tên hiển thị `"  New Display Name "` và họ/tên.
- **Các bước** — Gọi `GET /api/v1/auth/me` không có token; đăng nhập và gọi `PUT /api/v1/auth/profile` rồi đọc lại `/me` và `/profile`.
- **Kết quả mong đợi** — Yêu cầu ẩn danh trả `401 Problem Detail`; cập nhật hồ sơ trả `200`, giữ nguyên email và phản ánh tên mới.
- **Liên kết kiểm thử** — [unauthenticatedMeReturns401ProblemDetail](../../../backend/boot/app/src/test/java/com/flowcortex/app/user/UserAuthEndpointsIT.java#L202) · [updateProfileChangesOwnNamesMeAndProfileReflectThem](../../../backend/boot/app/src/test/java/com/flowcortex/app/user/UserAuthEndpointsIT.java#L211)

### AUTH-IT-04

- **UC liên quan** — [UC-AUTH-02](README.md#uc-auth-02--đăng-nhập-tài-khoản), [UC-AUTH-04](README.md#uc-auth-04--quản-lý-phiên-và-hồ-sơ-cá-nhân).
- **Mục tiêu** — Tài khoản chuyển sang `SUSPENDED` bị từ chối `403 Problem Detail` cả khi đăng nhập mới lẫn khi tiếp tục dùng JWT đã cấp trước đó.
- **Điều kiện** — Quản trị viên đình chỉ một tài khoản `MEMBER`.
- **Dữ liệu** — Tài khoản `MEMBER` có `status = SUSPENDED` và JWT đang còn hạn.
- **Các bước** — Thử đăng nhập bằng đúng mật khẩu và thử gọi `GET /api/v1/auth/me`, `PUT /api/v1/auth/profile` bằng token đã cấp trước khi đình chỉ.
- **Kết quả mong đợi** — Cả ba yêu cầu đều trả `403 Forbidden` dạng `application/problem+json`.
- **Liên kết kiểm thử** — [loginSuspendedUserCorrectPasswordReturns403AndNoTokenIsUsable](../../../backend/boot/app/src/test/java/com/flowcortex/app/user/UserAuthEndpointsIT.java#L143) · [suspendedUserWithStillValidTokenReturns403OnMe](../../../backend/boot/app/src/test/java/com/flowcortex/app/user/UserAuthEndpointsIT.java#L164) · [suspendedUserWithStillValidTokenReturns403OnProfileUpdate](../../../backend/boot/app/src/test/java/com/flowcortex/app/user/UserAuthEndpointsIT.java#L182)

## Nghiệm thu thủ công

### AUTH-AC-01

- **UC liên quan** — [UC-AUTH-01](README.md#uc-auth-01--đăng-ký-và-xác-minh-tài-khoản), [UC-AUTH-02](README.md#uc-auth-02--đăng-nhập-tài-khoản), [UC-AUTH-03](README.md#uc-auth-03--khôi-phục-mật-khẩu), [UC-AUTH-04](README.md#uc-auth-04--quản-lý-phiên-và-hồ-sơ-cá-nhân).
- **Trạng thái** — **Chưa tự động hóa (nghiệm thu thủ công cuối-đến-cuối).**
- **Mục tiêu** — Kiểm tra luồng đăng ký, mở liên kết xác minh email, đăng nhập 2FA, đổi ảnh đại diện/ảnh bìa bằng hộp thoại cắt ảnh và khôi phục mật khẩu trên môi trường có gửi email thật.
- **Điều kiện** — Môi trường bật email xác minh, cờ `passwordReset` và luồng 2FA TOTP.
- **Các bước** — Thực hiện trọn luồng đăng ký -> xác nhận email -> bật 2FA -> đăng nhập lại bằng mã TOTP -> tải và cắt ảnh đại diện -> đặt lại mật khẩu qua email.
- **Kết quả mong đợi** — Mọi bước hoàn tất không lỗi, ảnh mới hiển thị trên thẻ tóm tắt `/profile`, các phiên cũ bị đăng xuất sau khi đổi mật khẩu.
