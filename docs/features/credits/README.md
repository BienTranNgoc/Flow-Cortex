# Sổ credit và điều chỉnh credit

Thành viên đọc mọi khoản cộng, trừ credit của mình tại `/billing/credits`. Quản trị viên xem ví của từng thành viên tại `/credits` trong Admin và cộng hoặc trừ credit kèm lý do.

Cả hai phần cần `FLOWCORTEX_CREDITS_ENABLED=true`. Khi cờ tắt (mặc định của ứng dụng), API trả `503`, tab **Sổ Credit** bị ẩn và trang ví trong Admin báo tính năng đang tắt.

## Loại bút toán

| Loại trên API | `credit_ledger.kind` | Số tiền hiển thị |
|---|---|---|
| `GIFT` | `grant` | dương |
| `CHARGE` | `debit` | âm |
| `REFUND` | `refund` | dương |
| `ADJUSTMENT` | `adjustment` | có dấu: âm là trừ |
| `PURCHASE` | `purchase`, `topup` | dương |
| `REVERSAL` | `reversal` | âm |
| `PLAN` | `plan` | dương |
| `EXPIRY` | `expiry` | âm |

## Phần credit của gói

`credit_wallet.plan_balance` là phần số dư đến từ [gói tháng](../plan-catalogue/README.md), từ 0 đến `balance`; `GET /api/v1/credits/balance` trả nó ở `planBalance`. Phí và tạm giữ lấy từ phần này trước, hoàn và nhả tạm giữ trả đúng về phần đã lấy; quản trị viên trừ lấy phần này trước; thu hồi một lần mua lấy phần còn lại trước. Credit tặng, mua thêm và quản trị viên cộng nằm ngoài phần này. Khi gói bắt đầu, credit của gói được cộng một lần (`PLAN`); nâng cấp chuyển tiếp phần chưa dùng đến mức trần là credit của gói mới, phần còn lại của một kỳ đã hết bị xóa (`EXPIRY`).

