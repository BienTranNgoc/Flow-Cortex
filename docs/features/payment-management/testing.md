# Kiểm thử rà soát và cấu hình thanh toán

Danh mục ca tiêu biểu cho [UC-PAY-01](README.md#uc-pay-01--xem-danh-sách-khoản-thanh-toán-cần-rà-soát), [UC-PAY-02](README.md#uc-pay-02--xem-và-cập-nhật-cấu-hình-thanh-toán) và [UC-PAY-03](README.md#uc-pay-03--xem-và-công-bố-thuế-suất-vat).

## Unit test

### PAY-UT-01

- **Use case:** UC-PAY-02
- **Mục tiêu:** Kiểm tra chế độ chỉ đọc/sửa theo quyền `payment.setting.update`, quy tắc kiểm tra dữ liệu đầu vào cho 3 kiểu (`ENUM`, `INTEGER`, `SWITCH`), yêu cầu lý do cho khóa `dangerous` và chuyển đổi kiểu giá trị gửi lên server.
- **Điều kiện & dữ liệu:** Các cấu hình mẫu `payment.region_gate.mode` (`ENUM`, `dangerous: true`), `payment.test.limit` (`INTEGER`, `1..100`), `payment.test.flag` (`SWITCH`).
- **Bước:** Gọi lần lượt `rowMode`, `draftError`, `needsReason`, `draftOf` và `requestValue` với các đầu vào hợp lệ và biên lỗi.
- **Kết quả mong đợi:** Chỉ trả `editable` khi có quyền sửa; chỉ chấp nhận đúng giá trị trong `options`, số nguyên trong `[min, max]`, `true`/`false` cho công tắc; chỉ yêu cầu lý do khi `dangerous: true`; ép đúng kiểu string/number/boolean khi gửi API.
- **Bằng chứng:** [Quyền sửa](../../../admin/src/features/paymentSettings/paymentSettingRow.test.ts#L39) · [Kiểm tra ENUM](../../../admin/src/features/paymentSettings/paymentSettingRow.test.ts#L46) · [Kiểm tra INTEGER và khoảng giá trị](../../../admin/src/features/paymentSettings/paymentSettingRow.test.ts#L53) · [Số nguyên rỗng](../../../admin/src/features/paymentSettings/paymentSettingRow.test.ts#L64) · [Số âm hợp lệ](../../../admin/src/features/paymentSettings/paymentSettingRow.test.ts#L69) · [Kiểm tra SWITCH](../../../admin/src/features/paymentSettings/paymentSettingRow.test.ts#L75) · [Yêu cầu lý do](../../../admin/src/features/paymentSettings/paymentSettingRow.test.ts#L82) · [Chuyển đổi giá trị gửi](../../../admin/src/features/paymentSettings/paymentSettingRow.test.ts#L89).

### PAY-UT-02

- **Use case:** UC-PAY-03
- **Mục tiêu:** Kiểm tra chuyển đổi phần trăm VAT sang basis points (`percentToBps`) và ngược lại (`bpsToPercent`), chọn thuế suất hiệu lực theo khoảng nửa mở `[validFrom, validTo)` và xác định ngày hiện tại theo giờ Việt Nam (`vatToday`).
- **Điều kiện & dữ liệu:** Các chuỗi phần trăm hợp lệ (`8`, `10.00`, `8,5`, `0`, `100`) và không hợp lệ (`8.555`, `-1`, `100.01`, `abc`); mảng 2 mốc VAT nối tiếp ngày `2026-07-01`; mốc UTC `2026-12-31T17:00:00Z`.
- **Bước:** Gọi `percentToBps`, `bpsToPercent`, `currentRateOf` và `vatToday`.
- **Kết quả mong đợi:** Đổi chính xác sang basis points và từ chối chuỗi sai; mốc `2026-07-01` chọn bản ghi mới; `17:00:00Z` đổi sang ngày kế tiếp `2027-01-01` theo múi giờ Việt Nam.
- **Bằng chứng:** [Đổi sang basis points](../../../admin/src/features/paymentSettings/vatRates.test.ts#L3) · [Hiển thị phần trăm](../../../admin/src/features/paymentSettings/vatRates.test.ts#L20) · [Chọn mức hiệu lực](../../../admin/src/features/paymentSettings/vatRates.test.ts#L27) · [Ngày lịch Việt Nam](../../../admin/src/features/paymentSettings/vatRates.test.ts#L45).

## Component test

### PAY-CT-01

- **Use case:** UC-PAY-01
- **Mục tiêu:** Hiển thị danh sách khoản chờ rà soát gồm lý do (`paid_after_close`, `plan_not_applicable`), số tiền đơn hàng, số tiền nhà cung cấp khai báo và đường dẫn tới ví thành viên `/credits/{userId}`.
- **Điều kiện & dữ liệu:** Quản trị viên đăng nhập (`ADMIN_ME`), phản hồi `GET /api/v1/admin/payment-reviews` chứa khoản 50.000 ₫ (nhà cung cấp báo 20.000 ₫) với `orderRef` và `userId: u1`.
- **Bước:** Render `PaymentReviewsPage` với lý do `paid_after_close` và `plan_not_applicable`.
- **Kết quả mong đợi:** Hiển thị đúng nhãn lý do, hai số tiền, `orderRef` và liên kết tới `/credits/u1`.
- **Bằng chứng:** [Hiện lý do, hai số tiền và đường tới ví](../../../admin/src/features/paymentReviews/PaymentReviewsPage.test.tsx#L41) · [Lý do gói chưa áp dụng](../../../admin/src/features/paymentReviews/PaymentReviewsPage.test.tsx#L53).

### PAY-CT-02

- **Use case:** UC-PAY-01
- **Mục tiêu:** Cho phép thử lại sau lỗi `500`, hiển thị trạng thái trống khi hết khoản chờ và cô lập quyền truy cập menu `/payment-reviews` theo đúng khóa `payment.review.view`.
- **Điều kiện & dữ liệu:** Phản hồi ban đầu trả `500` sau đó trả danh sách rỗng; vai trò `OPERATION_MANAGER` được cấp lần lượt `payment.review.view` và `payment.setting.view`.
- **Bước:** Render trang khi API lỗi 500, bấm **Retry** khi API trả rỗng; kiểm tra `reachableItems` cho từng tập quyền.
- **Kết quả mong đợi:** Thử lại thành công hiển thị thông báo không có khoản chờ; `/payment-reviews` chỉ xuất hiện với `payment.review.view`, không xuất hiện khi chỉ có `payment.setting.view`.
- **Bằng chứng:** [Thử lại sau lỗi và trạng thái trống](../../../admin/src/features/paymentReviews/PaymentReviewsPage.test.tsx#L59) · [Kiểm tra quyền truy cập](../../../admin/src/features/paymentReviews/PaymentReviewsPage.test.tsx#L69).

## Nghiệm thu thủ công

### PAY-AC-01

- **Use case:** UC-PAY-01, UC-PAY-02, UC-PAY-03
- **Trạng thái:** Chưa tự động hóa (luồng tích hợp đầu cuối giữa trang quản trị và backend cho lưu cấu hình nguy hiểm, lịch sử cấu hình và công bố VAT).
- **Mục tiêu:** Xác nhận cập nhật cấu hình `dangerous: true` ghi đúng bản ghi lịch sử, công bố VAT mới cập nhật đúng mốc hiệu lực và mở ví từ `/payment-reviews` không tự thay đổi số dư.
- **Điều kiện & dữ liệu:** Tài khoản quản trị có đủ `payment.review.view`, `payment.setting.view`, `payment.setting.update` và `user.account.view`.
- **Bước:** Mở `/payment-reviews`, mở ví một giao dịch chờ và kiểm tra số dư không đổi; mở `/payment-settings`, sửa một khóa nguy hiểm kèm lý do, chuyển sang tab **Lịch sử** đối chiếu; chuyển sang tab **VAT** và công bố mức thuế suất thử nghiệm.
- **Kết quả mong đợi:** Lịch sử ghi đúng người sửa, giá trị cũ/mới và lý do; dòng thời gian VAT cập nhật mốc hiệu lực mới không lỗi; ví thành viên không bị thay đổi ngoài ý muốn.
