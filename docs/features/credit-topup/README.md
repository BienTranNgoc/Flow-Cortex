# Nạp credit

Thành viên chọn gói credit tại `/billing/topup`, thanh toán, rồi xem kết quả tại `/billing/return`. Credit của một thanh toán chỉ được cộng một lần.

Hiện chỉ có cổng thanh toán thử nối với luồng này: đơn hàng được thanh toán không có tiền thật. MoMo chưa được dùng để nạp credit.

## Bật tính năng

| Biến | Mặc định | Ý nghĩa |
|---|---|---|
| `FLOWCORTEX_BILLING_CHECKOUT_ENABLED` | `false` | Cho mở đơn hàng. Cần credit và cổng thử cùng bật, nếu không ứng dụng từ chối khởi động. |
| `FLOWCORTEX_BILLING_CHECKOUT_ORDER_TTL` | `PT15M` | Thời gian chờ thanh toán của một đơn, từ 5 phút đến 24 giờ. |
| `FLOWCORTEX_BILLING_TEST_GATEWAY_ENABLED` | `false` | Bật cổng thử. |
| `FLOWCORTEX_CREDITS_ENABLED` | `false` | Bật credit. |

Cổng thử cộng credit mà không thu tiền. Ứng dụng từ chối khởi động khi cổng thử bật mà profile đang chạy không phải `dev`, `test` hoặc `staging`. Profile `default` của bản triển khai cũng bị từ chối.

Khi nạp credit tắt, tab **Nạp Credit** bị ẩn, trang `/billing/topup` báo tính năng đang tắt và API mở đơn trả `503`. Đơn đã mở vẫn đọc được.

## UC-TOPUP-01 — Nạp credit

- **Tác nhân** — Thành viên đã đăng nhập.
- **Luồng chính** — Chọn gói, thanh toán tại trang của cổng, quay về trang kết quả. Trang kết quả đọc trạng thái từ máy chủ và tự cập nhật đến khi credit vào ví. Khoản thanh toán có trong **Lịch sử thanh toán**, credit có trong **Sổ Credit**.
- **Giá** — Lấy từ danh mục gói tại máy chủ. Yêu cầu chỉ gửi mã gói và khóa lặp lại.
- **Một đơn đang mở** — Mỗi thành viên có tối đa một đơn chờ thanh toán cho mỗi gói. Lần thử sau dùng tiếp đơn đó. Nếu giá hoặc số credit của gói đã đổi, đơn cũ được đóng và đơn mới được mở.
- **Khóa lặp lại** — Gửi lại cùng khóa trả đơn đã mở. Dùng khóa đó cho gói khác trả `409` `idempotency_key_reused`.
- **Giới hạn** — Tối đa 10 lần mở đơn mỗi phút, vượt quá trả `429`.
- **Không thành công** — Thanh toán lỗi, bị hủy hoặc hết hạn không cộng credit. Trang kết quả có liên kết **Nạp lại**.
- **Đơn của người khác** — Trả `404`, giống đơn không tồn tại.

Trạng thái của đơn gồm `WAITING`, `PAID`, `FAILED`, `CANCELLED`, `EXPIRED` và `REFUNDED`. Trường `credited` cho biết ví đã phản ánh trạng thái đó chưa. Trang kết quả bỏ qua mọi tham số khác trên địa chỉ ngoài mã đơn.

## UC-TOPUP-02 — Trả lời tại cổng thử

- **Tác nhân** — Chủ đơn hàng.
- **Luồng chính** — Trang `/billing/test-gateway/{mã đơn}` ghi rõ đây là thanh toán thử, không có tiền thật, và có ba nút: thanh toán, thanh toán lỗi, hủy. Cổng ký câu trả lời rồi gửi vào cùng hộp nhận thông báo mà nhà cung cấp thật dùng. Chữ ký, mã đơn và số tiền được kiểm tra trước khi áp dụng.
- **Câu trả lời đầu tiên có hiệu lực** — Câu trả lời sau của cùng đơn không thay đổi gì. Đơn đã đóng trả `409` `checkout_order_closed`.

## Cộng và thu hồi credit

