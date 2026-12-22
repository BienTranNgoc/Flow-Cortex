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
- **Đơn đã đóng** — Đơn bị đóng trước khi tiền đến không trả được nữa: trang của cổng báo đơn đã đóng. Nếu tiền vẫn đến, hệ thống không cộng credit, đơn chuyển sang `HELD` và khoản đó vào danh sách ở UC-TOPUP-05. Khi đơn cũ đã có câu trả lời đang chờ áp dụng, hệ thống dùng tiếp đơn đó thay vì đóng.
- **Khóa lặp lại** — Gửi lại cùng khóa trả đơn đã mở. Dùng khóa đó cho gói khác trả `409` `idempotency_key_reused`. Trang nạp credit chỉ giữ khóa khi chưa nhận được câu trả lời của máy chủ; sau một lần bị từ chối, lần thử tiếp theo dùng khóa mới.
- **Giới hạn** — Tối đa 10 lần mở đơn mỗi phút, vượt quá trả `429`.
- **Không thành công** — Thanh toán lỗi, bị hủy hoặc hết hạn không cộng credit. Trang kết quả có liên kết **Nạp lại**.
- **Đơn của người khác** — Trả `404`, giống đơn không tồn tại.

Trạng thái của đơn gồm `WAITING`, `PAID`, `FAILED`, `CANCELLED`, `EXPIRED`, `REFUNDED`, `HELD` và `HELD_REFUNDED` (đơn đang giữ được hoàn tiền; chưa từng cộng credit nên không có gì để thu hồi). Trường `credited` cho biết ví đã phản ánh trạng thái đó chưa. Trang kết quả bỏ qua mọi tham số khác trên địa chỉ ngoài mã đơn, và chỉ gọi API khi mã đơn đúng dạng `fc_`.

## UC-TOPUP-02 — Trả lời tại cổng thử

- **Tác nhân** — Chủ đơn hàng.
- **Luồng chính** — Trang `/billing/test-gateway/{mã đơn}` ghi rõ đây là thanh toán thử, không có tiền thật, và có ba nút: thanh toán, thanh toán lỗi, hủy. Cổng ký câu trả lời rồi gửi vào cùng hộp nhận thông báo mà nhà cung cấp thật dùng. Chữ ký, mã đơn và số tiền được kiểm tra trước khi áp dụng.
- **Câu trả lời đầu tiên có hiệu lực** — Câu trả lời sau của cùng đơn không thay đổi gì. Đơn đã đóng trả `409` `checkout_order_closed`.

## UC-TOPUP-03 — Xem bảng giá

- **Tác nhân** — Thành viên đã đăng nhập, tại `/pricing`.
- **Luồng chính** — Trang hiển thị các gói thuê bao và gói credit có trong danh mục, kèm giá tháng và giá năm khi gói có. Nút của gói credit mở đơn như UC-TOPUP-01.
- **Chưa mở bán** — Gói thuê bao chưa mua được nên nút ghi rõ chưa mở. Gói credit cũng vậy khi nạp credit đang tắt.

## UC-TOPUP-04 — Xem khoản thanh toán và điều khoản

- **Tác nhân** — Chủ khoản thanh toán. Khoản của người khác trả `404`.
- **Chi tiết** — `/billing/transactions/{mã}` hiển thị số credit của đơn, tình trạng credit (đang chờ, đã cộng, đã thu hồi, đang giữ) và các mốc thanh toán, gồm cả hoàn tiền và tranh chấp.
- **Điều khoản** — `/billing/transactions/{mã}/terms` hiển thị đúng phiên bản điều khoản đã áp dụng lúc mua.

## UC-TOPUP-05 — Xem khoản cần kiểm tra

