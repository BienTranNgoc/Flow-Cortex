# Kiểm thử sổ credit và điều chỉnh credit

Danh mục ca tiêu biểu cho [UC-CREDIT-01](README.md#uc-credit-01--xem-sổ-credit-của-mình), [UC-CREDIT-02](README.md#uc-credit-02--xem-ví-và-sổ-credit-của-một-thành-viên) và [UC-CREDIT-03](README.md#uc-credit-03--cộng-hoặc-trừ-credit). Mọi liên kết dưới đây trỏ trực tiếp tới hàm kiểm thử thực tế trong mã nguồn.

## Component test

### CRED-CT-01

- **Use case:** UC-CREDIT-01
- **Mục tiêu:** Hiển thị sổ credit của thành viên với đúng loại, dấu số tiền, liên kết lượt chạy và phân trang theo `nextCursor`.
- **Điều kiện & dữ liệu:** Cờ `credits: true`, số dư 970/1000, danh sách gồm bút toán `CHARGE` (-30, `runId: run-1`) và `GIFT` (+1000, không có `runId`).
- **Bước:** Mở `/billing/credits`, kiểm tra từng hàng trong bảng và bấm **Load more** khi phản hồi có `nextCursor: "c1"`.
- **Kết quả mong đợi:** Hiển thị đúng nhãn loại, dấu cộng/trừ, chỉ bút toán gắn lượt chạy có liên kết `/runs/run-1`; bấm tải thêm gửi đúng `cursor=c1` và ẩn nút khi hết trang.
- **Bằng chứng:** [Hiển thị bút toán và liên kết lượt chạy](../../../frontend/src/features/credits/CreditLedgerPage.test.tsx#L49) · [Phân trang theo cursor](../../../frontend/src/features/credits/CreditLedgerPage.test.tsx#L68).

### CRED-CT-02

- **Use case:** UC-CREDIT-01
- **Mục tiêu:** Lọc theo loại và khoảng ngày giờ Việt Nam, kiểm tra lỗi ngày tại chỗ, thử lại khi lỗi mạng và dừng gọi API khi cờ credit tắt.
- **Điều kiện & dữ liệu:** Trang `/billing/credits` với trạng thái bật (`credits: true`) và trạng thái tắt (`credits: false`), phản hồi 500 giả lập cho kịch bản lỗi.
- **Bước:** Chọn loại `ADJUSTMENT`, nhập `From = 2026-12-01`, sau đó nhập `To = 2026-11-01`, bấm xóa bộ lọc; thử kịch bản API trả 500 rồi bấm **Try again**; kiểm tra khi `credits: false`.
- **Kết quả mong đợi:** Quy đổi đầu ngày `2026-12-01` sang `2026-11-30T17:00:00.000Z`, báo lỗi khi ngày đầu sau ngày cuối, thử lại tải được bảng; khi cờ tắt thì ẩn tab **Credit ledger** và không gửi yêu cầu nào tới `/api/v1/credits`.
- **Bằng chứng:** [Bộ lọc và kiểm tra ngày](../../../frontend/src/features/credits/CreditLedgerPage.test.tsx#L83) · [Thử lại khi lỗi](../../../frontend/src/features/credits/CreditLedgerPage.test.tsx#L106) · [Ẩn khi cờ tắt](../../../frontend/src/features/credits/CreditLedgerPage.test.tsx#L118).

### CRED-CT-03

- **Use case:** UC-CREDIT-02
- **Mục tiêu:** Quản trị viên chỉ có quyền xem đọc được số dư và dấu vết điều chỉnh nhưng không thấy biểu mẫu điều chỉnh; xử lý đúng trạng thái 503 (cờ tắt) và 404 (không tồn tại).
- **Điều kiện & dữ liệu:** Tài khoản vai trò `CUSTOMER_SUPPORT` chỉ có quyền `user.account.view`; thành viên mục tiêu có bút toán `ADJUSTMENT` (-20, `boss@flowcortex.dev`, `"granted twice"`).
- **Bước:** Mở `/credits/{userId}` với tài khoản chỉ xem; mở lại với phản hồi ví 503 và 404.
- **Kết quả mong đợi:** Hiển thị số dư, email người thực hiện và lý do điều chỉnh nhưng không render biểu mẫu điều chỉnh; hiển thị đúng thông báo khi tính năng tắt hoặc thành viên không tồn tại.
- **Bằng chứng:** [Chỉ xem không có biểu mẫu](../../../admin/src/features/credits/MemberCreditsPage.test.tsx#L78) · [Trạng thái 503 và 404](../../../admin/src/features/credits/MemberCreditsPage.test.tsx#L160).

### CRED-CT-04

- **Use case:** UC-CREDIT-03
- **Mục tiêu:** Kiểm tra toàn bộ luồng điều chỉnh trên giao diện Admin: kiểm tra giới hạn/lý do trước khi hỏi mật khẩu, xác nhận mật khẩu (`step-up`), giữ cùng `idempotencyKey` khi thử lại sau lỗi 500 và dừng gửi khi mật khẩu sai.
- **Điều kiện & dữ liệu:** Tài khoản quản trị có quyền điều chỉnh, số dư ví 100, `adjustmentLimit: 500`.
- **Bước:** Thử trừ 40 kèm mật khẩu đúng; thử nhập 501 hoặc lý do rỗng; thử xác nhận với mật khẩu sai (422); thử gửi gặp lỗi 500, đóng hộp thoại rồi bấm tiếp tục và xác nhận lại.
- **Kết quả mong đợi:** Gửi `POST /api/v1/me/step-up` (`purpose: CREDIT_ADJUSTMENT`) rồi `POST .../adjustments` với `amount: -40` và thông báo số dư mới 60; lỗi đầu vào chặn trước khi mở hộp thoại; mật khẩu sai không gọi API điều chỉnh; hai lần thử lại sau lỗi 500 dùng chung một `idempotencyKey`.
- **Bằng chứng:** [Trừ credit sau step-up](../../../admin/src/features/credits/MemberCreditsPage.test.tsx#L90) · [Giữ idempotencyKey khi thử lại](../../../admin/src/features/credits/MemberCreditsPage.test.tsx#L116) · [Mật khẩu sai không gửi điều chỉnh](../../../admin/src/features/credits/MemberCreditsPage.test.tsx#L139) · [Chặn vượt hạn mức và lý do rỗng](../../../admin/src/features/credits/MemberCreditsPage.test.tsx#L151).

### CRED-CT-05

- **Use case:** UC-CREDIT-02
- **Mục tiêu:** Tìm kiếm thành viên trên trang `/credits` và mở liên kết sang trang ví của thành viên đó.
- **Điều kiện & dữ liệu:** Tài khoản quản trị có `user.account.view`, danh sách `GET /api/v1/users` trả thành viên `Mai`.
- **Bước:** Mở `/credits`, kiểm tra liên kết mở ví, nhập từ khóa `"mai"` và bấm **Search**.
- **Kết quả mong đợi:** Liên kết trỏ đúng `/credits/{userId}` và yêu cầu tìm kiếm gửi tham số `q=mai`.
- **Bằng chứng:** [Tìm thành viên và mở ví](../../../admin/src/features/credits/MemberCreditsPage.test.tsx#L176).

## Integration test

### CRED-IT-01

- **Use case:** UC-CREDIT-01
- **Mục tiêu:** Thành viên chỉ đọc được bút toán của chính mình, sắp xếp mới nhất trước và gắn đúng `runId` cho phí workflow (không gắn cho lượt Check CV).
- **Điều kiện & dữ liệu:** Hai thành viên có các bút toán `grant`, `debit` (workflow và Check CV), `refund` ở các mốc thời gian tăng dần.
- **Bước:** Gọi `GET /api/v1/credits/ledger` bằng token của thành viên thứ nhất.
- **Kết quả mong đợi:** Chỉ trả bút toán của thành viên gọi theo thứ tự mới nhất trước với đúng loại (`CHARGE`, `REFUND`, `GIFT`), số tiền có dấu và `runId`.
- **Bằng chứng:** [aMemberReadsOnlyTheirOwnEntriesNewestFirstWithTheRunOfEachCharge](../../../backend/boot/app/src/test/java/com/flowcortex/app/credit/CreditLedgerAdjustmentIT.java#L54).

### CRED-IT-02

- **Use case:** UC-CREDIT-01
- **Mục tiêu:** Lọc sổ credit theo loại, khoảng thời gian và phân trang đầy đủ các bút toán trùng cùng một thời điểm.
- **Điều kiện & dữ liệu:** 5 bút toán `debit` cùng mốc thời gian `DAY` và 1 bút toán `grant` ở ngày kế tiếp.
- **Bước:** Gọi `GET /api/v1/credits/ledger` với `type`, `from`, `to` và phân trang `limit=2` bằng `nextCursor`.
- **Kết quả mong đợi:** Lọc chính xác theo từng tham số và đi hết cả 5 bút toán cùng thời điểm không sót, không trùng.
- **Bằng chứng:** [theLedgerFiltersByTypeAndPeriodAndPagesThroughEntriesOfOneInstant](../../../backend/boot/app/src/test/java/com/flowcortex/app/credit/CreditLedgerAdjustmentIT.java#L75).

### CRED-IT-03

- **Use case:** UC-CREDIT-01
- **Mục tiêu:** Từ chối truy vấn sổ credit sai tham số với `400` và từ chối người gọi chưa đăng nhập với `401`.
- **Điều kiện & dữ liệu:** Các tham số sai `cursor=zzz`, `type=LOAN`, `limit=101`, `from > to`, năm `-9999`.
- **Bước:** Gọi `GET /api/v1/credits/ledger` với từng tham số sai và gọi không có token.
- **Kết quả mong đợi:** Mỗi tham số sai trả `400` kèm tên trường lỗi tương ứng; không có token trả `401`.
- **Bằng chứng:** [aBadLedgerQueryIs400AndASignedOutCaller401](../../../backend/boot/app/src/test/java/com/flowcortex/app/credit/CreditLedgerAdjustmentIT.java#L102).

### CRED-IT-04

- **Use case:** UC-CREDIT-02, UC-CREDIT-03
- **Mục tiêu:** Điều chỉnh cộng và trừ thay đổi ví, ghi `credit_adjustment`, `credit_ledger`, nhật ký `user.adjust_credit`; thành viên thấy bút toán nhưng không thấy quản trị viên hay lý do, còn quản trị viên thấy đầy đủ.
- **Điều kiện & dữ liệu:** Thành viên có số dư 100 thuộc phạm vi quản trị viên; thực hiện cộng 50 và trừ 120.
- **Bước:** Gọi `POST /api/v1/admin/users/{id}/credits/adjustments` hai lần, sau đó đọc sổ phía thành viên và phía quản trị, kiểm tra DB `credit_adjustment`, `credit_ledger`, `admin_audit_event`.
- **Kết quả mong đợi:** Số dư còn 30; API thành viên ẩn `actorEmail` và `reason`; API quản trị hiển thị đầy đủ; 2 bản ghi `admin_audit_event` được ghi thành công.
- **Bằng chứng:** [anAdjustmentMovesTheWalletAndTheMemberSeesItWithoutTheAdminOrTheReason](../../../backend/boot/app/src/test/java/com/flowcortex/app/credit/CreditLedgerAdjustmentIT.java#L117).

### CRED-IT-05

- **Use case:** UC-CREDIT-03
- **Mục tiêu:** Tổng đã cấp (`granted`) tính cả điều chỉnh, còn tổng chi tiêu lượt chạy và tạm giữ không bị sai lệch bởi điều chỉnh; tổng sổ cái luôn khớp số dư ví.
- **Điều kiện & dữ liệu:** Thành viên số dư 1000, có một bước workflow bị trừ phí, một khoản tạm giữ `teammate_turn` 9 credit, sau đó quản trị cộng 300 và trừ 100.
- **Bước:** Kiểm tra `granted`, `balance`, `chargedForRun(s)`, `chargedForRunSteps`, `spentSince` và hoàn phí bước.
- **Kết quả mong đợi:** `granted` bằng 1200, chi phí lượt chạy không đổi khi điều chỉnh, tổng đại số của `credit_ledger` khớp chính xác `credit_wallet.balance`.
- **Bằng chứng:** [grantedTotalsCountAdjustmentsAndSpendAndRunChargesDoNot](../../../backend/boot/app/src/test/java/com/flowcortex/app/credit/CreditLedgerAdjustmentIT.java#L150).

### CRED-IT-06

- **Use case:** UC-CREDIT-03
- **Mục tiêu:** Khóa lặp lại (`idempotencyKey`) đảm bảo gửi lại tuần tự hoặc đồng thời chỉ di chuyển ví một lần; tái sử dụng khóa cho nội dung khác trả `409` `IDEMPOTENCY_KEY_REUSED`.
- **Điều kiện & dữ liệu:** Thành viên số dư 100, cùng `idempotencyKey` gửi lại với cùng số tiền và với số tiền khác (41).
- **Bước:** Gửi tuần tự lặp lại, gửi nội dung khác cùng khóa, và gửi hai yêu cầu đồng thời cùng khóa.
- **Kết quả mong đợi:** Yêu cầu trùng trả `200` với cùng `id` bản ghi và ví chỉ cộng một lần; nội dung khác trả `409` `IDEMPOTENCY_KEY_REUSED`.
- **Bằng chứng:** [Tuần tự và xung đột khóa](../../../backend/boot/app/src/test/java/com/flowcortex/app/credit/CreditLedgerAdjustmentIT.java#L181) · [Đồng thời cùng khóa](../../../backend/boot/app/src/test/java/com/flowcortex/app/credit/CreditLedgerAdjustmentIT.java#L238).

### CRED-IT-07

- **Use case:** UC-CREDIT-03
- **Mục tiêu:** Trừ credit không bao giờ làm số dư âm kể cả khi chạy đồng thời với lệnh trừ khác, lệnh trừ phí bước workflow hoặc lệnh tạm giữ.
- **Điều kiện & dữ liệu:** Thành viên có số dư vừa đủ cho đúng một trong hai giao dịch đồng thời.
- **Bước:** Chạy song song hai lệnh trừ -70 trên ví 100; chạy song song trừ ví với `debitForStep`; chạy song song trừ ví với `reservations.reserve`.
- **Kết quả mong đợi:** Chỉ đúng một giao dịch thành công, giao dịch còn lại bị từ chối (`422` `CREDIT_ADJUSTMENT_BELOW_ZERO` hoặc trả `false`/`InsufficientCreditsException`) và không ghi thừa bản ghi.
- **Bằng chứng:** [Hai lệnh trừ đồng thời](../../../backend/boot/app/src/test/java/com/flowcortex/app/credit/CreditLedgerAdjustmentIT.java#L198) · [Đua với tính phí bước](../../../backend/boot/app/src/test/java/com/flowcortex/app/credit/CreditLedgerAdjustmentIT.java#L220) · [Đua với tạm giữ](../../../backend/boot/app/src/test/java/com/flowcortex/app/credit/CreditLedgerAdjustmentIT.java#L290).

### CRED-IT-08

- **Use case:** UC-CREDIT-01
- **Mục tiêu:** Con trỏ phân trang của thành viên khác không làm lộ dữ liệu của thành viên đó.
- **Điều kiện & dữ liệu:** Hai thành viên có các bút toán riêng; lấy `nextCursor` từ sổ của thành viên B.
- **Bước:** Thành viên A gọi `GET /api/v1/credits/ledger?cursor=<foreign>`.
- **Kết quả mong đợi:** Chỉ trả về bút toán của chính thành viên A.
- **Bằng chứng:** [anotherMembersCursorReadsOnlyTheCallersOwnEntries](../../../backend/boot/app/src/test/java/com/flowcortex/app/credit/CreditLedgerAdjustmentIT.java#L256).

### CRED-IT-09

- **Use case:** UC-CREDIT-02, UC-CREDIT-03
- **Mục tiêu:** Thành viên chưa có bản ghi ví đọc ra số dư 0, không thể trừ âm và được tạo ví ở lần cộng đầu tiên.
- **Điều kiện & dữ liệu:** Xóa dòng `credit_wallet` của thành viên.
- **Bước:** Đọc ví, thử trừ -1, sau đó cộng +40.
- **Kết quả mong đợi:** Đọc ví trả `0`; trừ trả `422` `CREDIT_ADJUSTMENT_BELOW_ZERO`; cộng 40 thành công và số dư trở thành 40.
- **Bằng chứng:** [aMemberWithoutAWalletGetsOneWithTheFirstAdditionAndHoldsNothingToRemove](../../../backend/boot/app/src/test/java/com/flowcortex/app/credit/CreditLedgerAdjustmentIT.java#L272).

### CRED-IT-10

- **Use case:** UC-CREDIT-03
- **Mục tiêu:** Bằng chứng xác nhận mật khẩu (`stepUpProof`) đã dùng cho yêu cầu bị từ chối không thể dùng lại.
- **Điều kiện & dữ liệu:** Thành viên số dư 10, một `stepUpProof` hợp lệ.
- **Bước:** Gửi trừ -11 bằng bằng chứng đó (bị từ chối `CREDIT_ADJUSTMENT_BELOW_ZERO`), sau đó dùng lại chính bằng chứng để trừ -1.
- **Kết quả mong đợi:** Lần hai bị từ chối `403` `STEP_UP_REQUIRED`, số dư vẫn là 10.
- **Bằng chứng:** [aBelowZeroRefusalSpendsTheProof](../../../backend/boot/app/src/test/java/com/flowcortex/app/credit/CreditLedgerAdjustmentIT.java#L313).

### CRED-IT-11

- **Use case:** UC-CREDIT-03
- **Mục tiêu:** Từ chối điều chỉnh tài khoản chưa xác nhận email.
- **Điều kiện & dữ liệu:** Tài khoản thành viên có `email_confirmed_at = NULL`.
- **Bước:** Quản trị viên gửi yêu cầu cộng 10 credit.
- **Kết quả mong đợi:** Trả `422` `CREDIT_ADJUSTMENT_UNCONFIRMED`, ví không đổi và không có bản ghi `credit_adjustment`.
- **Bằng chứng:** [anUnconfirmedAccountIsNotAdjusted](../../../backend/boot/app/src/test/java/com/flowcortex/app/credit/CreditLedgerAdjustmentIT.java#L331).

### CRED-IT-12

- **Use case:** UC-CREDIT-02, UC-CREDIT-03
- **Mục tiêu:** Kiểm soát chặt quyền hạn, bằng chứng mật khẩu và phạm vi tài khoản.
- **Điều kiện & dữ liệu:** `OPERATION_MANAGER` (có quyền xem, không có quyền điều chỉnh), thành viên thường, quản trị viên thiếu `stepUpProof`, và quản trị viên ngoài phạm vi.
- **Bước:** Gọi API đọc ví, đọc sổ và điều chỉnh từ từng đối tượng trên.
- **Kết quả mong đợi:** Thiếu quyền trả `403`, thiếu bằng chứng trả `403` `STEP_UP_REQUIRED`, ngoài phạm vi trả `404`, số dư không đổi.
- **Bằng chứng:** [withoutThePermissionAProofOrTheAccountInScopeNothingMoves](../../../backend/boot/app/src/test/java/com/flowcortex/app/credit/CreditLedgerAdjustmentIT.java#L345).

### CRED-IT-13

- **Use case:** UC-CREDIT-03
- **Mục tiêu:** Từ chối số credit bằng `0`, vượt giới hạn cấu hình hoặc lý do rỗng.
- **Điều kiện & dữ liệu:** `flowcortex.credits.adjustment-limit=500`; gửi các giá trị `0`, `501`, `-501` và lý do `"  "`.
- **Bước:** Gọi đọc ví để kiểm tra `adjustmentLimit`, rồi gửi các yêu cầu điều chỉnh vi phạm.
- **Kết quả mong đợi:** Số lượng sai trả `422` `CREDIT_ADJUSTMENT_AMOUNT`; lý do rỗng trả `400` kèm lỗi trường `reason`.
- **Bằng chứng:** [anAmountOverTheLimitOrAMissingReasonIsRefused](../../../backend/boot/app/src/test/java/com/flowcortex/app/credit/CreditLedgerAdjustmentIT.java#L376).

### CRED-IT-14

- **Use case:** UC-CREDIT-01, UC-CREDIT-03
- **Mục tiêu:** Xác minh quy tắc ưu tiên trừ phần `plan_balance` trước khi tính phí, tạm giữ, điều chỉnh trừ và tính an toàn khi trừ đồng thời; hoàn phí và nhả tạm giữ trả đúng về hai phần.
- **Điều kiện & dữ liệu:** Ví có cả số dư ngoài gói và `plan_balance`.
- **Bước:** Thực hiện trừ phí + hoàn phí; tạm giữ + quyết toán một phần + nhả tạm giữ; điều chỉnh trừ/cộng; và 8 luồng tính phí song song.
- **Kết quả mong đợi:** `plan_balance` bị trừ trước và hoàn trả đúng tỉ lệ đã lấy; điều chỉnh cộng không làm tăng `plan_balance`; chạy đồng thời không bao giờ rút quá bất kỳ phần nào.
- **Bằng chứng:** [Tính phí và hoàn phí](../../../backend/boot/app/src/test/java/com/flowcortex/app/credit/PlanCreditsIT.java#L68) · [Tạm giữ và quyết toán](../../../backend/boot/app/src/test/java/com/flowcortex/app/credit/PlanCreditsIT.java#L79) · [Điều chỉnh trừ và cộng](../../../backend/boot/app/src/test/java/com/flowcortex/app/credit/PlanCreditsIT.java#L96) · [Tính phí đồng thời](../../../backend/boot/app/src/test/java/com/flowcortex/app/credit/PlanCreditsIT.java#L110).

### CRED-IT-15

- **Use case:** UC-CREDIT-01
- **Mục tiêu:** Cấp credit gói mới, xóa phần gói cũ hết hạn bằng `expiry` (không tính là đã chi tiêu), chuyển tiếp phần chưa dùng khi nâng cấp có trần bằng gói mới, bỏ qua sự kiện lặp và chặn sự kiện sai thứ tự.
- **Điều kiện & dữ liệu:** Ví thành viên và các lần gọi `PlanCredits.grant` theo kịch bản gói mới, hết hạn, nâng cấp, lặp lại và đảo thứ tự thanh toán.
- **Bước:** Gọi `plans.grant(...)` lần lượt cho từng kịch bản và đối chiếu `credit_wallet`, `credit_ledger`, `plan_credit_grant`, `accounts.granted`.
- **Kết quả mong đợi:** Phần hết hạn ghi `expiry` âm nên `granted == balance`; nâng cấp giữ đúng phần dư trong trần gói mới; gọi lặp không đổi số dư; gói sau đến trước gói trước ném `IllegalStateException`.
- **Bằng chứng:** [Gói đầu và xóa phần dư](../../../backend/boot/app/src/test/java/com/flowcortex/app/credit/PlanCreditsIT.java#L128) · [Hết hạn không tính là đã tiêu](../../../backend/boot/app/src/test/java/com/flowcortex/app/credit/PlanCreditsIT.java#L138) · [Nâng cấp chuyển tiếp và chống lặp](../../../backend/boot/app/src/test/java/com/flowcortex/app/credit/PlanCreditsIT.java#L149) · [Trần chuyển tiếp](../../../backend/boot/app/src/test/java/com/flowcortex/app/credit/PlanCreditsIT.java#L166) · [Chặn sai thứ tự](../../../backend/boot/app/src/test/java/com/flowcortex/app/credit/PlanCreditsIT.java#L178).

## Nghiệm thu thủ công

### CRED-AC-01

- **Use case:** UC-CREDIT-01, UC-CREDIT-02, UC-CREDIT-03
- **Trạng thái:** Chưa tự động hóa (nghiệm thu chéo giao diện Admin và Member trên môi trường bật `FLOWCORTEX_CREDITS_ENABLED=true`).
- **Mục tiêu:** Xác nhận luồng đầu cuối từ thao tác điều chỉnh của quản trị viên trên Admin tới hiển thị ẩn danh trong sổ credit của thành viên.
- **Điều kiện & dữ liệu:** Tài khoản quản trị viên cao nhất và một tài khoản thành viên đã xác nhận email trên môi trường chạy thật.
- **Bước:** Quản trị viên đăng nhập Admin, mở `/credits`, tìm thành viên, cộng rồi trừ credit có xác nhận mật khẩu; thành viên mở `/billing/credits` và lọc theo loại `ADJUSTMENT`.
- **Kết quả mong đợi:** Thành viên thấy đủ cả hai bút toán với dấu đúng và số dư khớp, không thấy email quản trị viên hay lý do; quản trị viên thấy đầy đủ dấu vết và mục `user.adjust_credit` trong nhật ký kiểm toán.
