# Nạp credit bằng VietQR mô phỏng

**Đây là mô phỏng: không có ngân hàng và không có tiền.** Thành viên mở đơn nạp, thấy mã VietQR của đơn, rồi tự bấm một "thông báo ngân hàng" giả cho chính đơn đó. Thông báo đi qua sổ thanh toán như một callback của nhà cung cấp, và đơn đã trả được cộng credit vào ví đúng một lần. Người dùng được tính năng này tự đánh dấu được đơn của mình là đã trả, nên ngoài profile `dev` chỉ các email trong danh sách cho phép dùng được.

Phần máy chủ nằm trong `backend/modules/billing/` (gói `vietqr`) và `backend/modules/credit/`. Phần giao diện nằm trong `frontend/src/features/billing/`.

## Bật tính năng

Cần cả hai điều kiện:

1. `FLOWCORTEX_BILLING_VIETQR_SIMULATION_ENABLED=true` (thuộc tính `flowcortex.billing.vietqr-simulation.enabled`, mặc định `false`).
2. Người gọi được phép trả:
   - Có profile `dev` (`SPRING_PROFILES_ACTIVE` có `dev`): mọi thành viên; danh sách bị bỏ qua.
   - Không có `dev`: chỉ thành viên có email trong `FLOWCORTEX_BILLING_VIETQR_ALLOWED_EMAILS` (cách nhau bằng dấu phẩy, không phân biệt hoa thường và khoảng trắng hai đầu). Danh sách trống thì không ai dùng được, máy chủ vẫn khởi động. Chỉ liệt kê email **đã đăng ký và đã xác nhận**, vì ai cũng có thể đăng ký lại bằng một địa chỉ chưa xác nhận.

Người không được phép (và khách) thấy đúng như khi công tắc tắt. Trang quản trị vẫn hiện trạng thái của chính công tắc.

Màn hình nạp còn cần credit được bật (`FLOWCORTEX_CREDITS_ENABLED=true`): giao diện chỉ coi là có nạp credit khi `GET /api/v1/features` trả cả `credits: true` và `simulatedTopups: true`. `simulatedTopups` tính theo người gọi; công tắc và danh sách chỉ đọc từ biến môi trường, đổi thì phải khởi động lại.

