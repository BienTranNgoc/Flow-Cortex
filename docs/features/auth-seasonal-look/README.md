# Giao diện đăng nhập theo mùa

Các trang công khai dùng chung khung đăng nhập của ứng dụng thành viên có ba giao diện dựng sẵn: `default`, `christmas` và `tet`. Giao diện mùa đổi hình nền, lời chúc (tiếng Việt và tiếng Anh) và trang trí quanh thẻ; biểu mẫu giữ nguyên. Trang trong ứng dụng và trang đăng nhập Admin không đổi. Giao diện mùa không nêu giá, phần trăm giảm, số credit hay hạn ưu đãi, và ẩn huy hiệu tặng credit cùng ba nhãn tính năng.

Quản trị viên đặt lịch ở trang Admin **Giao diện đăng nhập** (`/auth-look`). Xem cần quyền `platform.setting.view`, thay đổi cần `platform.setting.update`.

## Quy tắc

- Đợt đang chạy là đợt thỏa `starts_at <= now < ends_at` theo giờ máy chủ; không có đợt nào thì là Mặc định. Không có công việc nền: kết quả được tính ở mỗi lần đọc.
- Giờ kết thúc bắt buộc, phải ở tương lai và sau giờ bắt đầu; giờ bắt đầu không được ở quá khứ.
- Hai đợt không chồng nhau, kể cả khi hai yêu cầu đến cùng lúc. Bật ngay khi một giao diện khác đang chạy chỉ kết thúc đợt đó sau khi quản trị viên thấy cảnh báo và bấm Lưu.
- Thay đổi dựa trên bản đọc cũ bị từ chối, kèm người sửa, giờ sửa và giá trị hiện tại.
- Admin luôn nhập và hiển thị giờ Việt Nam (UTC+7), bất kể múi giờ trình duyệt.
- Mỗi đợt thay đổi ghi đúng một dòng lịch sử; mỗi thao tác ghi còn vào nhật ký kiểm toán.

## UC-ALOOK-01 — Khách thấy giao diện đang chạy

- **Tác nhân** — Khách chưa đăng nhập.
- **Luồng chính** — Trang gửi `GET /api/v1/auth-look` (ẩn danh, `Cache-Control: no-store`), nhận `{look, endsAt}`, tải phần hình của giao diện rồi mới áp dụng. Câu trả lời được nhớ trên thiết bị để lần sau dùng ngay khi chưa hết hạn; câu trả lời của máy chủ vẫn quyết định.
- **Luồng thay thế** — Đọc lỗi, trả sai dạng, tên giao diện lạ, không tải được hình hoặc quá 3 giây: trang giữ giao diện đã nhớ còn hạn, nếu không thì Mặc định, và không báo lỗi. Biểu mẫu dùng được ngay. Giao diện đã chốt không đổi cho đến lần tải trang sau.

## UC-ALOOK-02 — Quản trị viên xem và xem thử

- **Tác nhân** — Quản trị viên có quyền xem.
- **Luồng chính** — Trang đọc `GET /api/v1/admin/auth-look`: đang hiển thị, tiếp theo, ba thẻ giao diện, các đợt (đang chạy, sắp tới, 10 đợt kết thúc gần nhất) và lịch sử (`GET .../history`). «Xem thử» mở ảnh chụp trang đăng nhập cỡ máy tính và điện thoại, gắn nhãn «Xem thử, khách chưa thấy».
- **Luồng thay thế** — Không đọc được: trang báo lỗi và có «Thử lại», không tự nhận là Mặc định. Không có quyền xem: đường dẫn không tồn tại với vai trò đó và API trả `403`.

## UC-ALOOK-03 — Bật ngay hoặc hẹn giờ

- **Tác nhân** — Quản trị viên có quyền thay đổi.
- **Luồng chính** — Hộp thoại điền sẵn giờ (Giáng sinh đến 00:00 02/01/2027; Tết từ 00:00 25/01/2027 đến 00:00 13/02/2027; giờ đã qua để trống), đọc lại giờ bằng chữ và nêu câu tóm tắt trước khi lưu. Lưu gửi `POST /api/v1/admin/auth-look/periods`.
- **Luồng thay thế** — Sai giờ: lỗi riêng ở đúng ô, giữ dữ liệu đã nhập. Trùng đợt (`409 auth_look_overlap`): nêu giao diện và khoảng giờ của đợt kia. Mất kết nối hoặc máy chủ lỗi: «Chưa xác nhận được đã lưu» và nút tải lại. Phiên hết hạn: đăng nhập lại, biểu mẫu mở lại với giờ đã chọn và ghi «Chưa lưu».

## UC-ALOOK-04 — Đổi giờ, về Mặc định ngay, xóa đợt

- **Tác nhân** — Quản trị viên có quyền thay đổi.
- **Luồng chính** — Đợt đang chạy hoặc sắp tới đổi được giờ kết thúc (`PUT .../periods/{id}`). Đợt đang chạy kết thúc ngay sau khi xác nhận (`POST .../periods/{id}/end`). Đợt chưa bắt đầu xóa được sau khi xác nhận (`DELETE .../periods/{id}`).
- **Luồng thay thế** — Hủy ở hộp xác nhận không gửi gì. Người khác vừa đổi (`409 auth_look_stale`): hiện tên, giờ, giá trị mới; «Tải giá trị mới» rồi mới lưu được. Đợt không còn ở trạng thái cho phép hoặc không còn tồn tại: báo chưa lưu và tải lại.

## Sơ đồ

### Use case

![Use case giao diện đăng nhập theo mùa](diagrams/images/use-case.svg)

[Nguồn PlantUML](diagrams/source/use-case.puml)

### Hoạt động

![Hoạt động giao diện đăng nhập theo mùa](diagrams/images/activity.svg)

[Nguồn PlantUML](diagrams/source/activity.puml)

[Kiểm thử](testing.md)