- **Tác nhân** — Quản trị viên có quyền `payment.review.view`. Quyền này chưa gán sẵn cho vai trò nào; quản trị viên cấp cao có mọi quyền.
- **Luồng chính** — Trang **Thanh toán cần kiểm tra** (`/payment-reviews`) đọc `GET /api/v1/admin/payment-reviews`, mới nhất trước.
- **Lý do** — `paid_after_close`: tiền đến sau khi đơn đã đóng. `partial_refund`: hoàn tiền một phần. `refund_before_payment`: hoàn tiền đến trước thanh toán.
- **Chỉ để xem** — Danh sách không đổi credit và chưa có nút đánh dấu đã xử lý. Mỗi lần hoàn tiền có một dòng riêng kèm số tiền; cùng một lần hoàn được báo lại không thêm dòng. Tiền đến muộn có một dòng cho mỗi khoản thanh toán.
- **Thanh toán đến sau khoản hoàn sớm** — Không được cộng credit, dù qua thông báo, thông báo lặp hay tác vụ đối soát. Đơn ở `HELD` và chờ người xử lý.
- **Tiền đến sau khi đơn đã thất bại** — Đơn chuyển sang `HELD`, thành viên không còn thấy **Nạp lại**.

## Cộng và thu hồi credit

- **Cộng một lần** — Dòng `purchase` duy nhất theo mã thanh toán. Dòng sổ cái và số dư ví nằm trong một giao dịch.
- **Sự kiện bền** — Thay đổi trạng thái thanh toán được lưu trước khi xử lý, nên khởi động lại không làm mất. Sự kiện lặp hoặc đến muộn không đổi gì, vì xử lý luôn theo trạng thái hiện tại của thanh toán.
- **Đối soát** — Tác vụ `credit.paid-topup-reconcile` chạy mỗi 5 phút và hoàn tất các đơn đã đổi trạng thái hơn 2 phút mà ví chưa phản ánh.
- **Thu hồi** — Thanh toán bị hoàn toàn bộ hoặc tranh chấp thì credit bị thu hồi, tối đa bằng số dư. Phần thiếu ghi vào `credit_purchase_reversal.shortfall`; ví không bao giờ âm.
- **Hoàn tiền một phần** — Hệ thống không tự thu hồi credit mà lưu khoản đó vào danh sách ở UC-TOPUP-05.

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
| Đơn đổi giá không trả được, tiền đến muộn được giữ lại | `aRepricedOrderCanNoLongerBePaidAndMoneyThatStillArrivesWaitsForAPerson`, `anOrderWhoseAnswerIsStillToBeAppliedIsContinuedWhenThePriceChanges`, `aPaidOrderReplacedByTheNextPurchaseKeepsItsCredit` (`TopupCheckoutIT`) |
| Hoàn một phần, hoàn trước thanh toán, quyền xem | `aPartialRefundChangesNoCreditAndAnAdminFindsIt`, `eachPartialRefundLeavesItsOwnRecordWithItsAmount`, `aPaymentWhoseRefundArrivedFirstIsHeldAndNeverCredited`, `aHeldOrderRefundedLaterTakesNoCreditBack`, `lateMoneyForAFailedOrderIsShownAsHeldToTheMember` (`TopupCheckoutIT`), [`ReviewReasonTest`](../../../backend/modules/billing/src/test/java/com/flowcortex/billing/ledger/ReviewReasonTest.java) |
| Trang quản trị | [`PaymentReviewsPage.test.tsx`](../../../admin/src/features/paymentReviews/PaymentReviewsPage.test.tsx) |
| Bản triển khai AWS tắt cả hai cờ | [`AwsComposeFlagsTest`](../../../backend/modules/billing/src/test/java/com/flowcortex/billing/checkout/AwsComposeFlagsTest.java) |
| Mở đơn, khóa lặp lại và trang kết quả | [`checkout.test.tsx`](../../../frontend/src/features/billing/checkout.test.tsx) |
| Bảng giá | [`PricingPage.test.tsx`](../../../frontend/src/features/billing/PricingPage.test.tsx) |
| Chi tiết thanh toán và điều khoản | [`paymentHistory.test.tsx`](../../../frontend/src/features/billing/paymentHistory.test.tsx) |
