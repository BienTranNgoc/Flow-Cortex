# Sổ credit và điều chỉnh credit

Thành viên đọc mọi khoản cộng, trừ credit của mình tại `/billing/credits`. Quản trị viên xem ví của từng thành viên tại `/credits` trong Admin và cộng hoặc trừ credit kèm lý do.

## UC-CREDIT-01 — Xem sổ credit của mình

- **Tác nhân** — Thành viên đã đăng nhập.
- **Điều kiện trước** — `FLOWCORTEX_CREDITS_ENABLED=true` và thành viên đã đăng nhập hợp lệ.
- **Luồng chính** — Thành viên mở `/billing/credits`. Giao diện gọi `GET /api/v1/credits/balance` và `GET /api/v1/credits/ledger` để lấy số dư hiện tại và danh sách bút toán của chính người gọi, mới nhất trước (mỗi trang 50 bút toán). Thành viên có thể lọc theo loại bút toán và khoảng ngày theo giờ Việt Nam (`Asia/Ho_Chi_Minh`), bấm **Tải thêm** theo `nextCursor`, hoặc mở liên kết lượt chạy từ các bút toán gắn với lượt chạy workflow.
- **Luồng thay thế** — Khi chọn lọc không có dữ liệu khớp, giao diện hiển thị trạng thái rỗng và cho phép xóa bộ lọc. Khi tải thất bại (lỗi mạng/máy chủ), giao diện báo lỗi và cho phép bấm **Thử lại**.
- **Ngoại lệ** — Ngày bắt đầu sau ngày kết thúc báo lỗi tại chỗ trên giao diện. Loại bút toán, thời điểm (kể cả ngoài năm 1 đến 9999), giới hạn hoặc con trỏ không hợp lệ trả `400`. Chưa đăng nhập trả `401`. Khi `FLOWCORTEX_CREDITS_ENABLED=false`, API trả `503`, tab **Sổ Credit** bị ẩn và trang thông báo tính năng đang tắt mà không gọi API credit. Con trỏ của thành viên khác chỉ trả bút toán của chính người gọi. Bút toán điều chỉnh không lộ quản trị viên thực hiện hoặc lý do.
- **Kết quả** — Thành viên nắm được số dư, phần credit của gói và toàn bộ lịch sử cộng, trừ của riêng mình.
- **Kiểm thử liên quan** — [CRED-IT-01](testing.md#cred-it-01), [CRED-IT-02](testing.md#cred-it-02), [CRED-IT-03](testing.md#cred-it-03), [CRED-IT-08](testing.md#cred-it-08), [CRED-CT-01](testing.md#cred-ct-01), [CRED-CT-02](testing.md#cred-ct-02).

## UC-CREDIT-02 — Xem ví và sổ credit của một thành viên

- **Tác nhân** — Quản trị viên có quyền `user.account.view`.
- **Điều kiện trước** — `FLOWCORTEX_CREDITS_ENABLED=true`, quản trị viên đã đăng nhập và thành viên mục tiêu nằm trong phạm vi quản lý của người gọi.
- **Luồng chính** — Quản trị viên tìm thành viên tại `/credits` (gọi `GET /api/v1/users`) hoặc mở **Ví credit** từ trang chi tiết người dùng để vào `/credits/{userId}`. Giao diện gọi `GET /api/v1/admin/users/{userId}/credits` và `GET /api/v1/admin/users/{userId}/credits/ledger` để hiển thị số dư, credit đã cấp, giới hạn điều chỉnh và sổ credit kèm email quản trị viên cùng lý do của từng lần điều chỉnh.
- **Luồng thay thế** — Thành viên chưa có bản ghi ví trong `credit_wallet` vẫn hiển thị số dư bằng `0`. Quản trị viên chỉ có `user.account.view` mà không có `user.account.adjust_credit` chỉ thấy dữ liệu ví và sổ credit, không thấy biểu mẫu điều chỉnh.
- **Ngoại lệ** — Thiếu quyền `user.account.view` trả `403`. Tài khoản không tồn tại hoặc ngoài phạm vi của người gọi trả `404`. Khi `FLOWCORTEX_CREDITS_ENABLED=false`, API trả `503` và trang ví thông báo tính năng đang tắt.
- **Kết quả** — Quản trị viên xem được đầy đủ trạng thái ví và dấu vết điều chỉnh của thành viên thuộc phạm vi phụ trách.
- **Kiểm thử liên quan** — [CRED-IT-04](testing.md#cred-it-04), [CRED-IT-09](testing.md#cred-it-09), [CRED-IT-12](testing.md#cred-it-12), [CRED-CT-03](testing.md#cred-ct-03), [CRED-CT-05](testing.md#cred-ct-05).

## UC-CREDIT-03 — Cộng hoặc trừ credit

- **Tác nhân** — Quản trị viên có quyền `user.account.adjust_credit` (migration không cấp sẵn cho vai trò nào; chỉ quản trị viên cao nhất có mặc định).
- **Điều kiện trước** — `FLOWCORTEX_CREDITS_ENABLED=true`, quản trị viên mở ví của thành viên trong phạm vi quản lý và tài khoản thành viên đã xác nhận email.
- **Luồng chính** — Quản trị viên chọn cộng hoặc trừ, nhập số nguyên credit (từ `1` đến `FLOWCORTEX_CREDITS_ADJUSTMENT_LIMIT`) và lý do (tối đa 500 ký tự), bấm **Tiếp tục** để xem trước số dư mới trong hộp thoại xác nhận, rồi nhập mật khẩu của chính mình. Giao diện gọi `POST /api/v1/me/step-up` (mục đích `CREDIT_ADJUSTMENT`) lấy bằng chứng dùng một lần (`stepUpProof`), sau đó gọi `POST /api/v1/admin/users/{userId}/credits/adjustments` kèm `idempotencyKey`. Hệ thống tiêu thụ bằng chứng, mở một giao dịch duy nhất để ghi `credit_adjustment`, tạo ví nếu chưa có, cập nhật `credit_wallet` và ghi bút toán `adjustment` vào `credit_ledger`. Sau khi giao dịch hoàn tất, hệ thống ghi nhật ký quản trị `user.adjust_credit` và trả số dư mới.
- **Luồng thay thế** — Gửi lại yêu cầu với cùng `idempotencyKey` và cùng nội dung (kể cả đồng thời hoặc sau khi lỗi mạng và đóng mở lại hộp thoại) trả lại kết quả lần đầu và chỉ di chuyển ví đúng một lần. Khi thành viên chưa có ví, lần cộng đầu tiên tự khởi tạo `credit_wallet`.
- **Ngoại lệ** —
  - Số credit bằng `0`, âm (độ lớn bằng `0`) hoặc vượt `FLOWCORTEX_CREDITS_ADJUSTMENT_LIMIT` bị chặn tại biểu mẫu và API trả `422` (`CREDIT_ADJUSTMENT_AMOUNT`). Lý do rỗng trả `400`.
  - Mật khẩu xác nhận sai trả `422` tại `POST /api/v1/me/step-up` và không gửi yêu cầu điều chỉnh. Thiếu hoặc dùng lại `stepUpProof` (kể cả bằng chứng đã dùng cho yêu cầu bị từ chối) trả `403` (`STEP_UP_REQUIRED`).
  - Lần trừ vượt số dư hiện có (kể cả khi chạy đồng thời với một lần trừ khác, một lần tính phí hoặc một lần tạm giữ) bị hủy toàn bộ giao dịch và trả `422` (`CREDIT_ADJUSTMENT_BELOW_ZERO`).
  - Tài khoản chưa xác nhận email trả `422` (`CREDIT_ADJUSTMENT_UNCONFIRMED`).
  - Dùng lại `idempotencyKey` cho nội dung khác trả `409` (`IDEMPOTENCY_KEY_REUSED`).
  - Thiếu quyền `user.account.adjust_credit` trả `403`; thành viên ngoài phạm vi trả `404`.
- **Kết quả** — Số dư ví của thành viên cập nhật nguyên tử cùng bản ghi `credit_adjustment`, bút toán `credit_ledger` và nhật ký kiểm toán `admin_audit_event`.
- **Kiểm thử liên quan** — [CRED-IT-04](testing.md#cred-it-04) đến [CRED-IT-13](testing.md#cred-it-13), [CRED-IT-15](testing.md#cred-it-15), [CRED-CT-04](testing.md#cred-ct-04).

## Quy tắc nghiệp vụ và cấu hình

### Cấu hình tính năng

- `FLOWCORTEX_CREDITS_ENABLED` (mặc định `false`): công tắc bật/tắt toàn bộ API đọc sổ, số dư và điều chỉnh credit. Khi tắt, API trả `503`, tab **Sổ Credit** bị ẩn và trang ví trong Admin báo tính năng đang tắt.
- `FLOWCORTEX_CREDITS_ADJUSTMENT_LIMIT` (mặc định `10000`): hạn mức tối đa số credit cho mỗi lần quản trị viên cộng hoặc trừ.

### Loại bút toán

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

### Phần credit của gói

`credit_wallet.plan_balance` là phần số dư đến từ [gói tháng](../plan-catalogue/README.md), từ `0` đến `balance`; `GET /api/v1/credits/balance` trả giá trị này ở `planBalance`.

- Phí bước workflow và tạm giữ credit trừ từ `plan_balance` trước; hoàn phí và nhả tạm giữ trả đúng về phần đã trừ.
- Quản trị viên trừ credit lấy từ `plan_balance` trước; credit tặng, nạp thêm và quản trị viên cộng nằm ngoài `plan_balance`.
- Thu hồi một lần mua lấy phần ngoài gói trước.
- Khi gói bắt đầu, credit của gói được cộng một lần (`PLAN`); nâng cấp chuyển tiếp phần chưa dùng đến mức trần bằng credit của gói mới, phần dư còn lại của kỳ cũ bị xóa bằng bút toán `EXPIRY`. Sự kiện cấp credit của gói mới đến trước gói cũ bị trì hoãn (ném `IllegalStateException`) cho tới khi kỳ trước đã được cấp.
- **Lưu ý hiện hành:** Cho đến khi có phần gia hạn, credit của gói vẫn tiêu được sau khi kỳ kết thúc.
- "Credit đã cấp" (`granted`) cộng `grant`, `adjustment`, `purchase`, `topup`, `reversal`, `plan` và `expiry` (số âm), nên tổng đã dùng (`granted − balance`) không đổi khi quản trị viên điều chỉnh, khi credit của gói hết hạn hoặc khi thành viên [nạp credit](../credit-topup/README.md). Tổng chi tiêu và phí của lượt chạy chỉ tính `debit` và `refund`.

## Sơ đồ use case

![Use case credit](diagrams/images/use-case.svg)

[Nguồn PlantUML](diagrams/source/use-case.puml)

## Sơ đồ hoạt động

![Hoạt động điều chỉnh credit](diagrams/images/activity.svg)

[Nguồn PlantUML](diagrams/source/activity.puml) · [ERD](../../ERD.md)

## Sơ đồ tuần tự

![Tuần tự xem sổ và điều chỉnh credit](diagrams/images/sequence.svg)

[Nguồn PlantUML](diagrams/source/sequence.puml)

## Sơ đồ lớp miền

![Các lớp miền của tính năng credit](diagrams/images/domain-class.svg)

Sơ đồ mô tả ví credit (`CreditWallet`), các bút toán sổ cái bất biến (`CreditLedgerEntry`), bản ghi điều chỉnh có khóa lặp lại (`CreditAdjustment`), tạm giữ trước (`CreditReservation`) và bản ghi cấp credit gói tháng (`PlanCreditRepository.Grant`). [Nguồn PlantUML](diagrams/source/domain-class.puml) · [ERD](../../ERD.md)

## Kiểm thử

Danh mục chi tiết từng ca kiểm thử Integration, Component và Nghiệm thu thủ công nằm tại [testing.md](testing.md):

- **Integration test (backend):** [CRED-IT-01](testing.md#cred-it-01) đến [CRED-IT-15](testing.md#cred-it-15) trong [`CreditLedgerAdjustmentIT.java`](../../../backend/boot/app/src/test/java/com/flowcortex/app/credit/CreditLedgerAdjustmentIT.java) và [`PlanCreditsIT.java`](../../../backend/boot/app/src/test/java/com/flowcortex/app/credit/PlanCreditsIT.java).
- **Component test (frontend & admin):** [CRED-CT-01](testing.md#cred-ct-01) đến [CRED-CT-05](testing.md#cred-ct-05) trong [`CreditLedgerPage.test.tsx`](../../../frontend/src/features/credits/CreditLedgerPage.test.tsx) và [`MemberCreditsPage.test.tsx`](../../../admin/src/features/credits/MemberCreditsPage.test.tsx).
- **Nghiệm thu thủ công:** [CRED-AC-01](testing.md#cred-ac-01).
