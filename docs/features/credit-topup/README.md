# Nạp credit bằng VietQR mô phỏng

**Đây là mô phỏng: không có ngân hàng và không có tiền.** Thành viên mở đơn nạp, thấy mã VietQR của đơn, rồi tự bấm một "thông báo ngân hàng" giả cho chính đơn đó. Thông báo đi qua sổ thanh toán như một callback của nhà cung cấp, và đơn đã trả được cộng credit vào ví đúng một lần. Trong môi trường bật tính năng, thành viên nào cũng tự đánh dấu được đơn của mình là đã trả, nên nó chỉ chạy được với profile `dev`.

Phần máy chủ nằm trong `backend/modules/billing/` (gói `vietqr`) và `backend/modules/credit/`. Phần giao diện nằm trong `frontend/src/features/billing/`.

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

## Luồng của thành viên

- **Cần gói trả phí.** Chỉ thành viên đang có [gói tháng](../plan-catalogue/README.md#mua-và-nâng-cấp) đang chạy mới mở được đơn nạp; người khác nhận `409` `topup_requires_active_plan` và không có đơn nào được lưu. Trang nạp vẫn hiện các gói nhưng không chọn được, nói rõ cần gói trả phí, credit đã mua vẫn tiêu được và dẫn sang trang gói. Đơn mở trong kỳ mà trả sau khi kỳ kết thúc vẫn được cộng.
- **Mở đơn** (`POST /api/v1/billing/topups` với `{packageId, replaceOrderId?}`). Giá, credit, mã chuyển khoản và hạn do máy chủ quyết định và không đổi khi catalogue đổi sau đó. Tuyến này chịu cổng khu vực thanh toán (`403` khi `enforce`). Gói không bán trả `404` `topup_package_not_found`.
- **Một đơn mở mỗi thành viên.** Chọn lại cùng gói thì nhận lại đơn đang mở. Chọn gói khác nhận `409` `open_order_exists` kèm `orderId`, `description`, `amount`, `expiresAt`; gửi lại với `replaceOrderId` là đơn đó thì đơn cũ thành `expired` ngay và đơn mới được mở trong cùng giao dịch. Đơn đã quá hạn nhường chỗ mà không hỏi.
- **Thanh toán** (`GET /api/v1/billing/topups/{id}`, chỉ đơn của mình, còn lại `404` `topup_order_not_found`). Đơn có mã VietQR (ngân hàng `999999`, tài khoản `0000000000`, không phải ngân hàng thật), mã chuyển khoản `FC` cộng 10 ký tự, và giờ máy chủ để đếm ngược. Màn hình luôn hiện dấu "THỬ NGHIỆM – KHÔNG CHUYỂN TIỀN" và hỏi lại đơn định kỳ.
- **Kết quả.** Khi đơn đã trả, màn hình gọi `GET /api/v1/credits/topups/{paymentId}` và chỉ báo hoàn tất khi `credited: true`; trước đó nó nói đã nhận tiền và đang cộng credit. Tuyến này trả `503` khi credit tắt.
- **Lịch sử.** Danh sách và chi tiết thanh toán có thêm `credits`, `simulated`, `expiresAt`, `late`. Đơn `pending` quá hạn được trả là `expired`. Đơn mô phỏng không có mục hoàn tiền; qua API, hỏi điều kiện trả `refusal: simulated_payment` và gửi yêu cầu nhận `409` `refund_not_eligible`, không lưu yêu cầu và không mất lượt.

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

Bảng này nói về đơn nạp. Đơn gói dùng cùng các thông báo; gói được áp dụng ra sao xem [mua và nâng cấp](../plan-catalogue/README.md#mua-và-nâng-cấp).

`outcome: pending` nghĩa là thông báo đã lưu nhưng chưa được quyết định; bộ áp dụng chạy định kỳ sẽ xử lý tiếp. Khi đơn đã trả, bảng thử trên giao diện chỉ còn `resend_last`; API vẫn nhận các `kind` khác.

Khớp thông báo với đơn chỉ dựa vào mã chuyển khoản tìm thấy ở bất kỳ đâu trong nội dung (không phân biệt hoa thường), không dựa vào số tiền. Nội dung chứa mã của hai đơn thì không khớp đơn nào. Đơn được coi là trả muộn khi giờ ngân hàng ghi trong thông báo (tính đến giây) sau `expiresAt`.

Đơn chưa trả được hiện là `expired` ngay khi hết hạn. Trạng thái lưu chuyển thành `expired` sau đó qua đối soát thanh toán, hoặc ngay khi thành viên mở đơn khác. Hết hạn không ghi giờ của nhà cung cấp, nên thông báo đã nhận trước hạn mà áp dụng sau đó vẫn trả được đơn.

## Cộng credit đúng một lần

Sổ thanh toán phát `PaymentStatusChangedEvent` (có `credits` của đơn). `TopupCreditListener` của module `credit` chạy sau khi giao dịch thanh toán commit: với `kind` là `topup`, trạng thái `succeeded` và có `credits`, một câu lệnh ghi dòng `credit_ledger` loại `topup` (`source_kind = 'payment'`, `source_id` là mã đơn) rồi cộng ví, tạo ví nếu chưa có. Chỉ mục duy nhất trên `source_id` của loại `topup` làm cho sự kiện gửi lại không cộng thêm. Credit đã mua được cộng kể cả khi công tắc credit đang tắt, và được tính vào tổng `granted`. Sự kiện lỗi được thử lại, tối đa 8 lần.

## Ngoài phạm vi

- Gia hạn gói, xóa credit gói khi hết kỳ và tua thời gian để thử: thuộc [bảng giá gói tháng](../plan-catalogue/README.md#khi-kỳ-kết-thúc).
- Dịch vụ thông báo ngân hàng thật và tuyến callback công khai cho nó.
- Hoàn tiền và hủy đơn.
- Hạn dùng của credit đã mua (không màn hình nào hứa thời hạn).
- Thay đổi ở MoMo.
- Chưa thử quét mã bằng ứng dụng ngân hàng thật.

## Sơ đồ

### Use case

![Use case nạp credit](diagrams/images/use-case.svg)

[Nguồn PlantUML](diagrams/source/use-case.puml)

### Hoạt động

![Hoạt động nạp credit](diagrams/images/activity.svg)

[Nguồn PlantUML](diagrams/source/activity.puml)

### Trình tự: thông báo, hộp thư đến, sổ thanh toán, sự kiện, ví

![Trình tự nạp credit](diagrams/images/sequence.svg)

[Nguồn PlantUML](diagrams/source/sequence.puml)

Ca kiểm thử: [testing.md](testing.md). Quyết định thiết kế: [ADR-0013](../../ADR.md#adr-0013--payment-gateway). Dữ liệu: [ERD](../../ERD.md#nạp-credit-bằng-vietqr-mô-phỏng-v20261223050).

## Khoản cần kiểm tra

Quản trị viên có quyền `payment.review.view` xem các khoản mà hệ thống không tự xử lý được. Quyền này chưa gán sẵn cho vai trò nào; quản trị viên cấp cao có mọi quyền.

- **Nơi xem** — Trang **Thanh toán cần kiểm tra** (`/payment-reviews`) đọc `GET /api/v1/admin/payment-reviews`, mới nhất trước.
- **Lý do** — `paid_after_close`: tiền đến sau khi thanh toán đã thất bại. `partial_refund`: hoàn tiền một phần. `refund_before_payment`: hoàn tiền đến trước thanh toán. `plan_not_applicable`: tiền mua gói đến khi một gói đang chạy và kỳ tiếp theo đã được mua. VietQR mô phỏng chỉ tạo ra lý do cuối.
- **Chỉ để xem** — Danh sách không đổi credit và chưa có nút đánh dấu đã xử lý. Mỗi lần hoàn tiền có một dòng riêng; cùng một lần hoàn được báo lại không thêm dòng.

Kiểm thử: [`ReviewReasonTest`](../../../backend/modules/billing/src/test/java/com/flowcortex/billing/ledger/ReviewReasonTest.java), [`PaymentReviewsAdminControllerWebTest`](../../../backend/modules/billing/src/test/java/com/flowcortex/billing/ledger/PaymentReviewsAdminControllerWebTest.java), [`PlanPurchaseIT`](../../../backend/boot/app/src/test/java/com/flowcortex/app/billing/PlanPurchaseIT.java), [`PaymentReviewsPage.test.tsx`](../../../admin/src/features/paymentReviews/PaymentReviewsPage.test.tsx).
