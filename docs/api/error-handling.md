# Xử lý lỗi và giới hạn yêu cầu

Đọc mã HTTP trước, sau đó đọc nội dung khi có. [ProblemDetail](../../packages/api-client/src/problemDetail.ts) cho phép thiếu từng trường. unwrap ném ApiError cho phản hồi ngoài nhóm 2xx. Dùng status và code nếu có để chọn hành động, tránh phụ thuộc văn bản detail đã dịch.

Ví dụ rút gọn từ [SecurityFilterChainIT](../../backend/boot/app/src/test/java/com/flowcortex/app/security/SecurityFilterChainIT.java#L34) khi gọi GET /api/v1/health không có xác thực. Test kiểm tra loại nội dung và trường status, các trường khác được lược bỏ.

```http
HTTP/1.1 401 Unauthorized
Content-Type: application/problem+json

{"status":401}
```

| Kết quả | Cách xử lý của bên tích hợp |
|---|---|
| 400 | Nếu có errors, ánh xạ tên trường vào biểu mẫu. Giữ thông báo chung cho lỗi không gắn trường. |
| 401 | Dùng [quy trình làm mới](authentication.md). |
| 403, 404 | Kiểm tra quyền và chủ sở hữu. [Lượt chạy của người khác](../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/RunResumptionEndpointsIT.java#L185) có thể trả 404. |
| 409 | Đọc lại trạng thái trước khi thao tác lại. Ví dụ [trùng tên vai trò](../../backend/boot/app/src/test/java/com/flowcortex/app/user/AdminRolesEndpointsIT.java#L170). |
| 423, 429 | Nếu có, hiển thị lockedUntil cho khóa tài khoản hoặc retryAt cho thời điểm thử lại. Đọc Retry-After khi máy chủ cung cấp. |

Không lặp tự động thao tác ghi vì lỗi mạng. Đối chiếu trạng thái phía máy chủ hoặc cơ chế xử lý trùng của đúng endpoint trước khi gửi lại.