- **Cộng một lần** — Dòng `purchase` duy nhất theo mã thanh toán. Dòng sổ cái và số dư ví nằm trong một giao dịch.
- **Sự kiện bền** — Thay đổi trạng thái thanh toán được lưu trước khi xử lý, nên khởi động lại không làm mất. Sự kiện lặp hoặc đến muộn không đổi gì, vì xử lý luôn theo trạng thái hiện tại của thanh toán.
- **Đối soát** — Tác vụ `credit.paid-topup-reconcile` chạy mỗi 5 phút và hoàn tất các đơn đã đổi trạng thái hơn 2 phút mà ví chưa phản ánh.
- **Thu hồi** — Thanh toán bị hoàn toàn bộ hoặc tranh chấp thì credit bị thu hồi, tối đa bằng số dư. Phần thiếu ghi vào `credit_purchase_reversal.shortfall`; ví không bao giờ âm.
- **Hoàn tiền một phần** — Hệ thống không tự thu hồi credit mà ghi lỗi `partial_refund_needs_person` vào nhật ký để người vận hành xử lý.

## Sơ đồ use case

![Use case nạp credit](diagrams/images/use-case.svg)

[Nguồn PlantUML](diagrams/source/use-case.puml)

## Sơ đồ hoạt động

![Hoạt động nạp credit](diagrams/images/activity.svg)

[Nguồn PlantUML](diagrams/source/activity.puml) · [ERD](../../ERD.md)

## Ca kiểm thử

| Ca | Kiểm thử |
|---|---|
| Luồng đầy đủ, lịch sử và sổ credit | [`aPaidOrderAddsItsCreditOnceAndTheHistoryShowsIt`](../../../backend/boot/app/src/test/java/com/flowcortex/app/billing/TopupCheckoutIT.java) |
| Hai câu trả lời cùng lúc | `twoAnswersForOnePaymentAtOnceAddTheCreditOnce`, `settlingOnePaymentFromSeveralThreadsAddsTheCreditOnce` (cùng tệp) |
| Sự kiện chạy lại sau khi khởi động lại | `anEventLeftBehindByARestartIsReplayedAndASecondReplayChangesNothing` (cùng tệp) |
| Đối soát đơn đã trả tiền mà thiếu credit | `theReconcileJobCompletesAPaidOrderWithoutCredit` (cùng tệp) |
| Thu hồi và phần thiếu | `aReversalTakesAtMostTheBalanceAndRecordsTheShortfallOnce` (cùng tệp) |
| Thanh toán lỗi, bị hủy | `aFailedOrCancelledPaymentAddsNothingAndAnotherAttemptOpensANewOrder` (cùng tệp) |
| Sai số tiền hoặc sai chữ ký | `anAnswerForAnotherAmountOrWithABadSignatureMovesNothing` (cùng tệp) |
| Đơn của người khác, chưa đăng nhập | `anotherMembersOrderIsNotFoundOnEveryRoute` (cùng tệp) |
| Một đơn đang mở, khóa lặp lại | `oneOpenOrderPerMemberAndPackageHoweverManyAttempts` (cùng tệp) |
| Giá không lấy từ yêu cầu | `thePriceIsNeverTakenFromTheRequestAndAnUnknownPackageOpensNothing` (cùng tệp) |
| Hết hạn | `anUnpaidOrderExpiresAndTheReconcilerClosesItsPayment` (cùng tệp) |
| Giới hạn số lần mở đơn | `theEleventhAttemptInAMinuteIsRefused` (cùng tệp) |
| Tính năng tắt; production từ chối cổng thử | [`TopupCheckoutSwitchedOffIT`](../../../backend/boot/app/src/test/java/com/flowcortex/app/billing/TopupCheckoutSwitchedOffIT.java) |
| Quy tắc mở đơn và chữ ký của cổng thử | [`CheckoutsTest`](../../../backend/modules/billing/src/test/java/com/flowcortex/billing/checkout/CheckoutsTest.java), [`TestGatewayTest`](../../../backend/modules/billing/src/test/java/com/flowcortex/billing/testgateway/TestGatewayTest.java) |
| Ba trang của thành viên | [`checkout.test.tsx`](../../../frontend/src/features/billing/checkout.test.tsx) |
