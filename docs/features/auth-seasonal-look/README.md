# Giao diện đăng nhập theo mùa

Các trang công khai dùng chung khung đăng nhập của ứng dụng thành viên có ba giao diện dựng sẵn: `default`, `christmas` và `tet`. Giao diện mùa đổi hình nền, lời chúc (tiếng Việt và tiếng Anh) và trang trí quanh thẻ; biểu mẫu giữ nguyên. Trang trong ứng dụng và trang đăng nhập Admin không đổi. Giao diện mùa không nêu giá, phần trăm giảm, số credit hay hạn ưu đãi, và ẩn huy hiệu tặng credit cùng ba nhãn tính năng.

Quản trị viên đặt lịch ở trang Admin **Giao diện đăng nhập** (`/auth-look`). Xem cần quyền `platform.setting.view`, thay đổi cần `platform.setting.update`.

## UC-ALOOK-01 — Xem giao diện đang chạy

- **Tác nhân** — Khách chưa đăng nhập.
- **Điều kiện trước** — Mở một trang công khai dùng chung khung đăng nhập của ứng dụng thành viên.
- **Luồng chính** — Trang hiển thị biểu mẫu ngay và gửi `GET /api/v1/auth-look` (ẩn danh, `Cache-Control: no-store`), nhận `{look, endsAt}`, tải trước phần hình của giao diện rồi mới áp dụng. Câu trả lời được nhớ trên thiết bị để lần sau dùng ngay khi chưa hết hạn; câu trả lời của máy chủ vẫn quyết định.
- **Luồng thay thế** — Khi chưa có đợt nào đang hiệu lực (`starts_at <= now < ends_at`), máy chủ trả `default` và không tiết lộ đợt sắp tới.
- **Ngoại lệ** — Đọc lỗi, trả sai dạng, tên giao diện lạ, không tải được hình hoặc quá 3 giây: trang giữ giao diện đã nhớ còn hạn, nếu không thì dùng Mặc định, và không báo lỗi. Biểu mẫu dùng được ngay. Giao diện đã chốt không đổi cho đến lần tải trang sau.
- **Kết quả** — Khách nhìn thấy đúng giao diện theo mùa đang hoạt động (hoặc Mặc định) mà không bị gián đoạn thao tác đăng nhập.
- **Kiểm thử** — [ALOOK-T01](testing.md#alook-t01) · [ALOOK-T02](testing.md#alook-t02) · [ALOOK-T03](testing.md#alook-t03) · [ALOOK-T06](testing.md#alook-t06) · [ALOOK-T07](testing.md#alook-t07) · [ALOOK-T08](testing.md#alook-t08) · [ALOOK-AC-01](testing.md#alook-ac-01)

## UC-ALOOK-02 — Xem lịch, lịch sử và xem thử

- **Tác nhân** — Quản trị viên có quyền xem (`platform.setting.view`).
- **Điều kiện trước** — Đã đăng nhập ứng dụng quản trị và có quyền `platform.setting.view`.
- **Luồng chính** — Trang đọc `GET /api/v1/admin/auth-look` để hiển thị trạng thái đang chạy, đợt tiếp theo, ba thẻ giao diện, danh sách các đợt (đang chạy, sắp tới, 10 đợt kết thúc gần nhất) và lịch sử từ `GET /api/v1/admin/auth-look/history`. Nút «Xem thử» mở ảnh chụp trang đăng nhập cỡ máy tính và điện thoại kèm nhãn «Xem thử, khách chưa thấy».
- **Luồng thay thế** — Người chỉ có quyền `platform.setting.view` không nhìn thấy các điều khiển bật ngay, hẹn giờ, sửa hoặc xóa.
- **Ngoại lệ** — Không đọc được: trang báo lỗi và có «Thử lại», không tự nhận là Mặc định. Không có quyền xem: đường dẫn không tồn tại với vai trò đó và API trả `403`.
- **Kết quả** — Quản trị viên nắm rõ lịch giao diện mùa hiện hành, quá khứ và xem trước hình ảnh hiển thị.
- **Kiểm thử** — [ALOOK-T03](testing.md#alook-t03) · [ALOOK-T14](testing.md#alook-t14) · [ALOOK-AC-01](testing.md#alook-ac-01)

## UC-ALOOK-03 — Bật ngay hoặc hẹn giờ

- **Tác nhân** — Quản trị viên có quyền thay đổi (`platform.setting.update`).
- **Điều kiện trước** — Đang ở trang `/auth-look` với quyền `platform.setting.update`.
- **Luồng chính** — Hộp thoại điền sẵn giờ theo giờ Việt Nam (UTC+7: Giáng sinh đến 00:00 02/01/2027; Tết từ 00:00 25/01/2027 đến 00:00 13/02/2027; giờ đã qua để trống), đọc lại giờ bằng chữ và nêu câu tóm tắt trước khi lưu. Bấm Lưu gửi `POST /api/v1/admin/auth-look/periods`.
- **Luồng thay thế** — Bật ngay khi một giao diện khác đang chạy chỉ kết thúc đợt đó sau khi quản trị viên thấy cảnh báo và chủ động bấm Lưu (nhấn hoặc giữ `Enter` trong ô giờ không tự lưu). Gửi biểu mẫu hai lần liên tiếp chỉ tạo một yêu cầu.
- **Ngoại lệ** — Sai giờ: lỗi riêng ở đúng ô, không gửi yêu cầu và giữ dữ liệu đã nhập. Trùng đợt (`409 auth_look_overlap`, kể cả hai yêu cầu đồng thời): nêu giao diện và khoảng giờ của đợt kia. Mất kết nối hoặc máy chủ lỗi: hiện «Chưa xác nhận được đã lưu» và nút tải lại. Phiên hết hạn: sau khi đăng nhập lại, biểu mẫu mở lại với giờ đã chọn và ghi «Chưa lưu».
- **Kết quả** — Đợt mới được lưu trong `auth_look_period` cùng một dòng lịch sử `app_setting_change` và bản ghi kiểm toán.
- **Kiểm thử** — [ALOOK-T04](testing.md#alook-t04) · [ALOOK-T05](testing.md#alook-t05) · [ALOOK-T09](testing.md#alook-t09) · [ALOOK-T10](testing.md#alook-t10) · [ALOOK-T12](testing.md#alook-t12) · [ALOOK-T13](testing.md#alook-t13) · [ALOOK-T15](testing.md#alook-t15) · [ALOOK-T16](testing.md#alook-t16) · [ALOOK-T17](testing.md#alook-t17)

## UC-ALOOK-04 — Đổi giờ, về Mặc định ngay, xóa đợt

- **Tác nhân** — Quản trị viên có quyền thay đổi (`platform.setting.update`).
- **Điều kiện trước** — Đợt mục tiêu đang chạy hoặc chưa bắt đầu, có quyền `platform.setting.update`.
- **Luồng chính** — Đợt đang chạy hoặc sắp tới đổi được giờ kết thúc (`PUT /api/v1/admin/auth-look/periods/{id}`). Đợt đang chạy kết thúc ngay sau khi xác nhận (`POST /api/v1/admin/auth-look/periods/{id}/end`). Đợt chưa bắt đầu xóa được sau khi xác nhận (`DELETE /api/v1/admin/auth-look/periods/{id}`).
- **Luồng thay thế** — Hủy ở hộp xác nhận không gửi yêu cầu nào.
- **Ngoại lệ** — Người khác vừa đổi (`409 auth_look_stale`): hiện tên người sửa, giờ sửa, giá trị mới; phải bấm «Tải giá trị mới» rồi mới lưu được. Đợt không còn ở trạng thái cho phép hoặc không còn tồn tại: báo chưa lưu và tải lại.
- **Kết quả** — Đợt được cập nhật/kết thúc/xóa kèm dòng lịch sử tương ứng và bản ghi kiểm toán.
- **Kiểm thử** — [ALOOK-T11](testing.md#alook-t11)

## Quy tắc nghiệp vụ

- Đợt đang chạy là đợt thỏa `starts_at <= now < ends_at` theo giờ máy chủ; không có đợt nào thì là Mặc định. Không có công việc nền: kết quả được tính ở mỗi lần đọc.
- Giờ kết thúc bắt buộc, phải ở tương lai và sau giờ bắt đầu; giờ bắt đầu không được ở quá khứ.
- Hai đợt không chồng nhau, kể cả khi hai yêu cầu đến cùng lúc (ràng buộc `EXCLUDE USING gist` trên `auth_look_period`); đợt nối tiếp nhau tại biên được chấp nhận.
- Thay đổi dựa trên bản đọc cũ bị từ chối kèm người sửa, giờ sửa và giá trị hiện tại.
- Admin luôn nhập và hiển thị giờ Việt Nam (UTC+7), bất kể múi giờ trình duyệt.
- Mỗi đợt thay đổi ghi đúng một dòng lịch sử trong `app_setting_change` (khóa `auth.look.schedule`); mỗi thao tác ghi còn vào nhật ký kiểm toán.

## Sơ đồ use case

![Use case giao diện đăng nhập theo mùa](diagrams/images/use-case.svg)

Phân tách quyền giữa Khách, Quản trị viên có quyền xem và Quản trị viên có quyền thay đổi. [Nguồn PlantUML](diagrams/source/use-case.puml)

## Sơ đồ hoạt động

![Hoạt động giao diện đăng nhập theo mùa](diagrams/images/activity.svg)

Luồng kiểm tra hợp lệ, khóa chồng lấn khi ghi lịch và luồng tải giao diện dự phòng an toàn cho khách. [Nguồn PlantUML](diagrams/source/activity.puml)

## Sơ đồ tuần tự

![Tuần tự giao diện đăng nhập theo mùa](diagrams/images/sequence.svg)

Tương tác giữa giao diện quản trị, backend, PostgreSQL và ứng dụng thành viên khi quản lý đợt lịch và khi khách tải giao diện đang chạy. [Nguồn PlantUML](diagrams/source/sequence.puml)

## Sơ đồ lớp miền

Không áp dụng sơ đồ lớp miền riêng: nhóm chỉ lưu trữ một thực thể đơn lẻ là khoảng thời gian hiển thị (`auth_look_period` trong [ERD](../../ERD.md#giao-diện-đăng-nhập-theo-mùa-v20261224110)) cùng lịch sử dạng nhật ký dùng chung `app_setting_change`, không có đồ thị quan hệ giữa nhiều lớp miền.

## Kiểm thử

Danh mục 17 ca tự động (`ALOOK-T01` đến `ALOOK-T17`) và ca nghiệm thu thủ công (`ALOOK-AC-01`) nằm tại [testing.md](testing.md).
