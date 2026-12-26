# Nạp credit bằng VietQR mô phỏng

**Đây là mô phỏng: không có ngân hàng và không có tiền.** Thành viên mở đơn nạp, thấy mã VietQR của đơn, rồi tự bấm một "thông báo ngân hàng" giả cho chính đơn đó. Thông báo đi qua sổ thanh toán như một callback của nhà cung cấp, và đơn đã trả được cộng credit vào ví đúng một lần. Trong môi trường bật tính năng, thành viên nào cũng tự đánh dấu được đơn của mình là đã trả, nên nó chỉ chạy được với profile `dev`.

Phần máy chủ nằm trong `backend/modules/billing/` (gói `vietqr`) và `backend/modules/credit/`. Phần giao diện nằm trong `frontend/src/features/billing/`.

## UC-TOPUP-01 — Xem ba gói và mở đơn nạp

- **Tác nhân** — Thành viên đã đăng nhập (khách chưa đăng nhập cũng có thể đọc danh sách gói công khai qua `GET /api/v1/billing/topup-packages`).
- **Điều kiện trước** — Hệ thống bật đồng thời `FLOWCORTEX_CREDITS_ENABLED=true`, `FLOWCORTEX_BILLING_VIETQR_SIMULATION_ENABLED=true` trong profile `dev`, và thành viên đang có một [gói tháng trả phí đang chạy](../plan-catalogue/README.md#mua-và-nâng-cấp).
- **Luồng chính** — Thành viên mở trang nạp credit, xem ba gói đang bán (10.000 / 50.000 / 100.000 Điểm) kèm nhãn gói lợi nhất, chọn một gói để gửi `POST /api/v1/billing/topups` (`{packageId}`). Máy chủ quyết định giá, số credit, mã chuyển khoản (`FC` + 10 ký tự) và thời hạn (`FLOWCORTEX_BILLING_VIETQR_ORDER_LIFETIME`, mặc định 15 phút) từ catalogue tại thời điểm mở đơn và trả thông tin đơn `pending`.
- **Luồng thay thế** — Nếu thành viên đã có đơn `pending` cho cùng gói, máy chủ trả lại chính đơn đang mở đó. Nếu đơn cũ đã quá hạn, máy chủ tự ghi `expired` và mở đơn mới mà không hỏi. Khi công tắc tắt, trang vẫn hiện ba gói nhưng nút mua hiển thị «Sắp mở bán» và không bấm được.
- **Ngoại lệ** — Chưa có gói trả phí đang chạy trả `409` (`topup_requires_active_plan`); khu vực bị chặn ở chế độ `enforce` trả `403`; công tắc tắt trả `503` (`feature.turnedOff`); gói không bán trả `404` (`topup_package_not_found`); đã có đơn mở khác gói trả `409` (`open_order_exists`).
- **Kết quả** — Một đơn nạp `topup` trạng thái `pending` được tạo với điều kiện giá, credit, mã chuyển khoản và thời hạn cố định.
- **Kiểm thử liên quan** — [TOPUP-IT-01](testing.md#topup-it-01) đến [TOPUP-IT-04](testing.md#topup-it-04), [TOPUP-IT-12](testing.md#topup-it-12), [TOPUP-IT-14](testing.md#topup-it-14), [TOPUP-UT-01](testing.md#topup-ut-01), [TOPUP-UT-02](testing.md#topup-ut-02), [TOPUP-UT-05](testing.md#topup-ut-05), [TOPUP-CT-01](testing.md#topup-ct-01), [TOPUP-CT-02](testing.md#topup-ct-02).

## UC-TOPUP-02 — Tiếp tục đơn đang mở hoặc thay bằng đơn mới

- **Tác nhân** — Thành viên đã đăng nhập.
- **Điều kiện trước** — Thành viên đã có một đơn `vietqr` ở trạng thái `pending` chưa hết hạn (dùng chung cho cả mua gói và nạp credit) và chọn mở một đơn cho gói khác.
- **Luồng chính** — `POST /api/v1/billing/topups` trả `409` (`open_order_exists`) kèm `orderId`, `description`, `amount`, `expiresAt`. Giao diện mở hộp thoại cho thành viên chọn: (1) tiếp tục đơn đang mở tại `/billing/topups/{orderId}`, hoặc (2) gửi lại yêu cầu kèm `replaceOrderId` để đánh dấu đơn cũ thành `expired` và mở đơn mới trong cùng một giao dịch.
- **Luồng thay thế** — Gửi lặp lại hoặc gửi đồng thời yêu cầu thay thế với cùng `replaceOrderId` trả lại cùng một đơn mới duy nhất.
- **Ngoại lệ** — `replaceOrderId` thuộc thành viên khác bị từ chối như không tìm thấy (`404`) và không thay đổi đơn nào.
- **Kết quả** — Tại mỗi thời điểm, mỗi thành viên có tối đa một đơn `vietqr` ở trạng thái `pending`.
- **Kiểm thử liên quan** — [TOPUP-IT-02](testing.md#topup-it-02), [TOPUP-IT-04](testing.md#topup-it-04), [TOPUP-IT-05](testing.md#topup-it-05), [TOPUP-CT-02](testing.md#topup-ct-02).

## UC-TOPUP-03 — Xem mã VietQR và chờ thanh toán

- **Tác nhân** — Thành viên đã đăng nhập (chủ đơn).
- **Điều kiện trước** — Thành viên có đơn nạp hợp lệ và mở `/billing/topups/{id}`.
- **Luồng chính** — Giao diện gọi `GET /api/v1/billing/topups/{id}` hiển thị mã VietQR giả lập (ngân hàng `999999`, tài khoản `0000000000`), mã chuyển khoản sao chép được, dấu cảnh báo «THỬ NGHIỆM – KHÔNG CHUYỂN TIỀN», bộ đếm ngược dựa trên giờ máy chủ (`serverTime`, `expiresAt`) và tự động hỏi lại trạng thái đơn định kỳ.
- **Luồng thay thế** — Nếu ảnh QR không vẽ được, thông tin tài khoản và mã chuyển khoản vẫn hiển thị đầy đủ để sao chép. Đếm ngược chỉ phát thông báo trình đọc màn hình ở các mốc chính thay vì từng giây.
- **Ngoại lệ** — Mở đơn của thành viên khác hoặc mã không tồn tại trả `404` (`topup_order_not_found`); công tắc tắt trả `503`; mất kết nối mạng hoặc quá hạn 1 phút hỏi tiếp hiển thị trạng thái tương ứng.
- **Kết quả** — Thành viên theo dõi được hạn thanh toán và trạng thái thời gian thực của đơn.
- **Kiểm thử liên quan** — [TOPUP-IT-05](testing.md#topup-it-05), [TOPUP-UT-01](testing.md#topup-ut-01), [TOPUP-UT-02](testing.md#topup-ut-02), [TOPUP-CT-03](testing.md#topup-ct-03), [TOPUP-CT-06](testing.md#topup-ct-06).

## UC-TOPUP-04 — Mô phỏng thông báo ngân hàng

- **Tác nhân** — Thành viên đã đăng nhập (chủ đơn trong môi trường `dev` bật mô phỏng).
- **Điều kiện trước** — Thành viên đang mở màn hình thanh toán của chính mình và công tắc mô phỏng đang bật.
- **Luồng chính** — Thành viên chọn một kịch bản (`exact`, `short`, `over`, `wrong_content`, `resend_last`) trên bảng thử để gửi `POST /api/v1/billing/topups/{id}/simulated-notices` (`{kind}`). `NoticeIntake` phân tích thông báo dạng SePay webhook (`BankNotice`), tìm mã chuyển khoản trong nội dung (không phân biệt hoa thường), lưu hộp thư đến `payment_webhook_event` và gọi sổ thanh toán (`LedgerApplier`) áp dụng ngay để trả lại đơn mới nhất kèm `outcome` (`paid`, `amount_mismatch`, `not_matched`, `already_processed`, `already_paid`, `pending`).
- **Luồng thay thế** — Thông báo `exact` gửi cho đơn đã hết hạn hoặc đã bị thay vẫn tất toán thành công với `late: true`. Sau khi đơn đã trả, bảng thử trên giao diện chỉ giữ lại nút `resend_last`.
- **Ngoại lệ** — Gửi `resend_last` khi đơn chưa từng có thông báo khớp trả `409` (`no_notice_to_resend`); `kind` lạ bị từ chối `400`; thao tác trên đơn người khác bị từ chối `404`; nội dung chứa mã của hai đơn không khớp đơn nào (`not_matched`, ghi `rejected` `no_matching_order`).
- **Kết quả** — Đơn chuyển sang `succeeded` khi khớp đúng mã chuyển khoản và đúng số tiền, phát sự kiện `PaymentStatusChangedEvent` sau commit.
- **Kiểm thử liên quan** — [TOPUP-IT-06](testing.md#topup-it-06), [TOPUP-IT-07](testing.md#topup-it-07), [TOPUP-IT-08](testing.md#topup-it-08), [TOPUP-IT-11](testing.md#topup-it-11), [TOPUP-UT-03](testing.md#topup-ut-03), [TOPUP-CT-04](testing.md#topup-ct-04).

## UC-TOPUP-05 — Xem credit đã vào ví

- **Tác nhân** — Thành viên đã đăng nhập (chủ đơn).
- **Điều kiện trước** — Đơn nạp đã chuyển sang trạng thái `succeeded` và `TopupCreditListener` nhận sự kiện `PaymentStatusChangedEvent`.
- **Luồng chính** — Sau commit giao dịch thanh toán, `TopupCreditListener` chèn đúng một dòng `topup` vào `credit_ledger` (`source_kind='payment'`, `source_id=paymentId`) và cộng `credit_wallet` (tạo ví nếu chưa có) trong một câu lệnh SQL nguyên tử với `ON CONFLICT DO NOTHING`. Màn hình thanh toán hỏi định kỳ `GET /api/v1/credits/topups/{paymentId}` và chuyển sang thông báo hoàn tất kèm số dư mới ngay khi `credited: true`.
- **Luồng thay thế** — Sự kiện lỗi được thử lại tối đa 8 lần; sự kiện gửi trùng hoặc xử lý đồng thời nhiều luồng không bao giờ cộng thêm credit. Credit nạp thành công vẫn được cộng kể cả khi công tắc credit tắt, và được tính vào tổng `granted`. Đơn mở khi đang có gói nhưng trả sau khi kỳ kết thúc vẫn được cộng credit.
- **Ngoại lệ** — `GET /api/v1/credits/topups/{paymentId}` trả `503` khi `FLOWCORTEX_CREDITS_ENABLED=false`; thành viên khác không đọc được trạng thái cộng credit của đơn không thuộc mình.
- **Kết quả** — Ví thành viên nhận chính xác số credit của đơn đúng một lần duy nhất.
- **Kiểm thử liên quan** — [TOPUP-IT-02](testing.md#topup-it-02), [TOPUP-IT-09](testing.md#topup-it-09), [TOPUP-IT-14](testing.md#topup-it-14), [TOPUP-CT-04](testing.md#topup-ct-04).

## UC-TOPUP-06 — Xem đơn trong lịch sử thanh toán

- **Tác nhân** — Thành viên đã đăng nhập.
- **Điều kiện trước** — Thành viên mở danh sách hoặc chi tiết lịch sử thanh toán của mình.
- **Luồng chính** — API lịch sử trả về thêm các trường `credits`, `simulated`, `expiresAt`, `late`. Đơn `pending` đã quá hạn hiển thị là `expired`; đơn đang mở khi công tắc bật có liên kết quay về màn hình thanh toán `/billing/topups/{id}`.
- **Luồng thay thế** — Khi công tắc mô phỏng tắt, lịch sử không hiển thị liên kết quay lại màn hình thanh toán. Đơn mô phỏng không hiển thị tùy chọn hoàn tiền.
- **Ngoại lệ** — Gọi API kiểm tra điều kiện hoàn tiền cho đơn mô phỏng trả `refusal: simulated_payment`; gửi yêu cầu hoàn tiền trả `409` (`refund_not_eligible`), không lưu yêu cầu và không tiêu tốn lượt hoàn tiền.
- **Kết quả** — Thành viên theo dõi được toàn bộ đơn nạp mô phỏng (đang mở, thành công, trả muộn, hết hạn) mà không nhầm lẫn với giao dịch tiền thật.
- **Kiểm thử liên quan** — [TOPUP-IT-10](testing.md#topup-it-10), [TOPUP-IT-13](testing.md#topup-it-13), [TOPUP-UT-06](testing.md#topup-ut-06), [TOPUP-CT-05](testing.md#topup-ct-05).

## UC-TOPUP-07 — Bật mô phỏng (dev)

- **Tác nhân** — Người vận hành môi trường `dev`.
- **Điều kiện trước** — Cấu hình biến môi trường trước khi khởi động máy chủ backend.
- **Luồng chính** — Người vận hành đặt `SPRING_PROFILES_ACTIVE` chứa `dev`, `FLOWCORTEX_BILLING_VIETQR_SIMULATION_ENABLED=true`, `FLOWCORTEX_CREDITS_ENABLED=true` và tùy chọn `FLOWCORTEX_BILLING_VIETQR_ORDER_LIFETIME` (mặc định `PT15M`, dương). Máy chủ khởi động đăng ký bean nhà cung cấp `vietqr`, mở 3 tuyến đơn nạp và phát cờ `simulatedTopups: true` qua `GET /api/v1/features`.
- **Luồng thay thế** — Khi tắt công tắc, 3 tuyến đơn nạp trả `503` nhưng thông báo đã lưu trước đó vẫn được bộ áp dụng xử lý nốt đúng một lần.
- **Ngoại lệ** — Bật `FLOWCORTEX_BILLING_VIETQR_SIMULATION_ENABLED=true` khi không có profile `dev` hoặc đặt thời hạn `<= 0` khiến máy chủ từ chối khởi động ngay và nêu rõ tên biến lỗi.
- **Kết quả** — Tính năng mô phỏng được khóa chặt trong môi trường phát triển, không thể vô tình bật trên production.
- **Kiểm thử liên quan** — [TOPUP-IT-12](testing.md#topup-it-12), [TOPUP-UT-04](testing.md#topup-ut-04).

## Bật tính năng

Cần cả hai điều kiện:

1. `FLOWCORTEX_BILLING_VIETQR_SIMULATION_ENABLED=true` (thuộc tính `flowcortex.billing.vietqr-simulation.enabled`, mặc định `false`).
2. Profile `dev` đang hoạt động (`SPRING_PROFILES_ACTIVE` có `dev`). Bật công tắc mà thiếu `dev` thì máy chủ không khởi động và nêu tên biến.

Màn hình nạp còn cần credit được bật (`FLOWCORTEX_CREDITS_ENABLED=true`): giao diện chỉ coi là có nạp credit khi `GET /api/v1/features` trả cả `credits: true` và `simulatedTopups: true`. `simulatedTopups` chỉ đọc từ biến môi trường.

`FLOWCORTEX_BILLING_VIETQR_ORDER_LIFETIME` (mặc định `PT15M`, phải lớn hơn 0) là thời gian một đơn còn mở. Các bước chạy thử ở [hướng dẫn cài đặt cục bộ](../../../LOCAL_SETUP.md#trying-the-simulated-credit-top-up).

Công tắc tắt thì ba tuyến đơn nạp trả `503` `feature.turnedOff`, không có dòng nào được ghi và bean nhà cung cấp `vietqr` không tồn tại. Thông báo đã lưu khi công tắc còn bật vẫn được sổ thanh toán áp dụng một lần, như mọi khoản tiền đã nhận; chỉ các tuyến tạo thông báo bị đóng. Màn hình thanh toán hiện trạng thái tắt và lịch sử không dẫn về nó.

## Ba gói đang bán

| Gói | Credit | Giá (VND) |
|---|---|---|
| Nạp 10.000 Điểm | 10.000 | 60.000 |
| Nạp 50.000 Điểm | 50.000 | 300.000 |
| Nạp 100.000 Điểm | 100.000 | 600.000 |

Migration `V2026.12.23.050__vietqr_topup.sql` thêm ba gói này và ngừng bán tám gói cũ (dòng vẫn được giữ). Vì vậy **ở mọi môi trường đã chạy migration, `GET /api/v1/billing/topup-packages` công khai trả ba gói mới, kể cả khi công tắc tắt**. Khi đó trang nạp vẫn hiện giá, nút mua ghi «Sắp mở bán» và không bấm được. Tên và mô tả tiếng Việt dùng chữ «Điểm» từ migration `V2026.12.23.975__topup_package_points_wording.sql`; đơn đã mở trước đó giữ tên cũ.

## Điều gì xảy ra với từng thông báo

Bảng thử gọi `POST /api/v1/billing/topups/{id}/simulated-notices` với `{kind}`. Câu trả lời là đơn sau thông báo cộng `outcome`.

| Trường hợp | `kind` | Kết quả |
|---|---|---|
| Đúng số tiền | `exact` | `paid`; đơn `succeeded`; credit được cộng một lần |
| Thiếu 5.000 VND | `short` | `amount_mismatch`; đơn vẫn `pending`, không cộng credit; đơn hiện số đã nhận và số cần trả cho đến khi được trả |
| Thừa 10.000 VND | `over` | như trên; các lần chuyển không được cộng dồn |
| Đúng tiền, sai nội dung | `wrong_content` | `not_matched`; lưu dòng `rejected` `no_matching_order` làm bằng chứng; đơn không đổi |
| Gửi lại thông báo gần nhất | `resend_last` | `already_processed`, không đổi gì. Đơn chưa có thông báo nào gắn với nó (kể cả khi chỉ gửi `wrong_content`) trả `409` `no_notice_to_resend` |
| Trả lần hai (mã giao dịch mới) | `exact` trên đơn đã trả | `already_paid`; số dư không đổi |
| Trả muộn đơn đã hết hạn | `exact` | `paid`, đơn `succeeded` và `late: true`, credit được cộng |
| Trả đơn đã bị thay | `exact` | như trả muộn; đơn mới hơn vẫn mở |

`outcome: pending` nghĩa là thông báo đã lưu nhưng chưa được quyết định; bộ áp dụng chạy định kỳ sẽ xử lý tiếp. Khi đơn đã trả, bảng thử trên giao diện chỉ còn `resend_last`; API vẫn nhận các `kind` khác.

Khớp thông báo với đơn chỉ dựa vào mã chuyển khoản tìm thấy ở bất kỳ đâu trong nội dung (không phân biệt hoa thường), không dựa vào số tiền. Nội dung chứa mã của hai đơn thì không khớp đơn nào. Đơn được coi là trả muộn khi giờ ngân hàng ghi trong thông báo (tính đến giây) sau `expiresAt`.

Đơn chưa trả được hiện là `expired` ngay khi hết hạn. Trạng thái lưu chuyển thành `expired` sau đó qua đối soát thanh toán, hoặc ngay khi thành viên mở đơn khác. Hết hạn không ghi giờ của nhà cung cấp, nên thông báo đã nhận trước hạn mà áp dụng sau đó vẫn trả được đơn.

## Cộng credit đúng một lần

Sổ thanh toán phát `PaymentStatusChangedEvent` (có `credits` của đơn). `TopupCreditListener` của module `credit` chạy sau khi giao dịch thanh toán commit: với `kind` là `topup`, trạng thái `succeeded` và có `credits`, một câu lệnh ghi dòng `credit_ledger` loại `topup` (`source_kind = 'payment'`, `source_id` là mã đơn) rồi cộng ví, tạo ví nếu chưa có. Chỉ mục duy nhất trên `source_id` của loại `topup` làm cho sự kiện gửi lại không cộng thêm. Credit đã mua được cộng kể cả khi công tắc credit đang tắt, và được tính vào tổng `granted`. Sự kiện lỗi được thử lại, tối đa 8 lần.

## Khoản cần kiểm tra

Quản trị viên có quyền `payment.review.view` xem các khoản mà hệ thống không tự xử lý được. Quyền này chưa gán sẵn cho vai trò nào; quản trị viên cấp cao có mọi quyền.

- **Nơi xem** — Trang **Thanh toán cần kiểm tra** (`/payment-reviews`) đọc `GET /api/v1/admin/payment-reviews`, mới nhất trước.
- **Lý do** — `paid_after_close`: tiền đến sau khi thanh toán đã thất bại. `partial_refund`: hoàn tiền một phần. `refund_before_payment`: hoàn tiền đến trước thanh toán. `plan_not_applicable`: tiền mua gói đến khi gói cùng bậc hoặc cao hơn đang chạy. VietQR mô phỏng chỉ tạo ra lý do cuối.
- **Chỉ để xem** — Danh sách không đổi credit và chưa có nút đánh dấu đã xử lý. Mỗi lần hoàn tiền có một dòng riêng; cùng một lần hoàn được báo lại không thêm dòng.

Kiểm thử liên quan: [`ReviewReasonTest`](../../../backend/modules/billing/src/test/java/com/flowcortex/billing/ledger/ReviewReasonTest.java), [`PaymentReviewsAdminControllerWebTest`](../../../backend/modules/billing/src/test/java/com/flowcortex/billing/ledger/PaymentReviewsAdminControllerWebTest.java), [`PlanPurchaseIT`](../../../backend/boot/app/src/test/java/com/flowcortex/app/billing/PlanPurchaseIT.java), [`PaymentReviewsPage.test.tsx`](../../../admin/src/features/paymentReviews/PaymentReviewsPage.test.tsx).

## Ngoài phạm vi

- Gia hạn gói và xóa credit gói khi hết kỳ: cho đến khi có phần đó, credit của gói vẫn tiêu được sau khi kỳ kết thúc.
- Dịch vụ thông báo ngân hàng thật và tuyến callback công khai cho nó.
- Hoàn tiền và hủy đơn.
- Hạn dùng của credit đã mua (không màn hình nào hứa thời hạn).
- Thay đổi ở MoMo.
- Chưa thử quét mã bằng ứng dụng ngân hàng thật.

## Sơ đồ use case

![Use case nạp credit](diagrams/images/use-case.svg)

[Nguồn PlantUML](diagrams/source/use-case.puml)

## Sơ đồ hoạt động

![Hoạt động nạp credit](diagrams/images/activity.svg)

[Nguồn PlantUML](diagrams/source/activity.puml)

## Sơ đồ tuần tự

![Trình tự nạp credit](diagrams/images/sequence.svg)

Thông báo mô phỏng đi qua hộp thư đến `payment_webhook_event`, sổ thanh toán `payment_transaction`, sự kiện sau commit và `TopupCreditListener` để cộng ví đúng một lần. [Nguồn PlantUML](diagrams/source/sequence.puml) · [ADR-0013](../../ADR.md#adr-0013--payment-gateway)

## Sơ đồ lớp miền

![Các lớp miền của tính năng nạp credit VietQR](diagrams/images/domain-class.svg)

Sơ đồ mô tả gói nạp (`CatalogueReader.TopupRow`), thông báo ngân hàng (`BankNotice`), lý do chờ kiểm tra (`ReviewReason`), sự kiện chuyển trạng thái (`PaymentStatusChangedEvent`), bộ lắng nghe cộng credit (`TopupCreditListener`), bút toán sổ cái (`CreditLedgerEntry`) và ví (`CreditWallet`). [Nguồn PlantUML](diagrams/source/domain-class.puml) · [ERD](../../ERD.md#nạp-credit-bằng-vietqr-mô-phỏng-v20261223050)

## Kiểm thử

Danh mục chi tiết từng ca kiểm thử Unit, Component, Integration và Thủ công nằm tại [testing.md](testing.md):

- **Unit test (backend):** [TOPUP-UT-01](testing.md#topup-ut-01) đến [TOPUP-UT-06](testing.md#topup-ut-06).
- **Component test (frontend):** [TOPUP-CT-01](testing.md#topup-ct-01) đến [TOPUP-CT-06](testing.md#topup-ct-06).
- **Integration test (backend):** [TOPUP-IT-01](testing.md#topup-it-01) đến [TOPUP-IT-14](testing.md#topup-it-14).
- **Nghiệm thu thủ công:** [TOPUP-MT-01](testing.md#topup-mt-01), [TOPUP-MT-02](testing.md#topup-mt-02).