`FLOWCORTEX_BILLING_VIETQR_ORDER_LIFETIME` (mặc định `PT15M`, phải lớn hơn 0) là thời gian một đơn còn mở. Các bước chạy thử ở [hướng dẫn cài đặt cục bộ](../../../LOCAL_SETUP.md#trying-the-simulated-credit-top-up).

Công tắc tắt thì ba tuyến đơn nạp trả `503` `feature.turnedOff`, không có dòng nào được ghi và bean nhà cung cấp `vietqr` không tồn tại. Thông báo đã lưu khi công tắc còn bật vẫn được sổ thanh toán áp dụng một lần, như mọi khoản tiền đã nhận; chỉ các tuyến tạo thông báo bị đóng. Màn hình thanh toán hiện trạng thái tắt và lịch sử không dẫn về nó.

## Ba gói đang bán

| Gói | Credit | Giá (VND) |
|---|---|---|
| Nạp 10.000 credit | 10.000 | 60.000 |
| Nạp 50.000 credit | 50.000 | 300.000 |
| Nạp 100.000 credit | 100.000 | 600.000 |

Migration `V2026.12.23.050__vietqr_topup.sql` thêm ba gói này và ngừng bán tám gói cũ (dòng vẫn được giữ). Vì vậy **ở mọi môi trường đã chạy migration, `GET /api/v1/billing/topup-packages` công khai trả ba gói mới, kể cả khi công tắc tắt**; chỉ là không trang nào bán chúng.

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

`outcome: pending` nghĩa là thông báo đã lưu nhưng chưa được quyết định; bộ áp dụng chạy định kỳ sẽ xử lý tiếp. Khi đơn đã trả, bảng thử trên giao diện chỉ còn `resend_last`; API vẫn nhận các `kind` khác.

Khớp thông báo với đơn chỉ dựa vào mã chuyển khoản tìm thấy ở bất kỳ đâu trong nội dung (không phân biệt hoa thường), không dựa vào số tiền. Nội dung chứa mã của hai đơn thì không khớp đơn nào. Đơn được coi là trả muộn khi giờ ngân hàng ghi trong thông báo (tính đến giây) sau `expiresAt`.

Đơn chưa trả được hiện là `expired` ngay khi hết hạn. Trạng thái lưu chuyển thành `expired` sau đó qua đối soát thanh toán, hoặc ngay khi thành viên mở đơn khác. Hết hạn không ghi giờ của nhà cung cấp, nên thông báo đã nhận trước hạn mà áp dụng sau đó vẫn trả được đơn.

## Cộng credit đúng một lần

Sổ thanh toán phát `PaymentStatusChangedEvent` (có `credits` của đơn). `TopupCreditListener` của module `credit` chạy sau khi giao dịch thanh toán commit: với `kind` là `topup`, trạng thái `succeeded` và có `credits`, một câu lệnh ghi dòng `credit_ledger` loại `topup` (`source_kind = 'payment'`, `source_id` là mã đơn) rồi cộng ví, tạo ví nếu chưa có. Chỉ mục duy nhất trên `source_id` của loại `topup` làm cho sự kiện gửi lại không cộng thêm. Credit đã mua được cộng kể cả khi công tắc credit đang tắt, và được tính vào tổng `granted`. Sự kiện lỗi được thử lại, tối đa 8 lần.

## Ngoài phạm vi

- Gia hạn gói và xóa credit gói khi hết kỳ: cho đến khi có phần đó, credit của gói vẫn tiêu được sau khi kỳ kết thúc.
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

Ca kiểm thử: [testing.md](testing.md). Quyết định thiết kế: [ADR-0013](../../ADR.md#adr-0013--payment-gateway). Dữ liệu: [ERD](../../ERD.md#nạp-credit-bằng-vietqr-mô-phỏng-v20261223100).

## Nạp credit qua cổng thanh toán thử

Luồng dự phòng khi mô phỏng VietQR tắt. Đơn được thanh toán tại một cổng thử trong ứng dụng, không có tiền thật. Trang `/billing/topup` hiện VietQR khi `simulatedTopups` bật, nếu không thì hiện luồng này khi `checkout` bật. Hai luồng bán cùng ba gói. Sơ đồ ở trên chỉ mô tả luồng VietQR.

Mỗi thanh toán chỉ thuộc một luồng: đơn ở đây có dòng `payment_checkout_order` và được cộng bằng bút toán `purchase`; đơn VietQR mang `credits` trong sự kiện thanh toán và được cộng bằng bút toán `topup`. Cả hai hiện là `PURCHASE` trong sổ credit.

### Bật cổng thử

| Biến | Mặc định | Ý nghĩa |
|---|---|---|
| `FLOWCORTEX_BILLING_CHECKOUT_ENABLED` | `false` | Cho mở đơn hàng. Cần credit và cổng thử cùng bật, nếu không ứng dụng từ chối khởi động. |
| `FLOWCORTEX_BILLING_CHECKOUT_ORDER_TTL` | `PT15M` | Thời gian chờ thanh toán của một đơn, từ 5 phút đến 24 giờ. |
| `FLOWCORTEX_BILLING_TEST_GATEWAY_ENABLED` | `false` | Bật cổng thử. |
| `FLOWCORTEX_CREDITS_ENABLED` | `false` | Bật credit. |

Cổng thử cộng credit mà không thu tiền. Ứng dụng từ chối khởi động khi cổng thử bật mà profile đang chạy không phải `dev`, `test` hoặc `staging`. Profile `default` của bản triển khai cũng bị từ chối. Khi `checkout` tắt, API mở đơn trả `503`; đơn đã mở vẫn đọc được.

### UC-CHECKOUT-01 — Nạp credit

- **Tác nhân** — Thành viên đã đăng nhập.
- **Luồng chính** — Chọn gói, thanh toán tại trang của cổng, quay về `/billing/return`. Trang kết quả đọc trạng thái từ máy chủ và tự cập nhật đến khi credit vào ví.
- **Giá** — Lấy từ danh mục gói tại máy chủ. Yêu cầu chỉ gửi mã gói và khóa lặp lại.
- **Một đơn đang mở** — Mỗi thành viên có tối đa một đơn chờ thanh toán cho mỗi gói. Lần thử sau dùng tiếp đơn đó. Nếu giá hoặc số credit của gói đã đổi, đơn cũ được đóng và đơn mới được mở.
- **Đơn đã đóng** — Không trả được nữa. Nếu tiền vẫn đến, hệ thống không cộng credit, đơn chuyển sang `HELD` và khoản đó vào danh sách ở UC-CHECKOUT-05. Khi đơn cũ đã có câu trả lời đang chờ áp dụng, hệ thống dùng tiếp đơn đó thay vì đóng.
- **Khóa lặp lại** — Gửi lại cùng khóa trả đơn đã mở. Dùng khóa đó cho gói khác trả `409` `idempotency_key_reused`.
- **Giới hạn** — Tối đa 10 lần mở đơn mỗi phút, vượt quá trả `429`.
- **Không thành công** — Thanh toán lỗi, bị hủy hoặc hết hạn không cộng credit. Trang kết quả có liên kết **Nạp lại**.
- **Đơn của người khác** — Trả `404`, giống đơn không tồn tại.

Trạng thái của đơn gồm `WAITING`, `PAID`, `FAILED`, `CANCELLED`, `EXPIRED`, `REFUNDED`, `HELD` và `HELD_REFUNDED` (đơn đang giữ được hoàn tiền; chưa từng cộng credit nên không có gì để thu hồi). Trường `credited` cho biết ví đã phản ánh trạng thái đó chưa.

### UC-CHECKOUT-02 — Trả lời tại cổng thử

- **Tác nhân** — Chủ đơn hàng.
- **Luồng chính** — Trang `/billing/test-gateway/{mã đơn}` ghi rõ đây là thanh toán thử và có ba nút: thanh toán, thanh toán lỗi, hủy. Cổng ký câu trả lời rồi gửi vào cùng hộp nhận thông báo mà nhà cung cấp thật dùng. Chữ ký, mã đơn và số tiền được kiểm tra trước khi áp dụng.
- **Câu trả lời đầu tiên có hiệu lực** — Câu trả lời sau của cùng đơn không thay đổi gì. Đơn đã đóng trả `409` `checkout_order_closed`.

### UC-CHECKOUT-03 — Xem bảng giá

- **Tác nhân** — Thành viên đã đăng nhập, tại `/pricing`.
- **Luồng chính** — Trang hiển thị các gói thuê bao và gói credit có trong danh mục. Ở trang này gói thuê bao chưa mua được nên nút ghi rõ chưa mở; việc mua gói chỉ có ở [trang gói](../plan-catalogue/README.md) khi VietQR mô phỏng bật.

### UC-CHECKOUT-04 — Xem khoản thanh toán và điều khoản

- **Tác nhân** — Chủ khoản thanh toán. Khoản của người khác trả `404`.
- **Chi tiết** — `/billing/transactions/{mã}` hiển thị số credit của đơn, tình trạng credit (đang chờ, đã cộng, đã thu hồi, đang giữ) và các mốc thanh toán. Đơn VietQR không có tình trạng credit ở đây.
- **Điều khoản** — `/billing/transactions/{mã}/terms` hiển thị đúng phiên bản điều khoản đã áp dụng lúc mua.
- **Hoàn tiền** — Khoản trả tại cổng thử không có tiền để hoàn, nên thành viên yêu cầu hoàn bị từ chối với `simulated_payment`, giống đơn VietQR.

### UC-CHECKOUT-05 — Xem khoản cần kiểm tra

- **Tác nhân** — Quản trị viên có quyền `payment.review.view`. Quyền này chưa gán sẵn cho vai trò nào; quản trị viên cấp cao có mọi quyền.
- **Luồng chính** — Trang **Thanh toán cần kiểm tra** (`/payment-reviews`) đọc `GET /api/v1/admin/payment-reviews`, mới nhất trước.
- **Lý do** — `paid_after_close`: tiền đến sau khi đơn đã đóng. `partial_refund`: hoàn tiền một phần. `refund_before_payment`: hoàn tiền đến trước thanh toán. `plan_not_applicable`: tiền mua gói đến khi gói cùng bậc hoặc cao hơn đang chạy.
- **Chỉ để xem** — Danh sách không đổi credit và chưa có nút đánh dấu đã xử lý. Mỗi lần hoàn tiền có một dòng riêng; cùng một lần hoàn được báo lại không thêm dòng.
- **Đơn bị giữ** — Thanh toán đến sau khoản hoàn sớm, hoặc sau khi đơn đã thất bại, không được cộng credit dù qua thông báo, thông báo lặp hay tác vụ đối soát. Đơn ở `HELD` và chờ người xử lý.

### Cộng và thu hồi credit của đơn

- **Cộng một lần** — Dòng `purchase` duy nhất theo mã thanh toán. Dòng sổ cái và số dư ví nằm trong một giao dịch.
- **Sự kiện bền** — Thay đổi trạng thái thanh toán được lưu trước khi xử lý. Sự kiện lặp hoặc đến muộn không đổi gì, vì xử lý luôn theo trạng thái hiện tại của thanh toán.
- **Đối soát** — Tác vụ `credit.paid-topup-reconcile` chạy mỗi 5 phút và hoàn tất các đơn đã đổi trạng thái hơn 2 phút mà ví chưa phản ánh. Tác vụ không đọc đơn VietQR.
- **Thu hồi** — Thanh toán bị hoàn toàn bộ hoặc tranh chấp thì credit bị thu hồi, tối đa bằng số dư. Phần thiếu ghi vào `credit_purchase_reversal.shortfall`; ví không bao giờ âm.
- **Hoàn tiền một phần** — Hệ thống không tự thu hồi credit mà lưu khoản đó vào danh sách ở UC-CHECKOUT-05.

### Ca kiểm thử cổng thử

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
