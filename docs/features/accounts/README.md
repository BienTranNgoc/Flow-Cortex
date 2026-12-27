# Tài khoản và xác thực

Khách có thể đăng ký, xác minh email, đăng nhập hoặc khôi phục mật khẩu theo cấu hình hệ thống. Thành viên đã xác thực có thể truy cập hồ sơ của mình. Quản trị viên đăng nhập qua giao diện admin và cần quyền tương ứng với thao tác.

- **UC-AUTH-01 — Đăng ký và xác minh.** Nhập thông tin tài khoản ở màn hình đăng ký. Backend kiểm tra dữ liệu (mật khẩu mới tối thiểu 8 ký tự, tối đa 72 byte UTF-8 và đủ 4 nhóm: chữ hoa `A–Z`, chữ thường `a–z`, chữ số `0–9`, dấu câu/ký hiệu Unicode `[\p{P}\p{S}]` — không tính khoảng trắng hay chữ có dấu/dấu kết hợp; áp dụng tương tự khi đặt mật khẩu lần đầu, đặt lại mật khẩu và quản trị viên tạo tài khoản) và tính duy nhất của email. Nếu luồng yêu cầu xác minh, mở liên kết trên màn hình xác nhận.
- **UC-AUTH-02 — Đăng nhập.** Gửi thông tin xác thực từ màn hình đăng nhập. Khi thành công, giao diện có thể gọi endpoint lấy người dùng hiện tại. Sai mật khẩu trả `401`, còn tài khoản bị đình chỉ trả `403`. Đăng nhập và xác nhận lại mật khẩu (`step-up`) giữ nguyên tương thích với mật khẩu cũ để không khóa tài khoản hiện hữu. Các màn Auth hiển thị lỗi trực tiếp tại trường kèm thông báo toast lỗi khi gửi thất bại. Giao diện admin có màn hình đăng nhập riêng.
- **UC-AUTH-03 — Khôi phục mật khẩu.** Khi backend bật khôi phục, giao diện cung cấp đường dẫn yêu cầu đặt lại. Người dùng mở liên kết nhận được để tới màn hình đặt mật khẩu mới.
- **UC-AUTH-04 — Phiên và hồ sơ.** Dùng phiên hợp lệ để truy cập hồ sơ và cập nhật thông tin cá nhân. API bảo vệ từ chối yêu cầu không có phiên hợp lệ.

```mermaid
flowchart TD
    Start["Nhập thông tin đăng ký"] --> Validate{"Backend chấp nhận dữ liệu?"}
    Validate -->|Không| ShowError["Hiển thị lỗi"]
    Validate -->|Có| Account["Tạo tài khoản"]
    Account --> Confirm{"Luồng yêu cầu xác minh email?"}
    Confirm -->|Có| Link["Mở liên kết xác nhận email"]
    Confirm -->|Không| Continue["Tiếp tục theo luồng tài khoản"]
    Link --> Continue
```

Đối chiếu [route giao diện](../../../frontend/src/App.tsx), [API](../../openapi.yaml), [ERD](../../ERD.md) và [ca kiểm thử](testing.md). Luồng hướng dẫn người dùng mới thuộc nhóm onboarding trong [mục lục](../../README.md).

## Hồ sơ cá nhân

Trang `/profile` đặt ảnh bìa, avatar, tên, email, vai trò, số dư Credit, username, trạng thái tài khoản và 2FA trong thẻ tóm tắt. Trên màn hình hẹp, thẻ tóm tắt nằm trước phần cài đặt. Trạng thái 2FA trong thẻ và phần cài đặt lấy từ cùng kết quả truy vấn. [Giao diện Hồ sơ](../../../frontend/src/features/auth/ProfilePage.tsx) · [Figma](https://www.figma.com/design/KUYFs1mIACGwzKSpspH9BN?node-id=4027-3)

Biểu mẫu lưu tên hiển thị, họ và tên cùng nhau. Username lưu riêng, còn các lựa chọn quyền riêng tư tự lưu. Đổi ảnh đại diện và ảnh bìa dùng hộp thoại chọn và cắt ảnh. Xác minh điện thoại phụ thuộc cờ tính năng, API token chỉ xuất hiện cho `ADMIN` khi được bật và nút yêu cầu xóa chỉ xuất hiện khi máy chủ bật tính năng. [Ca kiểm thử Hồ sơ](testing.md)

## Tương tác khi đăng nhập

```mermaid
sequenceDiagram
    actor U as Người dùng
    participant UI as Giao diện
    participant API as Backend
    U->>UI: Nhập email và mật khẩu
    UI->>API: Gửi yêu cầu đăng nhập
    alt Thông tin hợp lệ và tài khoản hoạt động
        API-->>UI: Trả token
        UI->>API: Lấy người dùng hiện tại với token
        API-->>UI: Trả thông tin tài khoản
    else Mật khẩu sai hoặc tài khoản bị đình chỉ
        API-->>UI: Trả lỗi 401 hoặc 403
        UI-->>U: Hiển thị phản hồi đăng nhập
    end
```
