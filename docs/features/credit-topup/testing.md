# Kiểm thử nạp credit mô phỏng

Danh mục ca tiêu biểu cho [UC-TOPUP-01](README.md#uc-topup-01--xem-ba-gói-và-mở-đơn-nạp) đến [UC-TOPUP-07](README.md#uc-topup-07--bật-mô-phỏng-dev). Ghi kết quả theo [hướng dẫn kiểm thử](../../TESTING.md). Liên kết chỉ ra hàm kiểm thử đối chiếu hành vi, không phải kết quả của một lần chạy cụ thể.

## Unit test

### TOPUP-UT-01

- **Use case:** UC-TOPUP-01, UC-TOPUP-03
- **Mục tiêu:** Sinh đúng chuỗi payload VietQR theo vector mẫu và mã kiểm tra CRC-16/CCITT-FALSE; từ chối nội dung quá dài hoặc không phải ASCII.
- **Điều kiện & dữ liệu:** Các vector chuẩn VietQR và đầu vào biên vượt độ dài hoặc chứa ký tự ngoài ASCII.
- **Bước:** Chạy các hàm kiểm tra trong `VietQrPayloadTest`.
- **Kết quả mong đợi:** Khớp chính xác vector chuẩn và CRC; đầu vào sai bị từ chối.
- **Bằng chứng:** [thePayloadEqualsTheVector](../../../backend/modules/billing/src/test/java/com/flowcortex/billing/vietqr/VietQrPayloadTest.java#L35) · [theChecksumIsCcittFalse](../../../backend/modules/billing/src/test/java/com/flowcortex/billing/vietqr/VietQrPayloadTest.java#L40) · [contentThatIsTooLongOrNotAsciiIsRefused](../../../backend/modules/billing/src/test/java/com/flowcortex/billing/vietqr/VietQrPayloadTest.java#L56).

### TOPUP-UT-02

- **Use case:** UC-TOPUP-01, UC-TOPUP-03
- **Mục tiêu:** Sinh mã chuyển khoản định dạng `FC` + 10 ký tự không nhầm lẫn, phân bố đều và không trùng; vẽ mã QR SVG hợp lệ có quiet zone chứa đúng số tiền và mã.
- **Điều kiện & dữ liệu:** Bộ sinh mã `TransferCodes` và `QrSvg`.
- **Bước:** Sinh nhiều mã liên tiếp, giải mã QR của đơn và kiểm tra cấu trúc SVG data URL.
- **Kết quả mong đợi:** Mã đúng định dạng, phân biệt, giải mã ra đúng số tiền và mã chuyển khoản, SVG hợp lệ.
- **Bằng chứng:** [aCodeIsFcAndTenCharactersOfTheUnambiguousAlphabet](../../../backend/modules/billing/src/test/java/com/flowcortex/billing/vietqr/TransferCodesTest.java#L22) · [manyDrawsAreDistinctAndUseTheWholeAlphabet](../../../backend/modules/billing/src/test/java/com/flowcortex/billing/vietqr/TransferCodesTest.java#L29) · [theDrawnCodeOfAnOrderHoldsItsAmountAndTransferCode](../../../backend/modules/billing/src/test/java/com/flowcortex/billing/vietqr/TransferCodesTest.java#L43) · [dataUrlDecodesToAWellFormedSvgWithItsQuietZone](../../../backend/shared/web/src/test/java/com/flowcortex/shared/web/QrSvgTest.java#L19).

### TOPUP-UT-03

- **Use case:** UC-TOPUP-04
- **Mục tiêu:** Phân tích thông báo ngân hàng `BankNotice` theo giờ Việt Nam, bỏ qua giao dịch không phải chuyển vào, tìm mã chuyển khoản dính chữ không phân biệt hoa thường và không khớp khi nội dung chứa mã của hai đơn.
- **Điều kiện & dữ liệu:** Các payload webhook dạng SePay hợp lệ, không hợp lệ, chứa văn bản dính mã hoặc chứa 2 mã.
- **Bước:** Gọi `BankNotice.parse`, `candidateCodes` và `match`.
- **Kết quả mong đợi:** Parse đúng thời điểm Việt Nam, trích xuất được mọi ứng viên kể cả chồng lấn, chỉ khớp khi tìm đúng 1 đơn.
- **Bằng chứng:** [aNoticeIsReadWithItsTimeInVietnam](../../../backend/modules/billing/src/test/java/com/flowcortex/billing/vietqr/BankNoticeTest.java#L20) · [whatIsNotAnIncomingTransferIsNotRead](../../../backend/modules/billing/src/test/java/com/flowcortex/billing/vietqr/BankNoticeTest.java#L42) · [theCodeIsFoundGluedIntoBankTextInAnyCase](../../../backend/modules/billing/src/test/java/com/flowcortex/billing/vietqr/BankNoticeTest.java#L47) · [contentNamingTwoOrdersMatchesNeither](../../../backend/modules/billing/src/test/java/com/flowcortex/billing/vietqr/BankNoticeTest.java#L63) · [overlappingCandidatesAreAllLookedUp](../../../backend/modules/billing/src/test/java/com/flowcortex/billing/vietqr/BankNoticeTest.java#L71).

### TOPUP-UT-04

- **Use case:** UC-TOPUP-07
- **Mục tiêu:** Công tắc VietQR mô phỏng mặc định tắt với thời hạn 15 phút; chỉ khởi động được trong profile `dev` và thất bại ngay (nêu tên biến) khi bật ngoài `dev` hoặc thời hạn không dương; cờ `simulatedTopups` đồng bộ chính xác với việc đăng ký tuyến.
- **Điều kiện & dữ liệu:** Các tổ hợp profile Spring và biến `flowcortex.billing.vietqr-simulation.*`.
- **Bước:** Kiểm tra điều kiện khởi động và bảng cờ tính năng `FeatureSwitchCatalogTest`.
- **Kết quả mong đợi:** Khởi động đúng khi bật trong `dev`, từ chối ngoài `dev` hoặc thời hạn `<= 0`.
- **Bằng chứng:** [theSimulationIsOffByDefaultWithAFifteenMinuteLifetime](../../../backend/modules/billing/src/test/java/com/flowcortex/billing/vietqr/VietqrSwitchTest.java#L27) · [switchedOnInDevItStarts](../../../backend/modules/billing/src/test/java/com/flowcortex/billing/vietqr/VietqrSwitchTest.java#L37) · [switchedOnOutsideDevStartupFailsNamingTheVariable](../../../backend/modules/billing/src/test/java/com/flowcortex/billing/vietqr/VietqrSwitchTest.java#L43) · [aLifetimeThatIsNotPositiveIsRefused](../../../backend/modules/billing/src/test/java/com/flowcortex/billing/vietqr/VietqrSwitchTest.java#L50) · [simulatedTopupsIsOnForExactlyTheValuesThatRegisterItsRoutes](../../../backend/boot/app/src/test/java/com/flowcortex/app/features/FeatureSwitchCatalogTest.java#L118).

### TOPUP-UT-05

- **Use case:** UC-TOPUP-01, UC-TOPUP-04
- **Mục tiêu:** Chỉ tuyến mở đơn chịu cổng khu vực thanh toán; bảng mã `vietqr` ánh xạ đúng trạng thái; điều kiện đơn không hợp lệ không thể khởi tạo; sự kiện thanh toán cũ thiếu `credits` vẫn đọc được.
- **Điều kiện & dữ liệu:** Các tuyến nạp, mã trạng thái nhà cung cấp, tham số mở đơn và sự kiện cũ.
- **Bước:** Chạy kiểm tra đơn vị cho cổng khu vực, suy diễn trạng thái tiền, `OpenPaymentTerms` và `PaymentStatusChangedEvent`.
- **Kết quả mong đợi:** Ánh xạ chính xác, bảo toàn tương thích ngược của sự kiện.
- **Bằng chứng:** [onlyOpeningAnOrderIsRegionGated](../../../backend/modules/billing/src/test/java/com/flowcortex/billing/vietqr/TopupRoutesGateTest.java#L13) · [theSimulatedVietqrTableReadsPaidExpiredAndPendingWithoutMoneyMeaning](../../../backend/modules/billing/src/test/java/com/flowcortex/billing/ledger/MoneyDerivationTest.java#L120) · [termsThatCannotBeStoredCannotBeBuilt](../../../backend/modules/billing/src/test/java/com/flowcortex/billing/ledger/OpenPaymentTermsTest.java#L23) · [anEventStoredBeforeItCarriedCreditsStillReads](../../../backend/modules/billing/src/test/java/com/flowcortex/billing/api/PaymentStatusChangedEventTest.java#L11).

### TOPUP-UT-06

- **Use case:** UC-TOPUP-06
- **Mục tiêu:** Đơn thanh toán mô phỏng bị từ chối hoàn tiền trước mọi lý do khác với `simulated_payment` và không lưu yêu cầu hoàn tiền nào.
- **Điều kiện & dữ liệu:** Đơn `vietqr` đã thanh toán thành công.
- **Bước:** Kiểm tra điều kiện hoàn tiền và gửi yêu cầu hoàn tiền qua `ChangeOfMindTest` và `RefundRequestsTest`.
- **Kết quả mong đợi:** Từ chối ngay ở kiểm tra đầu tiên, không ghi bản ghi nào.
- **Bằng chứng:** [aSimulatedPaymentIsRefusedBeforeAnyOtherReason](../../../backend/modules/billing/src/test/java/com/flowcortex/billing/refund/ChangeOfMindTest.java#L36) · [aSimulatedPaymentIsRefusedForEligibilityAndRequestAndNothingIsStored](../../../backend/modules/billing/src/test/java/com/flowcortex/billing/refund/RefundRequestsTest.java#L240).

## Component test

### TOPUP-CT-01

- **Use case:** UC-TOPUP-01
- **Mục tiêu:** Các lối vào nạp credit (huy hiệu ví, lời từ chối thiếu credit) chỉ hiện khi đủ cả hai cờ `credits` và `simulatedTopups`; địa chỉ quay lại (`returnTo`) trỏ ra ngoài ứng dụng bị bỏ qua.
- **Điều kiện & dữ liệu:** Các tổ hợp cờ tính năng và URL quay lại nội bộ/ngoài ứng dụng.
- **Bước:** Render các điểm vào và kiểm tra hàm lọc địa chỉ quay lại.
- **Kết quả mong đợi:** Chỉ mở điều hướng mua khi cả hai cờ bật; chặn chuyển hướng mở ra tên miền ngoài.
- **Bằng chứng:** [Có đủ hai cờ](../../../frontend/src/features/billing/topupEntryPoints.test.tsx#L30) · [Thiếu một cờ](../../../frontend/src/features/billing/topupEntryPoints.test.tsx#L61) · [Bỏ địa chỉ ngoài ứng dụng](../../../frontend/src/features/billing/TopupPage.test.tsx#L147) · [Quy tắc địa chỉ quay lại](../../../frontend/src/features/billing/topups.test.ts#L3).

### TOPUP-CT-02

- **Use case:** UC-TOPUP-01, UC-TOPUP-02
- **Mục tiêu:** Trang nạp hiển thị nhãn gói lợi nhất (hòa chọn gói lớn hơn), các trạng thái tải/rỗng/lỗi/tắt tính năng, và hộp thoại chọn tiếp tục đơn cũ hoặc tạo đơn mới khi nhận `409 open_order_exists`.
- **Điều kiện & dữ liệu:** Danh sách 3 gói nạp, các trạng thái API và phản hồi xung đột đơn đang mở.
- **Bước:** Render `TopupPage` theo từng trạng thái và thao tác chọn tiếp tục đơn cũ hoặc thay đơn mới.
- **Kết quả mong đợi:** Hiển thị đúng nhãn, thông báo trạng thái và thực hiện đúng lựa chọn trên hộp thoại đơn mở.
- **Bằng chứng:** [Nhãn gói lợi nhất](../../../frontend/src/features/billing/TopupPage.test.tsx#L62) · [Đang tải](../../../frontend/src/features/billing/TopupPage.test.tsx#L100) · [Không có gói](../../../frontend/src/features/billing/TopupPage.test.tsx#L106) · [Tải lỗi](../../../frontend/src/features/billing/TopupPage.test.tsx#L112) · [Tính năng tắt](../../../frontend/src/features/billing/TopupPage.test.tsx#L123) · [Tiếp tục hay tạo mới](../../../frontend/src/features/billing/TopupPage.test.tsx#L156) · [Tiếp tục đơn cũ](../../../frontend/src/features/billing/TopupPage.test.tsx#L186).

### TOPUP-CT-03

- **Use case:** UC-TOPUP-03
- **Mục tiêu:** Màn hình thanh toán hiển thị mã QR, dấu thử nghiệm, thông tin sao chép được, đếm ngược, tự hỏi lại khi đang chờ xử lý, xử lý mất kết nối, sai số tiền, hết hạn, không tìm thấy, không vẽ được mã và dừng hỏi sau 1 phút.
- **Điều kiện & dữ liệu:** Các trạng thái đơn nạp và cờ tính năng trên `TopupPaymentPage`.
- **Bước:** Render `TopupPaymentPage` cho từng kịch bản lỗi, quá hạn và polling.
- **Kết quả mong đợi:** Hiển thị chính xác từng trạng thái, giữ thông tin sao chép khi lỗi vẽ QR và dừng polling đúng hạn.
- **Bằng chứng:** [Mã và thông tin](../../../frontend/src/features/billing/TopupPaymentPage.test.tsx#L61) · [Không vẽ được mã](../../../frontend/src/features/billing/TopupPaymentPage.test.tsx#L83) · [Lời nhắc hết hạn](../../../frontend/src/features/billing/TopupPaymentPage.test.tsx#L93) · [Công tắc tắt](../../../frontend/src/features/billing/TopupPaymentPage.test.tsx#L103) · [Chưa tải xong cờ](../../../frontend/src/features/billing/TopupPaymentPage.test.tsx#L114) · [Hỏi tiếp khi còn chờ](../../../frontend/src/features/billing/TopupPaymentPage.test.tsx#L127) · [Ngừng hỏi sau một phút](../../../frontend/src/features/billing/TopupPaymentPage.test.tsx#L145) · [Đếm ngược](../../../frontend/src/features/billing/TopupPaymentPage.test.tsx#L166) · [Mất kết nối](../../../frontend/src/features/billing/TopupPaymentPage.test.tsx#L200) · [Hết hạn](../../../frontend/src/features/billing/TopupPaymentPage.test.tsx#L229) · [Không tìm thấy](../../../frontend/src/features/billing/TopupPaymentPage.test.tsx#L250) · [Tính năng tắt](../../../frontend/src/features/billing/TopupPaymentPage.test.tsx#L256).

### TOPUP-CT-04

- **Use case:** UC-TOPUP-04, UC-TOPUP-05
- **Mục tiêu:** Bảng thử thông báo mô phỏng hiển thị tiến trình đang cộng credit cho tới khi `credited: true` cùng số dư mới, trạng thái trả muộn, chỉ giữ nút gửi lại khi đơn đã trả, và thông báo lỗi cho từng trường hợp từ chối.
- **Điều kiện & dữ liệu:** Phản hồi `POST .../simulated-notices` và `GET /api/v1/credits/topups/{paymentId}` cho từng `outcome`.
- **Bước:** Bấm các nút mô phỏng trên `TopupPaymentPage` và quan sát cập nhật giao diện.
- **Kết quả mong đợi:** Chỉ báo hoàn tất sau khi `credited: true`; hiển thị đúng nhãn trả muộn và lỗi khi gửi lại chưa có thông báo hoặc mô phỏng thất bại.
- **Bằng chứng:** [Chưa có gì để gửi lại](../../../frontend/src/features/billing/TopupPaymentPage.test.tsx#L286) · [Đã trả](../../../frontend/src/features/billing/TopupPaymentPage.test.tsx#L301) · [Mô phỏng thất bại](../../../frontend/src/features/billing/TopupPaymentPage.test.tsx#L318) · [Đang cộng credit và số dư mới](../../../frontend/src/features/billing/TopupPaymentPage.test.tsx#L331) · [Trả muộn và chỉ còn gửi lại](../../../frontend/src/features/billing/TopupPaymentPage.test.tsx#L362).

### TOPUP-CT-05

- **Use case:** UC-TOPUP-06
- **Mục tiêu:** Lịch sử thanh toán hiển thị credit, nhãn thử nghiệm, trạng thái trả muộn/hết hạn, liên kết về màn hình thanh toán cho đơn đang mở (chỉ khi công tắc bật) và không hiện nút hoàn tiền cho đơn mô phỏng.
- **Điều kiện & dữ liệu:** Danh sách và chi tiết giao dịch của đơn `vietqr` và nhà cung cấp khác.
- **Bước:** Render danh sách và chi tiết giao dịch trong `topupHistory.test.tsx`.
- **Kết quả mong đợi:** Hiển thị đúng từng trạng thái và ẩn liên kết quay lại khi công tắc tắt.
- **Bằng chứng:** [Danh sách](../../../frontend/src/features/billing/topupHistory.test.tsx#L58) · [Chi tiết đơn đã trả](../../../frontend/src/features/billing/topupHistory.test.tsx#L86) · [Đơn đang mở](../../../frontend/src/features/billing/topupHistory.test.tsx#L126) · [Công tắc tắt không dẫn về](../../../frontend/src/features/billing/topupHistory.test.tsx#L136) · [Nhà cung cấp khác](../../../frontend/src/features/billing/topupHistory.test.tsx#L147).

### TOPUP-CT-06

- **Use case:** UC-TOPUP-03
- **Mục tiêu:** Đảm bảo đối xứng chuỗi dịch tiếng Việt/Anh và bộ đếm ngược chỉ phát thông báo trực tiếp (aria-live) ở các mốc quan trọng thay vì mỗi giây.
- **Điều kiện & dữ liệu:** Tệp dịch `vi`/`en` và bộ hẹn giờ giả lập trên màn hình thanh toán.
- **Bước:** Chạy kiểm tra đối xứng locale và tua đồng hồ đếm ngược.
- **Kết quả mong đợi:** Hai ngôn ngữ đủ khóa như nhau; thông báo trực tiếp chỉ phát ở các mốc quy định.
- **Bằng chứng:** [Bộ chuỗi](../../../frontend/src/locales/parity.test.ts) · [Mốc đếm ngược](../../../frontend/src/features/billing/TopupPaymentPage.test.tsx#L166).

## Integration test

### TOPUP-IT-01

- **Use case:** UC-TOPUP-01
- **Mục tiêu:** Tuyến công khai trả đúng ba gói nạp mới bằng hai ngôn ngữ đúng thứ tự, không trả tám gói cũ đã ngừng bán.
- **Điều kiện & dữ liệu:** Cơ sở dữ liệu đã chạy migration `V2026.12.23.050`.
- **Bước:** Gọi ẩn danh `GET /api/v1/billing/topup-packages` và đọc qua `CatalogueReader.readTopupPackages`.
- **Kết quả mong đợi:** Đúng 3 gói theo thứ tự `sort_order`, đủ tiếng Việt và tiếng Anh.
- **Bằng chứng:** [anAnonymousCallerReadsTheThreeSeededPackagesInBothLanguages](../../../backend/boot/app/src/test/java/com/flowcortex/app/billing/CatalogueEndpointIT.java#L64) · [theSeededPackagesAreInOrderWithBothLanguages](../../../backend/boot/app/src/test/java/com/flowcortex/app/billing/PlanCatalogueIT.java#L209).

### TOPUP-IT-02

- **Use case:** UC-TOPUP-01, UC-TOPUP-02, UC-TOPUP-05
- **Mục tiêu:** Các ràng buộc mức cơ sở dữ liệu bảo đảm mỗi thành viên chỉ có tối đa một đơn `vietqr` đang mở, mã chuyển khoản duy nhất, đơn `vietqr` đủ ba trường bắt buộc và một đơn chỉ cộng credit một lần.
- **Điều kiện & dữ liệu:** Các câu lệnh ghi vi phạm ràng buộc trên `payment_transaction` và `credit_ledger`.
- **Bước:** Thực thi các trường hợp biên trong `TopupDatabaseRulesIT`.
- **Kết quả mong đợi:** PostgreSQL chặn mọi vi phạm ràng buộc và chấp nhận đơn của nhà cung cấp khác không có ba trường VietQR.
- **Bằng chứng:** [Một đơn mở](../../../backend/boot/app/src/test/java/com/flowcortex/app/billing/TopupDatabaseRulesIT.java#L51) · [Mã chuyển khoản duy nhất](../../../backend/boot/app/src/test/java/com/flowcortex/app/billing/TopupDatabaseRulesIT.java#L62) · [Đủ ba trường VietQR](../../../backend/boot/app/src/test/java/com/flowcortex/app/billing/TopupDatabaseRulesIT.java#L71) · [Nhà cung cấp khác](../../../backend/boot/app/src/test/java/com/flowcortex/app/billing/TopupDatabaseRulesIT.java#L80) · [Cộng credit một lần](../../../backend/boot/app/src/test/java/com/flowcortex/app/billing/TopupDatabaseRulesIT.java#L89).

### TOPUP-IT-03

- **Use case:** UC-TOPUP-01
- **Mục tiêu:** Mở đơn nạp lấy giá, credit, mã và hạn từ máy chủ; gói không tồn tại/ngừng bán trả `404`; điều kiện đơn đã mở giữ nguyên khi catalogue đổi sau đó.
- **Điều kiện & dữ liệu:** Thành viên có gói trả phí đang chạy và các gói hợp lệ/không hợp lệ.
- **Bước:** Gọi `POST /api/v1/billing/topups` rồi sửa catalogue và đọc lại đơn cũ.
- **Kết quả mong đợi:** Đơn mở lưu đúng điều kiện ban đầu và không bị ảnh hưởng khi catalogue thay đổi.
- **Bằng chứng:** [Mở đơn từ máy chủ](../../../backend/boot/app/src/test/java/com/flowcortex/app/billing/TopupOrderIT.java#L35) · [Gói không bán 404](../../../backend/boot/app/src/test/java/com/flowcortex/app/billing/TopupOrderIT.java#L90) · [Giữ điều kiện khi đổi catalogue](../../../backend/boot/app/src/test/java/com/flowcortex/app/billing/TopupOrderIT.java#L104).

### TOPUP-IT-04

- **Use case:** UC-TOPUP-01, UC-TOPUP-02
- **Mục tiêu:** Bảo đảm quy tắc một đơn mở trong cả kịch bản đồng thời: cùng gói trả chung một đơn, khác gói trả `409`, thay đơn (kể cả lặp lại và đồng thời) chỉ để lại đúng một đơn mới, và đơn quá hạn tự nhường chỗ.
- **Điều kiện & dữ liệu:** Yêu cầu mở đơn tuần tự và đồng thời nhiều luồng.
- **Bước:** Chạy các kịch bản trong `TopupOrderIT`.
- **Kết quả mong đợi:** Không tạo trùng đơn; thay đơn nguyên tử; đơn quá hạn chuyển `expired` và cho mở đơn mới.
- **Bằng chứng:** [Đồng thời cùng gói](../../../backend/boot/app/src/test/java/com/flowcortex/app/billing/TopupOrderIT.java#L121) · [Khác gói trả 409](../../../backend/boot/app/src/test/java/com/flowcortex/app/billing/TopupOrderIT.java#L133) · [Thay đơn và gửi lặp](../../../backend/boot/app/src/test/java/com/flowcortex/app/billing/TopupOrderIT.java#L157) · [Thay đơn đồng thời](../../../backend/boot/app/src/test/java/com/flowcortex/app/billing/TopupOrderIT.java#L174) · [Đơn quá hạn nhường chỗ](../../../backend/boot/app/src/test/java/com/flowcortex/app/billing/TopupOrderIT.java#L188).

### TOPUP-IT-05

- **Use case:** UC-TOPUP-02, UC-TOPUP-03, UC-TOPUP-04
- **Mục tiêu:** Bảo toàn quyền riêng tư: đơn của thành viên khác trả `404`, không thay thế và không gửi thông báo mô phỏng được; từ chối `kind` không hợp lệ.
- **Điều kiện & dữ liệu:** Hai thành viên khác nhau và đơn thuộc thành viên thứ nhất.
- **Bước:** Thành viên thứ hai đọc, thay thế và gửi thông báo mô phỏng lên đơn của thành viên thứ nhất.
- **Kết quả mong đợi:** Mọi thao tác trái chủ bị từ chối và không làm thay đổi trạng thái đơn.
- **Bằng chứng:** [Không đọc/thay đơn người khác](../../../backend/boot/app/src/test/java/com/flowcortex/app/billing/TopupOrderIT.java#L205) · [Không mô phỏng đơn người khác](../../../backend/boot/app/src/test/java/com/flowcortex/app/billing/TopupNoticeIT.java#L182).

### TOPUP-IT-06

- **Use case:** UC-TOPUP-04
- **Mục tiêu:** Thông báo đúng tiền trả đơn ngay qua hộp thư đến; thiếu/thừa giữ đơn `pending` và báo sai số tiền; sai nội dung ghi `rejected` không đổi đơn; mã lẫn trong văn bản ngân hàng vẫn khớp.
- **Điều kiện & dữ liệu:** Đơn nạp đang mở và các thông báo `exact`, `short`, `over`, `wrong_content` và chuỗi ngân hàng thô.
- **Bước:** Gửi từng loại thông báo và kiểm tra trạng thái đơn cùng `payment_webhook_event`.
- **Kết quả mong đợi:** Mỗi loại thông báo cho đúng `outcome` và trạng thái đơn theo bảng quy tắc.
- **Bằng chứng:** [Đúng tiền](../../../backend/boot/app/src/test/java/com/flowcortex/app/billing/TopupNoticeIT.java#L33) · [Sai số tiền](../../../backend/boot/app/src/test/java/com/flowcortex/app/billing/TopupNoticeIT.java#L51) · [Sai nội dung](../../../backend/boot/app/src/test/java/com/flowcortex/app/billing/TopupNoticeIT.java#L72) · [Mã lẫn trong nội dung ngân hàng](../../../backend/boot/app/src/test/java/com/flowcortex/app/billing/TopupNoticeIT.java#L88).

### TOPUP-IT-07

- **Use case:** UC-TOPUP-04
- **Mục tiêu:** Gửi lại khi chưa có thông báo bị từ chối `409`; gửi lại cùng thông báo hoặc trả lần hai với mã giao dịch mới không thay đổi đơn hay số dư.
- **Điều kiện & dữ liệu:** Đơn mới mở và đơn đã thanh toán.
- **Bước:** Gọi `resend_last` trước khi có thông báo, sau khi trả và gọi `exact` lần hai.
- **Kết quả mong đợi:** Trả đúng `409 no_notice_to_resend`, `already_processed` và `already_paid`.
- **Bằng chứng:** [Chưa có thông báo để gửi lại](../../../backend/boot/app/src/test/java/com/flowcortex/app/billing/TopupNoticeIT.java#L108) · [Gửi lại và trả lần hai](../../../backend/boot/app/src/test/java/com/flowcortex/app/billing/TopupNoticeIT.java#L122).

### TOPUP-IT-08

- **Use case:** UC-TOPUP-04
- **Mục tiêu:** Trả muộn đơn đã hết hạn, đơn đã bị thay (giữ đơn mới hơn vẫn mở) và thông báo đã lưu trước hạn nhưng áp dụng sau hạn đều tất toán thành công và đánh dấu `late` chính xác theo mốc `expiresAt`.
- **Điều kiện & dữ liệu:** Đơn hết hạn, đơn đã bị thay và thông báo đến trước/sau `expiresAt`.
- **Bước:** Gửi thông báo `exact` cho từng tình huống và đọc lại trạng thái đơn.
- **Kết quả mong đợi:** Đơn chuyển `succeeded`, đánh dấu `late: true` đúng khi giờ ngân hàng sau `expiresAt`.
- **Bằng chứng:** [Trả muộn đơn hết hạn](../../../backend/boot/app/src/test/java/com/flowcortex/app/billing/TopupNoticeIT.java#L140) · [Trả đơn đã bị thay](../../../backend/boot/app/src/test/java/com/flowcortex/app/billing/TopupNoticeIT.java#L153) · [Thông báo lưu trước hạn](../../../backend/boot/app/src/test/java/com/flowcortex/app/billing/TopupNoticeIT.java#L168) · [Cờ late theo mốc hết hạn](../../../backend/boot/app/src/test/java/com/flowcortex/app/billing/TopupOrderIT.java#L225).

### TOPUP-IT-09

- **Use case:** UC-TOPUP-05
- **Mục tiêu:** Mỗi đơn nạp chỉ cộng credit đúng một lần dù sự kiện phát lặp hay đồng thời nhiều luồng, tự tạo ví nếu chưa có, cộng vào `granted`, bỏ qua đơn hết hạn/mua gói/thiếu credits và giữ riêng tư trước thành viên khác.
- **Điều kiện & dữ liệu:** Các sự kiện thanh toán tuần tự, đồng thời, trả muộn, đơn bị thay và tài khoản chưa có ví.
- **Bước:** Chạy các kịch bản trong `TopupCreditIT`.
- **Kết quả mong đợi:** Số dư và `credit_ledger` tăng đúng một lần duy nhất cho mỗi đơn nạp hợp lệ.
- **Bằng chứng:** [Cộng một lần khi lặp](../../../backend/boot/app/src/test/java/com/flowcortex/app/billing/TopupCreditIT.java#L61) · [Tạo ví và tính vào granted](../../../backend/boot/app/src/test/java/com/flowcortex/app/billing/TopupCreditIT.java#L87) · [Hai sự kiện đồng thời](../../../backend/boot/app/src/test/java/com/flowcortex/app/billing/TopupCreditIT.java#L122) · [Nhiều luồng ghi sổ cái](../../../backend/boot/app/src/test/java/com/flowcortex/app/billing/TopupCreditIT.java#L136) · [Đơn trả muộn](../../../backend/boot/app/src/test/java/com/flowcortex/app/billing/TopupCreditIT.java#L151) · [Đơn đã thay trả sau](../../../backend/boot/app/src/test/java/com/flowcortex/app/billing/TopupCreditIT.java#L162) · [Lưu trước hạn áp dụng sau](../../../backend/boot/app/src/test/java/com/flowcortex/app/billing/TopupCreditIT.java#L173) · [Bỏ qua đơn không hợp lệ](../../../backend/boot/app/src/test/java/com/flowcortex/app/billing/TopupCreditIT.java#L187) · [Riêng tư trạng thái cộng credit](../../../backend/boot/app/src/test/java/com/flowcortex/app/billing/TopupCreditIT.java#L200).

### TOPUP-IT-10

- **Use case:** UC-TOPUP-06
- **Mục tiêu:** Lịch sử giao dịch trả đúng `credits`, `simulated`, `expiresAt`, `late`, hiển thị đơn quá hạn là `expired` và không làm thay đổi giao dịch của nhà cung cấp khác.
- **Điều kiện & dữ liệu:** Các giao dịch `vietqr` (đã trả, trả muộn, quá hạn) và giao dịch nhà cung cấp khác.
- **Bước:** Đọc danh sách và chi tiết lịch sử qua `TransactionHistoryIT`.
- **Kết quả mong đợi:** Từng loại giao dịch hiển thị chính xác siêu dữ liệu tương ứng.
- **Bằng chứng:** [Đơn thử và trả muộn](../../../backend/boot/app/src/test/java/com/flowcortex/app/billing/TransactionHistoryIT.java#L225) · [Đơn quá hạn là expired](../../../backend/boot/app/src/test/java/com/flowcortex/app/billing/TransactionHistoryIT.java#L247) · [Nhà cung cấp khác](../../../backend/boot/app/src/test/java/com/flowcortex/app/billing/TransactionHistoryIT.java#L273).

### TOPUP-IT-11

- **Use case:** UC-TOPUP-04
- **Mục tiêu:** Tác vụ đối soát chỉ chuyển đơn quá hạn sang `expired` mà không ghi sai lệch; thông báo thanh toán đến đồng thời với việc ghi hết hạn vẫn thanh toán và cộng credit đúng một lần.
- **Điều kiện & dữ liệu:** Đơn còn hạn, đơn quá hạn và cuộc đua giữa đối soát hết hạn với thông báo `exact`.
- **Bước:** Chạy đối soát trong `TopupReconciliationIT`.
- **Kết quả mong đợi:** Chuyển trạng thái chính xác, không làm mất khoản đã thanh toán.
- **Bằng chứng:** [Chỉ chuyển đơn quá hạn](../../../backend/boot/app/src/test/java/com/flowcortex/app/billing/TopupReconciliationIT.java#L42) · [Đua với thông báo trả tiền](../../../backend/boot/app/src/test/java/com/flowcortex/app/billing/TopupReconciliationIT.java#L63).

### TOPUP-IT-12

- **Use case:** UC-TOPUP-01, UC-TOPUP-07
- **Mục tiêu:** Khi công tắc VietQR tắt, ba tuyến đơn nạp trả `503` không ghi dữ liệu, nhưng thông báo đã lưu từ lúc công tắc bật vẫn được áp dụng đúng một lần.
- **Điều kiện & dữ liệu:** Ứng dụng chạy với `vietqr-simulation.enabled=false` và một thông báo đã lưu sẵn.
- **Bước:** Gọi ba tuyến đơn nạp và chạy bộ áp dụng thông báo.
- **Kết quả mong đợi:** Tuyến trả `503`, thông báo cũ vẫn cộng credit một lần.
- **Bằng chứng:** [Tuyến trả 503](../../../backend/boot/app/src/test/java/com/flowcortex/app/billing/TopupSwitchedOffIT.java#L55) · [Áp dụng nốt thông báo cũ](../../../backend/boot/app/src/test/java/com/flowcortex/app/billing/TopupSwitchedOffIT.java#L80).

### TOPUP-IT-13

- **Use case:** UC-TOPUP-06
- **Mục tiêu:** Đơn nạp mô phỏng đã trả không thể hoàn tiền qua API (`simulated_payment` / `409 refund_not_eligible`), không lưu yêu cầu và không mất lượt hoàn tiền.
- **Điều kiện & dữ liệu:** Đơn `vietqr` đã thanh toán thành công.
- **Bước:** Gọi API kiểm tra điều kiện và gửi yêu cầu hoàn tiền.
- **Kết quả mong đợi:** Bị từ chối đúng mã lỗi và không có thay đổi trong DB.
- **Bằng chứng:** [aPaidTestPaymentCannotBeRefundedThroughTheApiAndUsesNoTurn](../../../backend/boot/app/src/test/java/com/flowcortex/app/billing/TopupNoticeIT.java#L195).

### TOPUP-IT-14

- **Use case:** UC-TOPUP-01, UC-TOPUP-05
- **Mục tiêu:** Thành viên không có gói trả phí đang chạy bị từ chối mở đơn nạp (`409 topup_requires_active_plan`), còn đơn đã mở trong kỳ vẫn được cộng credit nếu trả sau khi kỳ kết thúc.
- **Điều kiện & dữ liệu:** Thành viên chưa có gói và thành viên mở đơn khi đang có gói rồi kỳ hết hạn.
- **Bước:** Mở đơn và gửi thông báo thanh toán trong `PlanPurchaseIT`.
- **Kết quả mong đợi:** Chặn mở đơn khi không có gói; vẫn cộng credit cho đơn đã mở hợp lệ trong kỳ.
- **Bằng chứng:** [aTopUpNeedsARunningPlanButAnOrderOpenedDuringOneIsStillCredited](../../../backend/boot/app/src/test/java/com/flowcortex/app/billing/PlanPurchaseIT.java#L377).

## Nghiệm thu thủ công

### TOPUP-MT-01

- **Use case:** UC-TOPUP-01, UC-TOPUP-03, UC-TOPUP-04
- **Trạng thái:** Chưa tự động hóa (nghiệm thu giao diện đáp ứng và trợ năng).
- **Mục tiêu:** Xác nhận màn hình chọn gói, mã VietQR và bảng thử hoạt động không cuộn ngang ở 375 px, hỗ trợ hai giao diện sáng/tối, hai ngôn ngữ Việt/Anh, bàn phím và trình đọc màn hình.
- **Điều kiện & dữ liệu:** Môi trường `dev` bật cả `credits` và `simulatedTopups`.
- **Bước:** Thực hiện toàn bộ luồng mở đơn và mô phỏng thông báo trên viewport 375 px và desktop.
- **Kết quả mong đợi:** Không vỡ bố cục, sao chép thông tin và thao tác bàn phím hoạt động đầy đủ.

### TOPUP-MT-02

- **Use case:** UC-TOPUP-03
- **Trạng thái:** Chưa tự động hóa (kiểm tra an toàn với ứng dụng ngân hàng thật).
- **Mục tiêu:** Quét mã VietQR mô phỏng (`999999` / `0000000000`) bằng ứng dụng ngân hàng thật để xác nhận không thể chuyển tiền thật.
- **Điều kiện & dữ liệu:** Mã QR sinh ra từ môi trường `dev`.
- **Bước:** Mở ứng dụng ngân hàng thật và quét mã trên màn hình thanh toán.
- **Kết quả mong đợi:** Ứng dụng ngân hàng từ chối mã ngân hàng/tài khoản giả lập, không thể thực hiện giao dịch thật.
