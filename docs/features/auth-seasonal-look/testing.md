# Kiểm thử giao diện đăng nhập theo mùa

Danh mục ca kiểm thử tự động và thủ công cho [Giao diện đăng nhập theo mùa](README.md). Các ca tự động chạy trong CI của pull request; xem [hướng dẫn kiểm thử](../../TESTING.md).

## Unit test

### ALOOK-T01

- **UC liên quan** — [UC-ALOOK-01](README.md#uc-alook-01--xem-giao-diện-đang-chạy).
- **Mục tiêu** — Xác nhận đợt chỉ chạy trong khoảng nửa mở `[starts_at, ends_at)` theo giờ máy chủ.
- **Điều kiện** — Dịch vụ tính giao diện hiện hành chạy với mốc đồng hồ cố định.
- **Dữ liệu** — Một đợt đã lên lịch với `starts_at` và `ends_at`.
- **Các bước** — Đọc giao diện trước `starts_at`, tại `starts_at`, trong khoảng chạy và đúng tại `ends_at`.
- **Kết quả mong đợi** — Chỉ trả giao diện mùa từ đúng `starts_at` tới ngay trước `ends_at`; tại `ends_at` trở về Mặc định.
- **Liên kết kiểm thử** — [AuthLookServiceTest](../../../backend/modules/settings/src/test/java/com/flowcortex/settings/application/AuthLookServiceTest.java#L59)

### ALOOK-T02

- **UC liên quan** — [UC-ALOOK-01](README.md#uc-alook-01--xem-giao-diện-đang-chạy).
- **Mục tiêu** — Đọc ẩn danh `GET /api/v1/auth-look` chỉ trả tên giao diện và giờ kết thúc kèm header `Cache-Control: no-store`.
- **Điều kiện** — Gọi web slice controller không mang thông tin xác thực.
- **Dữ liệu** — Trạng thái giao diện đang chạy từ service giả lập.
- **Các bước** — Gửi `GET /api/v1/auth-look`.
- **Kết quả mong đợi** — Phản hồi chỉ chứa `{look, endsAt}` và header `Cache-Control: no-store`.
- **Liên kết kiểm thử** — [AuthLookControllerTest](../../../backend/modules/settings/src/test/java/com/flowcortex/settings/web/AuthLookControllerTest.java#L49)

### ALOOK-T04

- **UC liên quan** — [UC-ALOOK-03](README.md#uc-alook-03--bật-ngay-hoặc-hẹn-giờ).
- **Mục tiêu** — Từ chối hai đợt chồng khoảng thời gian nhưng chấp nhận hai đợt nối tiếp (`ends_at` đợt trước bằng `starts_at` đợt sau).
- **Điều kiện** — Đã có một đợt tồn tại trong kho lưu trữ.
- **Dữ liệu** — Đợt mới chồng lấn và đợt mới nối tiếp sát biên.
- **Các bước** — Tạo đợt chồng lấn rồi tạo đợt nối tiếp.
- **Kết quả mong đợi** — Đợt chồng lấn bị từ chối; đợt nối tiếp được chấp nhận.
- **Liên kết kiểm thử** — [AuthLookServiceTest](../../../backend/modules/settings/src/test/java/com/flowcortex/settings/application/AuthLookServiceTest.java#L101)

### ALOOK-T15

- **UC liên quan** — [UC-ALOOK-03](README.md#uc-alook-03--bật-ngay-hoặc-hẹn-giờ).
- **Mục tiêu** — Giờ quản trị viên nhập luôn được hiểu là giờ Việt Nam (UTC+7) bất kể múi giờ trình duyệt.
- **Điều kiện** — Trình duyệt giả lập ở múi giờ Tokyo (UTC+9).
- **Dữ liệu** — Chuỗi ngày giờ nhập trong biểu mẫu lịch giao diện.
- **Các bước** — Quy đổi giá trị lịch sang mốc thời gian ISO/UTC.
- **Kết quả mong đợi** — Mốc UTC thu được tính đúng theo UTC+7, không bị lệch theo múi giờ Tokyo.
- **Liên kết kiểm thử** — [schedule.test](../../../admin/src/features/authLook/schedule.test.ts#L20)

## Component test

### ALOOK-T06

- **UC liên quan** — [UC-ALOOK-01](README.md#uc-alook-01--xem-giao-diện-đang-chạy).
- **Mục tiêu** — Khi đọc API lỗi hoặc quá thời gian chờ 3 giây, giữ giao diện đã nhớ còn hạn hoặc dùng Mặc định mà không báo lỗi.
- **Điều kiện** — Hook `useAuthLook` gọi `GET /api/v1/auth-look`.
- **Dữ liệu** — Phản hồi lỗi hoặc vượt quá 3 giây.
- **Các bước** — Khởi chạy hook với API thất bại/chậm.
- **Kết quả mong đợi** — Giữ trạng thái an toàn và không hiển thị lỗi cho khách.
- **Liên kết kiểm thử** — [useAuthLook.test](../../../frontend/src/features/auth/useAuthLook.test.tsx#L76)

### ALOOK-T07

- **UC liên quan** — [UC-ALOOK-01](README.md#uc-alook-01--xem-giao-diện-đang-chạy).
- **Mục tiêu** — Nếu không tải được tài nguyên hình của giao diện mùa thì dự phòng về Mặc định.
- **Điều kiện** — API trả giao diện mùa hợp lệ nhưng tải trước hình thất bại.
- **Dữ liệu** — Giao diện `christmas` hoặc `tet` với sự kiện lỗi tải ảnh.
- **Các bước** — Giả lập lỗi tải hình trong `useAuthLook`.
- **Kết quả mong đợi** — Giao diện giữ ở `default`.
- **Liên kết kiểm thử** — [useAuthLook.test](../../../frontend/src/features/auth/useAuthLook.test.tsx#L89)

### ALOOK-T08

- **UC liên quan** — [UC-ALOOK-01](README.md#uc-alook-01--xem-giao-diện-đang-chạy).
- **Mục tiêu** — Giao diện mùa hiển thị lời chúc và không hiển thị nội dung ưu đãi/credit.
- **Điều kiện** — Render khung đăng nhập với giao diện mùa.
- **Dữ liệu** — Giao diện `christmas` và `tet`.
- **Các bước** — Kiểm tra nội dung văn bản và huy hiệu trên khung đăng nhập.
- **Kết quả mong đợi** — Có lời chúc mùa và ẩn huy hiệu tặng credit/ưu đãi.
- **Liên kết kiểm thử** — [seasonalLook.test](../../../frontend/src/features/auth/looks/seasonalLook.test.tsx#L39)

### ALOOK-T09

- **UC liên quan** — [UC-ALOOK-03](README.md#uc-alook-03--bật-ngay-hoặc-hẹn-giờ).
- **Mục tiêu** — Bật ngay đè lên đợt đang chạy chỉ thực hiện sau khi hiện cảnh báo và quản trị viên bấm Lưu.
- **Điều kiện** — Đang có một đợt giao diện mùa đang chạy trên `/auth-look`.
- **Dữ liệu** — Chọn bật ngay giao diện khác.
- **Các bước** — Mở hộp thoại bật ngay, kiểm tra cảnh báo và xác nhận Lưu.
- **Kết quả mong đợi** — Hiển thị cảnh báo kết thúc đợt cũ trước khi gửi yêu cầu lưu.
- **Liên kết kiểm thử** — [AuthLookPage.test](../../../admin/src/features/authLook/AuthLookPage.test.tsx#L153)

### ALOOK-T10

- **UC liên quan** — [UC-ALOOK-03](README.md#uc-alook-03--bật-ngay-hoặc-hẹn-giờ).
- **Mục tiêu** — Khi giờ nhập sai quy tắc, hiển thị lỗi ở đúng ô, không gửi yêu cầu và giữ dữ liệu đã nhập.
- **Điều kiện** — Mở hộp thoại hẹn giờ trên `/auth-look`.
- **Dữ liệu** — Giờ kết thúc không hợp lệ.
- **Các bước** — Nhập giờ sai và bấm Lưu.
- **Kết quả mong đợi** — Hiện lỗi tại ô tương ứng, không gọi API và giữ giá trị người dùng đã nhập.
- **Liên kết kiểm thử** — [AuthLookPage.test](../../../admin/src/features/authLook/AuthLookPage.test.tsx#L205)

### ALOOK-T11

- **UC liên quan** — [UC-ALOOK-04](README.md#uc-alook-04--đổi-giờ-về-mặc-định-ngay-xóa-đợt).
- **Mục tiêu** — Khi gửi dựa trên bản đọc cũ (`409 auth_look_stale`), hiển thị tên người sửa, giờ sửa và giá trị mới.
- **Điều kiện** — Đợt đã bị người khác cập nhật trước khi lưu.
- **Dữ liệu** — Phản hồi `409 auth_look_stale`.
- **Các bước** — Lưu thay đổi trên bản đọc cũ.
- **Kết quả mong đợi** — Hiển thị thông tin người sửa, giờ sửa, giá trị mới và yêu cầu tải giá trị mới.
- **Liên kết kiểm thử** — [AuthLookPage.test](../../../admin/src/features/authLook/AuthLookPage.test.tsx#L235)

### ALOOK-T12

- **UC liên quan** — [UC-ALOOK-03](README.md#uc-alook-03--bật-ngay-hoặc-hẹn-giờ).
- **Mục tiêu** — Khi mất kết nối hoặc máy chủ lỗi, không báo đã lưu mà hiện thông báo chưa xác nhận được và nút tải lại.
- **Điều kiện** — Yêu cầu lưu gặp lỗi mạng hoặc lỗi máy chủ.
- **Dữ liệu** — Phản hồi lỗi khi gọi `POST /api/v1/admin/auth-look/periods`.
- **Các bước** — Gửi biểu mẫu lưu khi kết nối lỗi.
- **Kết quả mong đợi** — Hiển thị cảnh báo chưa xác nhận được đã lưu kèm nút tải lại.
- **Liên kết kiểm thử** — [AuthLookPage.test](../../../admin/src/features/authLook/AuthLookPage.test.tsx#L261)

### ALOOK-T13

- **UC liên quan** — [UC-ALOOK-03](README.md#uc-alook-03--bật-ngay-hoặc-hẹn-giờ).
- **Mục tiêu** — Khi phiên hết hạn trong lúc lưu, giữ giờ đã chọn để khôi phục biểu mẫu sau khi đăng nhập lại.
- **Điều kiện** — Phiên quản trị hết hạn (`401`) khi bấm Lưu.
- **Dữ liệu** — Giờ bắt đầu và giờ kết thúc đã chọn trong biểu mẫu.
- **Các bước** — Bấm Lưu khi máy chủ trả phiên hết hạn.
- **Kết quả mong đợi** — Giữ lại giờ đã chọn và đánh dấu chưa lưu.
- **Liên kết kiểm thử** — [AuthLookPage.test](../../../admin/src/features/authLook/AuthLookPage.test.tsx#L276)

### ALOOK-T14

- **UC liên quan** — [UC-ALOOK-02](README.md#uc-alook-02--xem-lịch-lịch-sử-và-xem-thử).
- **Mục tiêu** — Người chỉ có quyền `platform.setting.view` không nhìn thấy các điều khiển thay đổi.
- **Điều kiện** — Đăng nhập bằng tài khoản chỉ có `platform.setting.view`.
- **Dữ liệu** — Dữ liệu lịch trả từ `GET /api/v1/admin/auth-look`.
- **Các bước** — Mở `/auth-look`.
- **Kết quả mong đợi** — Hiển thị lịch, lịch sử và nút xem thử; ẩn toàn bộ nút bật ngay, hẹn giờ, sửa và xóa.
- **Liên kết kiểm thử** — [AuthLookPage.test](../../../admin/src/features/authLook/AuthLookPage.test.tsx#L120)

### ALOOK-T16

- **UC liên quan** — [UC-ALOOK-03](README.md#uc-alook-03--bật-ngay-hoặc-hẹn-giờ).
- **Mục tiêu** — Nhấn hoặc giữ phím `Enter` trong ô giờ không tự lưu khi thao tác sẽ kết thúc một đợt đang chạy.
- **Điều kiện** — Đang mở hộp thoại bật ngay đè lên một đợt đang chạy.
- **Dữ liệu** — Phím `Enter` nhấn trong ô giờ.
- **Các bước** — Nhấn `Enter` trong ô giờ trước khi bấm nút Lưu có chủ đích.
- **Kết quả mong đợi** — Không gửi yêu cầu lưu.
- **Liên kết kiểm thử** — [AuthLookPage.test](../../../admin/src/features/authLook/AuthLookPage.test.tsx#L175)

### ALOOK-T17

- **UC liên quan** — [UC-ALOOK-03](README.md#uc-alook-03--bật-ngay-hoặc-hẹn-giờ).
- **Mục tiêu** — Gửi biểu mẫu hai lần liên tiếp chỉ phát sinh một yêu cầu ghi duy nhất.
- **Điều kiện** — Biểu mẫu hợp lệ đang chờ phản hồi từ lần gửi đầu.
- **Dữ liệu** — Hai thao tác submit liên tiếp.
- **Các bước** — Kích hoạt gửi biểu mẫu hai lần nhanh.
- **Kết quả mong đợi** — Chỉ một yêu cầu ghi được gửi đi.
- **Liên kết kiểm thử** — [AuthLookPage.test](../../../admin/src/features/authLook/AuthLookPage.test.tsx#L189)

## Integration test

### ALOOK-T03

- **UC liên quan** — [UC-ALOOK-01](README.md#uc-alook-01--xem-giao-diện-đang-chạy), [UC-ALOOK-02](README.md#uc-alook-02--xem-lịch-lịch-sử-và-xem-thử).
- **Mục tiêu** — Endpoint công khai không tiết lộ đợt sắp tới; endpoint quản trị yêu cầu token hợp lệ và đúng quyền.
- **Điều kiện** — Backend tích hợp có đợt tương lai và tài khoản có/không có quyền `platform.setting.view`.
- **Dữ liệu** — Yêu cầu ẩn danh tới `/api/v1/auth-look` và yêu cầu tới `/api/v1/admin/auth-look`.
- **Các bước** — Gọi cả hai endpoint với các mức xác thực và quyền khác nhau.
- **Kết quả mong đợi** — Khách chỉ thấy `default` khi chưa tới giờ đợt tương lai; endpoint admin trả `401`/`403` khi thiếu token hoặc quyền.
- **Liên kết kiểm thử** — [AuthLookEndpointsIT](../../../backend/boot/app/src/test/java/com/flowcortex/app/settings/AuthLookEndpointsIT.java#L84)

### ALOOK-T05

- **UC liên quan** — [UC-ALOOK-03](README.md#uc-alook-03--bật-ngay-hoặc-hẹn-giờ).
- **Mục tiêu** — Khi hai yêu cầu lưu đợt chồng lấn đến đồng thời, ràng buộc loại trừ ở PostgreSQL đảm bảo đúng một lần thành công và một lần bị từ chối.
- **Điều kiện** — PostgreSQL có ràng buộc `auth_look_period_no_overlap`.
- **Dữ liệu** — Hai luồng cùng ghi khoảng thời gian giao nhau.
- **Các bước** — Chạy đồng thời hai lệnh chèn đợt chồng nhau.
- **Kết quả mong đợi** — Một yêu cầu thắng, yêu cầu còn lại nhận lỗi xung đột.
- **Liên kết kiểm thử** — [AuthLookStoreIT](../../../backend/boot/app/src/test/java/com/flowcortex/app/settings/AuthLookStoreIT.java#L60)

## Nghiệm thu thủ công

### ALOOK-AC-01

- **UC liên quan** — [UC-ALOOK-01](README.md#uc-alook-01--xem-giao-diện-đang-chạy), [UC-ALOOK-02](README.md#uc-alook-02--xem-lịch-lịch-sử-và-xem-thử).
- **Trạng thái** — **Chưa tự động hóa (chờ tự động hóa đo hình học trình duyệt).**
- **Mục tiêu** — Xác nhận hình học thẻ đăng nhập giống nhau ở cả ba giao diện (`default`, `christmas`, `tet`) trên các cỡ cửa sổ máy tính và điện thoại, và ảnh xem thử khớp với hình mùa hiện tại.
- **Điều kiện** — Môi trường chạy frontend và script chụp ảnh [capture.mjs](../../../admin/src/features/authLook/previews/capture.mjs).
- **Các bước** — Đo vị trí và kích thước thẻ đăng nhập ở 3 giao diện trên trình duyệt, đồng thời đối chiếu ảnh xem thử trên `/auth-look`.
- **Kết quả mong đợi** — Kích thước/vị trí thẻ biểu mẫu không dịch chuyển giữa ba giao diện; ảnh xem thử khớp hình thực tế.
