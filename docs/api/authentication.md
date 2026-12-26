# Xác thực HTTP và vòng đời phiên

[AuthController](../../backend/modules/user/src/main/java/com/flowcortex/user/web/AuthController.java) xử lý đăng nhập. Khi cần xác minh bước hai, máy chủ gắn cookie thử thách và trình duyệt tiếp tục qua POST /api/v1/auth/login/totp. Khi có phiên, client dùng access token trong Authorization với dạng Bearer và gửi cookie làm mới trong phạm vi dành cho auth.

| Cookie | Đường dẫn | Thuộc tính trong [RefreshCookieSupport](../../backend/modules/user/src/main/java/com/flowcortex/user/web/RefreshCookieSupport.java#L114) |
|---|---|---|
| Thử thách TOTP | /api/v1/auth/login/totp | HttpOnly, Secure, SameSite Strict |
| Làm mới | /api/v1/auth | HttpOnly, Secure, SameSite Lax |

## Khi nhận 401

[customFetch](../../packages/api-client/src/customFetch.ts#L9) loại login, login/totp, register, refresh và logout khỏi cơ chế phát lại. Với các đường còn lại, client dùng token đã thay mới hoặc chờ một lượt refresh chung. Chỉ phát lại một lần nếu vẫn đúng tài khoản. [session.ts](../../packages/api-client/src/session.ts) quản lý quá trình làm mới và khởi tạo phiên.

- [Các yêu cầu đồng thời](../../packages/api-client/src/customFetch.test.ts#L58) chia sẻ lần làm mới. [Làm mới thất bại](../../packages/api-client/src/customFetch.test.ts#L92) trả lỗi 401 cho bên gọi.
- [Dùng lại refresh token đã xoay](../../backend/modules/user/src/test/java/com/flowcortex/user/application/JwtRefreshTokenServiceTest.java#L169) khiến cả họ token bị thu hồi. Không tự thêm vòng lặp refresh trong từng màn hình.
- [SSE](../ARCHITECTURE.md#cơ-chế-thực-thi-workflow) có cơ chế nối lại riêng. Tra [phân quyền](../features/access-management/README.md) nếu đã xác thực nhưng vẫn bị từ chối.