Khi [kỳ kết thúc](../plan-catalogue/README.md#khi-kỳ-kết-thúc), phần này bị xóa trong khoảng một phút (`EXPIRY`); không có gói kế tiếp thì credit gói quay về ví sau đó cũng bị xóa. `GET /api/v1/credits/balance` trả thêm `lastPlanExpiry` (`periodId`, `amount`): tổng đã xóa của kỳ kết thúc gần nhất, `null` khi chưa xóa gì. `GET /api/v1/credits/topups/{paymentId}` trả thêm `expired`: credit gói bị xóa khi cấp gói đó.

"Credit đã cấp" gồm `grant`, `adjustment`, `purchase`, `topup`, `reversal`, `plan` và `expiry` (số âm), nên số đã dùng (`granted − balance`) không đổi khi quản trị viên điều chỉnh, khi credit của gói hết hạn hoặc khi thành viên [nạp credit](../credit-topup/README.md). Tổng chi tiêu và phí của lượt chạy chỉ đọc `debit` và `refund`.

## UC-CREDIT-01 — Xem sổ credit của mình

- **Tác nhân** — Thành viên đã đăng nhập.
- **Luồng chính** — `GET /api/v1/credits/ledger` trả bút toán của chính người gọi, mới nhất trước. Bộ lọc gồm loại và khoảng ngày theo giờ Việt Nam. Mỗi trang 50 bút toán, **Tải thêm** đi theo `nextCursor`. Bút toán thuộc một lượt chạy có liên kết tới lượt chạy đó.
- **Luồng thay thế** — Ngày bắt đầu sau ngày kết thúc báo lỗi tại chỗ. Loại, thời điểm hoặc con trỏ sai trả `400`, kể cả thời điểm nằm ngoài năm 1 đến 9999. Con trỏ của người khác chỉ đọc được bút toán của chính người gọi.
- **Riêng tư** — Bút toán điều chỉnh không cho thành viên biết quản trị viên nào thực hiện và lý do là gì.

## UC-CREDIT-02 — Xem ví và sổ credit của một thành viên

- **Tác nhân** — Quản trị viên có `user.account.view`. Tài khoản ngoài phạm vi của người gọi trả `404`.
- **Luồng chính** — Tìm thành viên tại `/credits`, hoặc mở **Ví credit** từ trang chi tiết người dùng. Trang ví hiển thị số dư, credit đã cấp và sổ credit, kèm người thực hiện và lý do của mỗi lần điều chỉnh.

## UC-CREDIT-03 — Cộng hoặc trừ credit

- **Tác nhân** — Quản trị viên có `user.account.adjust_credit`. Migration không cấp quyền này cho vai trò nào; chỉ quản trị viên cao nhất có sẵn.
- **Luồng chính** — Chọn cộng hoặc trừ, nhập số credit và lý do (tối đa 500 ký tự), đọc lại số dư mới trong hộp thoại rồi xác nhận bằng mật khẩu. Hệ thống ghi `credit_adjustment`, đổi số dư và thêm bút toán trong một giao dịch.
- **Giới hạn** — Mỗi lần tối đa `FLOWCORTEX_CREDITS_ADJUSTMENT_LIMIT` credit (mặc định 10000). Vượt giới hạn trả `422` `CREDIT_ADJUSTMENT_AMOUNT`.
- **Không âm** — Lần trừ lớn hơn số dư trả `422` `CREDIT_ADJUSTMENT_BELOW_ZERO` và không ghi gì, kể cả khi chạy cùng lúc với một lần trừ khác, một lần tạm giữ hoặc phí của lượt chạy. Lần xác nhận mật khẩu đã dùng cho yêu cầu bị từ chối không dùng lại được.
- **Tài khoản chưa xác nhận email** — Trả `422` `CREDIT_ADJUSTMENT_UNCONFIRMED`, vì tài khoản đó chưa có ví.
- **Khóa lặp lại** — Gửi lại cùng `idempotencyKey` và cùng nội dung trả kết quả lần đầu. Dùng khóa đó cho nội dung khác trả `409` `IDEMPOTENCY_KEY_REUSED`.
- **Dấu vết** — `credit_adjustment` là bản ghi bắt buộc, nằm trong cùng giao dịch với số dư. Nhật ký quản trị có thêm hành động `user.adjust_credit`, được ghi sau khi yêu cầu hoàn tất.

## Sơ đồ use case

![Use case credit](diagrams/images/use-case.svg)

[Nguồn PlantUML](diagrams/source/use-case.puml)

## Sơ đồ hoạt động

![Hoạt động điều chỉnh credit](diagrams/images/activity.svg)

[Nguồn PlantUML](diagrams/source/activity.puml) · [ERD](../../ERD.md)

## Ca kiểm thử

| Ca | Kiểm thử |
|---|---|
| Chỉ thấy bút toán của mình, đúng lượt chạy | [`aMemberReadsOnlyTheirOwnEntriesNewestFirstWithTheRunOfEachCharge`](../../../backend/boot/app/src/test/java/com/flowcortex/app/credit/CreditLedgerAdjustmentIT.java) |
| Lọc theo loại, khoảng thời gian và phân trang | `theLedgerFiltersByTypeAndPeriodAndPagesThroughEntriesOfOneInstant` (cùng tệp) |
| Tham số sai `400`, chưa đăng nhập `401` | `aBadLedgerQueryIs400AndASignedOutCaller401` (cùng tệp) |
| Thành viên thấy điều chỉnh, không thấy quản trị viên và lý do | `anAdjustmentMovesTheWalletAndTheMemberSeesItWithoutTheAdminOrTheReason` (cùng tệp) |
| Tổng đã cấp, chi tiêu và phí lượt chạy vẫn đúng | `grantedTotalsCountAdjustmentsAndSpendAndRunChargesDoNot` (cùng tệp) |
| Gửi lại yêu cầu và khóa bị dùng lại | `aRepeatedRequestMovesTheWalletOnceAndAReusedKeyIsAConflict`, `twoConcurrentRequestsWithOneKeyMoveTheWalletOnce` (cùng tệp) |
| Số dư không âm khi chạy đồng thời | `twoConcurrentRemovalsNeverTakeTheWalletBelowZero`, `aRemovalRacingAChargeLeavesOnlyOneOfThem`, `aRemovalRacingAReservationLeavesOnlyOneOfThem` (cùng tệp) |
| Con trỏ của thành viên khác | `anotherMembersCursorReadsOnlyTheCallersOwnEntries` (cùng tệp) |
| Thành viên chưa có ví | `aMemberWithoutAWalletGetsOneWithTheFirstAdditionAndHoldsNothingToRemove` (cùng tệp) |
| Bằng chứng đã dùng cho lần bị từ chối | `aBelowZeroRefusalSpendsTheProof` (cùng tệp) |
| Tài khoản chưa xác nhận email | `anUnconfirmedAccountIsNotAdjusted` (cùng tệp) |
| Thiếu quyền, thiếu bằng chứng, ngoài phạm vi | `withoutThePermissionAProofOrTheAccountInScopeNothingMoves` (cùng tệp) |
| Vượt giới hạn hoặc thiếu lý do | `anAmountOverTheLimitOrAMissingReasonIsRefused` (cùng tệp) |
| Phần credit của gói khi tính phí, hoàn, tạm giữ, điều chỉnh và chạy đồng thời | [`PlanCreditsIT`](../../../backend/boot/app/src/test/java/com/flowcortex/app/credit/PlanCreditsIT.java#L68) |
| Cộng credit gói lần đầu, chuyển tiếp khi nâng cấp, sự kiện lặp và sai thứ tự | [`anUpgradeCarriesUnspentPlanCreditAndARepeatChangesNothing`](../../../backend/boot/app/src/test/java/com/flowcortex/app/credit/PlanCreditsIT.java#L138) (cùng tệp) |
| Hết kỳ: xóa credit gói còn lại, xóa lại khi credit quay về, `lastPlanExpiry` | [`withoutANextPlanTheLeftOverIsRemovedAndRemovedAgainWhenCreditsReturn`](../../../backend/boot/app/src/test/java/com/flowcortex/app/billing/PlanRenewalIT.java#L99) |
| Trang sổ credit của thành viên | [`CreditLedgerPage.test.tsx`](../../../frontend/src/features/credits/CreditLedgerPage.test.tsx) |
| Trang ví và biểu mẫu trong Admin | [`MemberCreditsPage.test.tsx`](../../../admin/src/features/credits/MemberCreditsPage.test.tsx) |
