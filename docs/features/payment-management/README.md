# Rà soát thanh toán

Nhóm chức năng quản trị theo dõi các khoản thanh toán hệ thống không tự tất toán ([`/payment-reviews`](../../../admin/src/app/shell/nav.ts#L139)) và quản lý cấu hình thanh toán, lịch sử thay đổi cùng thuế suất VAT ([`/payment-settings`](../../../admin/src/app/shell/nav.ts#L133)).

## UC-PAY-01 — Xem danh sách khoản thanh toán cần rà soát

- **Tác nhân** — Quản trị viên có quyền `payment.review.view` (cần thêm `user.account.view` để mở liên kết sang ví credit của thành viên).
- **Điều kiện trước** — Quản trị viên đã đăng nhập vào trang quản trị và có quyền `payment.review.view`.
- **Luồng chính** — Quản trị viên mở `/payment-reviews`. Giao diện gọi [`GET /api/v1/admin/payment-reviews`](../../openapi.yaml#L16689) (phân trang `page`, `size=25`), hiển thị mới nhất trước các khoản hệ thống không tự cộng credit hoặc không tự áp dụng gói (ví dụ thanh toán sau khi đơn đóng `paid_after_close`, hoàn tiền một phần, hoàn tiền đến trước thanh toán, gói không thể áp dụng `plan_not_applicable`). Mỗi hàng nêu thời điểm theo giờ Việt Nam, lý do, mô tả, mã đơn `orderRef`, số tiền dự kiến và số tiền nhà cung cấp báo (`statedAmountVnd` nếu khác), trạng thái và liên kết mở ví `/credits/{userId}` để đối chiếu.
- **Luồng thay thế** — Khi chưa có khoản nào chờ rà soát, màn hình hiển thị trạng thái trống. Khi quản trị viên không có quyền `user.account.view`, cột thành viên hiển thị mã `userId` dạng văn bản thay vì liên kết mở ví.
- **Ngoại lệ** — Thiếu quyền `payment.review.view` thì mục menu bị ẩn và API trả `403` (màn hình báo không có quyền, không hiển thị nút thử lại). Lỗi máy chủ `500` hiển thị thông báo lỗi và nút **Thử lại** để gọi lại danh sách.
- **Kết quả** — Quản trị viên nắm rõ nguyên nhân và chênh lệch số tiền để tự đối chiếu bên ví credit; việc đọc danh sách hoặc mở ví không tự động cộng credit hay xác nhận giao dịch.
- **Kiểm thử liên quan** — [PAY-CT-01](testing.md#pay-ct-01), [PAY-CT-02](testing.md#pay-ct-02), [PAY-AC-01](testing.md#pay-ac-01).

## UC-PAY-02 — Xem và cập nhật cấu hình thanh toán

- **Tác nhân** — Quản trị viên có quyền `payment.setting.view` (đọc cấu hình và lịch sử) và `payment.setting.update` (cập nhật giá trị).
- **Điều kiện trước** — Quản trị viên đã đăng nhập và mở `/payment-settings`.
- **Luồng chính** — Giao diện gọi [`GET /api/v1/admin/payment-settings`](../../openapi.yaml#L16627) và nhóm các khóa theo `group` (`ENUM`, `INTEGER`, `SWITCH`), kèm nguồn áp dụng (`STORED`, `CONFIGURED`, `DEFAULT`, `VETOED`, `DEGRADED`) và nhãn cảnh báo nếu là khóa nguy hiểm (`dangerous`). Khi người dùng có quyền `payment.setting.update` thay đổi giá trị hợp lệ và bấm **Lưu**, giao diện gọi [`PUT /api/v1/admin/payment-settings/{key}`](../../openapi.yaml#L2097). Với khóa đánh dấu `dangerous`, giao diện mở hộp thoại nhập lý do (`ReasonDialog`) trước khi gửi. Ở tab **Lịch sử**, giao diện gọi [`GET /api/v1/admin/payment-settings/history`](../../openapi.yaml#L16641) và cho phép lọc theo từng khóa cấu hình.
- **Luồng thay thế** — Người dùng chỉ có `payment.setting.view` thấy toàn bộ các điều khiển ở chế độ chỉ đọc và không thấy nút **Lưu**. Bấm hủy ở hộp thoại lý do sẽ hoàn tác giá trị nháp về giá trị đang hiệu lực và trả focus về ô điều khiển.
- **Ngoại lệ** — Giá trị `ENUM` không nằm trong `options`, `SWITCH` khác `true`/`false`, hoặc `INTEGER` để trống, không nguyên hoặc ngoài khoảng `[min, max]` bị chặn lưu tại chỗ kèm gợi ý lỗi. API trả `400` khi dữ liệu hoặc lý do không hợp lệ, `403` khi thiếu `payment.setting.update`, `404` khi khóa không tồn tại; khi lưu lỗi, ô nhập hoàn tác về giá trị hiện hành.
- **Kết quả** — Cấu hình thanh toán được lưu với dấu vết người sửa, giá trị cũ/mới và lý do trong lịch sử cấu hình.
- **Kiểm thử liên quan** — [PAY-UT-01](testing.md#pay-ut-01), [PAY-AC-01](testing.md#pay-ac-01).

## UC-PAY-03 — Xem và công bố thuế suất VAT

- **Tác nhân** — Quản trị viên có quyền `payment.setting.view` (xem) và `payment.setting.update` (công bố mức mới).
- **Điều kiện trước** — Quản trị viên mở tab **VAT** (`?tab=vat`) tại `/payment-settings`.
- **Luồng chính** — Giao diện hiển thị thuế suất VAT đang có hiệu lực theo ngày lịch Việt Nam (`Asia/Ho_Chi_Minh`) dựa trên khoảng nửa mở `[validFrom, validTo)` và bảng dòng thời gian sắp xếp mới nhất trước. Quản trị viên có quyền `payment.setting.update` mở hộp thoại đặt thuế suất mới, nhập phần trăm (chuyển đổi sang basis points `0..10000`, tối đa 2 chữ số thập phân) kèm ghi chú nguồn tùy chọn và xác nhận công bố.
- **Luồng thay thế** — Khi chưa có mức VAT phủ ngày hiện tại, giao diện hiển thị trạng thái chưa thiết lập. Quản trị viên chỉ có quyền xem chỉ thấy thông tin hiện hành và bảng lịch sử ở chế độ chỉ đọc.
- **Ngoại lệ** — Tỉ lệ âm, lớn hơn 100%, sai định dạng hoặc quá 2 chữ số thập phân bị từ chối. API trả `400` cho `rateBps` không hợp lệ, `403` khi thiếu quyền và `409` khi xung đột mốc hiệu lực.
- **Kết quả** — Thuế suất VAT mới có hiệu lực từ ngày hiện tại theo giờ Việt Nam và được ghi vào dòng thời gian thuế suất.
- **Kiểm thử liên quan** — [PAY-UT-02](testing.md#pay-ut-02), [PAY-AC-01](testing.md#pay-ac-01).

## Quy tắc nghiệp vụ và phân quyền

- Quyền rà soát và cấu hình tách biệt hoàn toàn: `payment.review.view` mở `/payment-reviews`, `payment.setting.view` mở `/payment-settings`, `payment.setting.update` cho phép lưu cấu hình và công bố VAT, và `user.account.view` quyết định việc hiển thị liên kết sang ví `/credits/{userId}`.
- Rà soát thanh toán là màn hình chỉ đọc; mọi điều chỉnh số dư nếu cần được thực hiện tách biệt tại [Sổ credit và điều chỉnh credit](../credits/README.md) để bảo đảm xác nhận mật khẩu và dấu vết kiểm toán.
- Mọi giá trị `dangerous: true` trong cấu hình thanh toán bắt buộc có lý do thay đổi trước khi gửi lên backend.

## Sơ đồ use case

![Use case rà soát và cấu hình thanh toán](diagrams/images/use-case.svg)

[Nguồn PlantUML](diagrams/source/use-case.puml)

## Sơ đồ hoạt động

![Hoạt động rà soát và cập nhật cấu hình thanh toán](diagrams/images/activity.svg)

[Nguồn PlantUML](diagrams/source/activity.puml)

## Sơ đồ tuần tự

![Tuần tự rà soát và cấu hình thanh toán](diagrams/images/sequence.svg)

[Nguồn PlantUML](diagrams/source/sequence.puml)

## Sơ đồ lớp miền

Không áp dụng sơ đồ lớp miền riêng cho nhóm `payment-management`. Nhóm này là tập màn hình quản trị vận hành đọc hàng chờ rà soát từ các giao dịch của miền thanh toán ([Nạp credit](../credit-topup/README.md), [Bảng giá gói tháng](../plan-catalogue/README.md)) cùng danh sách khóa cấu hình độc lập (`PaymentSettingView`, lịch sử thay đổi và bảng mốc thuế suất VAT), không chứa mạng lưới quan hệ lớp miền đa thực thể cần mô hình hóa riêng.

## Kiểm thử

Danh mục chi tiết từng ca kiểm thử Unit, Component và Nghiệm thu thủ công nằm tại [testing.md](testing.md):

- **Unit test (admin):** [PAY-UT-01](testing.md#pay-ut-01), [PAY-UT-02](testing.md#pay-ut-02) trong [`paymentSettingRow.test.ts`](../../../admin/src/features/paymentSettings/paymentSettingRow.test.ts) và [`vatRates.test.ts`](../../../admin/src/features/paymentSettings/vatRates.test.ts).
- **Component test (admin):** [PAY-CT-01](testing.md#pay-ct-01), [PAY-CT-02](testing.md#pay-ct-02) trong [`PaymentReviewsPage.test.tsx`](../../../admin/src/features/paymentReviews/PaymentReviewsPage.test.tsx).
- **Nghiệm thu thủ công:** [PAY-AC-01](testing.md#pay-ac-01).
