# Bảng giá gói tháng

Thành viên xem bốn gói tháng, mua một gói trả phí hoặc nâng lên gói cao hơn bằng [chuyển khoản VietQR mô phỏng](../credit-topup/README.md). **Đây là mô phỏng: không có ngân hàng và không có tiền.** Mua kỳ tiếp theo, chuyển về gói Miễn phí kèm xóa credit gói khi hết kỳ, và tua thời gian để thử chưa được làm.

**Cho đến khi có phần gia hạn, credit của gói còn lại vẫn tiêu được sau khi kỳ kết thúc.** Lần mua gói sau đó mới xóa phần còn lại này.

Phần máy chủ nằm trong `backend/modules/billing/` (gói `catalog`, `plan`, `vietqr`) và `backend/modules/credit/`. Phần giao diện nằm trong `frontend/src/features/billing/`.

## UC-PLAN-01 — Xem bảng giá gói tháng và khuyến mãi

- **Tác nhân** — Khách truy cập hoặc Thành viên.
- **Điều kiện trước** — Hệ thống đã chạy migration bảng giá (`pricing_tier`, `pricing_tier_version`, `price_campaign`, `pricing_sale_price`).
- **Luồng chính** — Người dùng mở `/billing/plans` (hoặc `/pricing` chuyển hướng về đây). Giao diện gọi `GET /api/v1/billing/plans` (tuyến công khai, luôn trả giá mới nhất kể cả khi công tắc thanh toán tắt) để hiển thị 4 gói (Miễn phí, Cơ bản, Nâng cao nổi bật, Chuyên nghiệp) với giá niêm yết gồm VAT, credit hằng tháng, bản chữ tiếng Việt/Anh và giá khuyến mãi `cycles[].sale` nếu đang có chiến dịch chạy. Thành viên đã đăng nhập cũng đọc trạng thái gói đang chạy qua `GET /api/v1/billing/plan`. Khi `credits: true` và `simulatedTopups: true`, nút «Nâng cấp» trên header/ngăn điều hướng và dải khuyến mãi (có thể đóng lưu ở `localStorage`) hiển thị mức giảm lớn nhất.
- **Luồng thay thế** — Khi đang có gói trả phí, trang hiển thị thẻ «Gói hiện tại» (tên gói, ngày hết kỳ, số ngày còn lại, credit của gói còn lại và credit mua/tặng còn lại) và ẩn thẻ Miễn phí. Khi thanh toán chưa mở (`credits` hoặc `simulatedTopups` tắt), trang vẫn hiện giá đầy đủ nhưng nút gói trả phí ghi «Sắp mở bán» và không bấm được.
- **Ngoại lệ** — Nếu không đọc được gói hiện tại, các lối vào xử lý như chưa có gói, còn trang gói hiện nút thử lại và chặn mua. Nếu không đọc được danh sách gói, trang báo lỗi kèm nút thử lại.
- **Kết quả** — Người dùng so sánh đầy đủ 4 gói, giá niêm yết, giá khuyến mãi và trạng thái gói hiện tại của mình.
- **Kiểm thử liên quan** — [PLAN-IT-01](testing.md#plan-it-01), [PLAN-IT-02](testing.md#plan-it-02), [PLAN-IT-03](testing.md#plan-it-03), [PLAN-UT-01](testing.md#plan-ut-01), [PLAN-CT-01](testing.md#plan-ct-01) đến [PLAN-CT-06](testing.md#plan-ct-06).

## UC-PLAN-02 — Mua gói tháng hoặc nâng cấp gói

- **Tác nhân** — Thành viên đã đăng nhập.
- **Điều kiện trước** — `GET /api/v1/features` trả đồng thời `credits: true` và `simulatedTopups: true`.
- **Luồng chính** —
  1. Nếu đang ở gói Miễn phí (hoặc kỳ cũ đã hết), thành viên bấm nút gói trả phí để gọi `POST /api/v1/billing/plan-orders` (`{planId, replaceOrderId?}`) mở đơn chuyển khoản VietQR mô phỏng và chuyển tới `/billing/topups/{orderId}`.
  2. Nếu đang có gói trả phí và chọn gói cao hơn, giao diện mở trang xác nhận `/billing/plans/upgrade/{planId}`; đơn chỉ được tạo khi thành viên bấm nút thanh toán.
  3. Máy chủ lấy giá niêm yết hoặc giá khuyến mãi đang chạy cùng lượng credit từ catalogue tại thời điểm mở đơn và cố định cho đơn đó (không đổi nếu khuyến mãi kết thúc trước khi đơn hết hạn).
- **Luồng thay thế** — Vì đơn mở dùng chung giữa mua gói và nạp credit, nếu thành viên đã có một đơn đang chờ thanh toán, giao diện mở hộp thoại chọn tiếp tục đơn cũ hoặc hủy đơn cũ để tạo đơn mới (`replaceOrderId`). Khi thành viên chọn gói thấp hơn gói đang chạy, giao diện chỉ mở hộp thoại giải thích, không tạo đơn.
- **Ngoại lệ** — Gói Miễn phí, gói không tồn tại hoặc ngừng bán trả `404` (`plan_not_found`); gói đang chạy trả `409` (`plan_already_active`); gói thấp hơn trả `409` (`plan_change_not_allowed`) kèm `planId` và `endsAt`. Thành viên khác không xem được đơn gói hoặc gói của người mua.
- **Kết quả** — Một đơn `plan_purchase` ở trạng thái `pending` được tạo với mức giá và credit đã khóa theo catalogue.
- **Kiểm thử liên quan** — [PLAN-IT-04](testing.md#plan-it-04), [PLAN-CT-07](testing.md#plan-ct-07).

## UC-PLAN-03 — Kích hoạt kỳ gói và cấp bù credit khi thanh toán hoàn tất

- **Tác nhân** — Thành viên (xem kết quả), Cổng thanh toán mô phỏng (gửi xác nhận thanh toán) và Bộ đối soát định kỳ (`credit.plan-credit-reconcile`).
- **Điều kiện trước** — Đơn `plan_purchase` đã được thanh toán thành công qua luồng VietQR mô phỏng.
- **Luồng chính** — Khi đơn chuyển sang `succeeded`, hệ thống kích hoạt kỳ gói mới kéo dài đúng 1 tháng lịch theo giờ Việt Nam (`Asia/Ho_Chi_Minh`, tháng ngắn lấy ngày cuối tháng). Nếu là nâng cấp, kỳ cũ kết thúc sớm ngay (`ended_early_at`), và sự kiện sau commit kích hoạt `PlanCredits.grant` cộng credit gói mới vào ví (`PLAN`), chuyển tiếp phần `plan_balance` chưa dùng tối đa bằng credit của gói mới và ghi `EXPIRY` cho phần vượt trần hoặc phần kỳ cũ hết hạn. Màn hình `/billing/topups/{orderId}` chỉ báo «đã kích hoạt» sau khi kỳ đang chạy và credit đã vào ví.
- **Luồng thay thế** — Nếu sự kiện cấp credit bị lỡ sau khi hết số lần thử lại, job `credit.plan-credit-reconcile` chạy mỗi 5 phút lấy tối đa 200 kỳ đã bắt đầu quá 2 phút mà `credited_at IS NULL` (cũ nhất trước) để cấp bù đúng một lần. Đơn hết hạn nhưng nhận tiền muộn vẫn kích hoạt gói nếu lúc đó chưa có gói nào đang chạy.
- **Ngoại lệ** — Nếu tiền đến khi thành viên đã có gói cùng bậc hoặc cao hơn đang chạy (hoặc hai giao dịch đến đồng thời), hệ thống ghi nhận khoản đã trả và đưa vào [danh sách cần kiểm tra](../credit-topup/README.md#khoản-cần-kiểm-tra) với lý do `plan_not_applicable`, không thay đổi gói hay credit. Đơn gói không hoàn tiền được. Kỳ cấp bù tiếp tục lỗi giữ nguyên trạng thái chờ và ghi log `plan_reconcile_failed`.
- **Kết quả** — Thành viên có đúng một kỳ gói đang chạy và số dư `plan_balance` được cấp nguyên tử, chống lặp.
- **Kiểm thử liên quan** — [PLAN-IT-05](testing.md#plan-it-05), [PLAN-UT-02](testing.md#plan-ut-02), [PLAN-CT-08](testing.md#plan-ct-08).

## Khi nào hiện ra

Trang gói luôn hiện giá; địa chỉ `/pricing` dẫn về trang này. Mua gói, nút «Nâng cấp», dải khuyến mãi và liên kết ở lời từ chối chỉ có khi [màn hình nạp credit](../credit-topup/README.md#bật-tính-năng) dùng được, tức `GET /api/v1/features` trả cả `credits: true` và `simulatedTopups: true`. Không có công tắc riêng. Ở nơi khác (kể cả production) trang gói báo chưa mở thanh toán, nút của các gói trả phí ghi «Sắp mở bán» và không bấm được.

`GET /api/v1/billing/plans` là tuyến công khai và **luôn trả giá mới ở mọi môi trường đã chạy migration**, kể cả khi công tắc tắt.

## Bốn gói

| Gói | Giá niêm yết (VND/tháng, gồm VAT) | Credit mỗi tháng | Giá Holiday Sale (VND) | Giảm |
|---|---|---|---|---|
| Miễn phí | 0 | 0 | không có | |
| Cơ bản | 799.000 | 140.000 | 449.000 | 44% |
| Nâng cao (nổi bật) | 1.999.000 | 350.000 | 1.099.000 | 45% |
| Chuyên nghiệp | 5.199.000 | 950.000 | 2.699.000 | 48% |

Tên, khẩu hiệu và quyền lợi lấy từ catalogue của Xood ngày 2026-12-22, tiếng Việt và tiếng Anh. Migration `V2026.12.23.060__plan_sale_prices.sql` ngừng bán các phiên bản giá cũ (dòng vẫn được giữ), thêm phiên bản mới và đầu trang migration ghi cách hoàn tác. Trang gói Miễn phí không ghi dòng credit: lượng credit tặng khi đăng ký thuộc module `credit` và không tuyến công khai nào trả nó.

Một số dòng quyền lợi (dùng trong 30 ngày, tối đa 2 video…) Nodi **chưa áp dụng**; phải sửa trước khi bán thật.

## Khuyến mãi

«Holiday Sale» (`hs2026`) chạy từ 2026-12-05 00:00 đến 2027-01-05 23:59 giờ Việt Nam, tính cả hai đầu. Máy chủ quyết định khuyến mãi có đang chạy hay không và trả nó ở `cycles[].sale`: `{priceVnd, percent, campaign: {slug, name, nameEn, startsAt, endsAt}}`, hoặc `null`. `priceVnd` của chu kỳ vẫn là giá niêm yết. `percent` là phần trăm giảm làm tròn nửa lên.

- Giá khuyến mãi gắn với **một phiên bản giá**, nên giá niêm yết mới không thừa hưởng khuyến mãi cũ.
- Giá khuyến mãi bằng hoặc cao hơn giá niêm yết bị bỏ qua.
- Hai chiến dịch cùng chạy thì lấy giá thấp hơn, bằng nhau thì theo `slug`.

Chưa có màn hình quản trị; chiến dịch mới được thêm bằng migration.

## Mua và nâng cấp

- **Đang ở gói Miễn phí** (kể cả kỳ đã hết): thẻ Miễn phí ghi «Đang sử dụng», nút của gói trả phí mở đơn ngay (`POST /api/v1/billing/plan-orders` với `{planId, replaceOrderId?}`).
- **Đang có gói:** trang hiện thẻ «Gói hiện tại» (tên, ngày hết kỳ và số ngày còn lại, credit của gói còn lại, credit đã mua và được tặng còn lại) và bỏ thẻ Miễn phí. Gói đang chạy ghi «Đang sử dụng». Gói cao hơn dẫn tới trang xác nhận `/billing/plans/upgrade/{planId}`; trang này chỉ mở đơn khi bấm nút thanh toán và đưa mọi trường hợp không áp dụng về trang gói. Gói thấp hơn chỉ mở hộp thoại giải thích, không tính tiền.
- **Giá và credit** do máy chủ lấy từ catalogue lúc mở đơn (giá khuyến mãi nếu đang chạy) và giữ nguyên cho đơn đó. Gói Miễn phí, gói lạ hoặc ngừng bán trả `404` `plan_not_found`; gói đang chạy trả `409` `plan_already_active`, gói thấp hơn trả `409` `plan_change_not_allowed`, kèm `planId` và `endsAt`.
- **Một đơn mở** dùng chung cho gói và nạp credit; hộp thoại «tiếp tục hay tạo mới» giống nhau.
- **Đơn đã trả:** gói bắt đầu ngay, kéo dài một tháng theo giờ Việt Nam (tháng ngắn thì đến ngày cuối). Nâng cấp kết thúc kỳ cũ ngay, trả đủ giá gói mới; credit chưa dùng của gói cũ chuyển tiếp, tối đa bằng credit mỗi tháng của gói mới.
- **Tiền đến khi gói không còn áp dụng được** (gói cùng bậc hoặc cao hơn đang chạy): khoản được ghi đã trả, vào [danh sách cần kiểm tra](../credit-topup/README.md#khoản-cần-kiểm-tra) với lý do `plan_not_applicable`, không đổi gói và credit.
- **Màn hình thanh toán** dùng chung `/billing/topups/{orderId}`. Nó chỉ báo gói đã kích hoạt khi kỳ đang chạy và credit đã vào ví; trước đó nói đã nhận tiền và đang xử lý.
- **Cấp credit bị lỡ** (sự kiện đã hết số lần thử lại): tác vụ `credit.plan-credit-reconcile` chạy 5 phút một lần, lấy các kỳ bắt đầu quá 2 phút mà chưa có credit, cũ nhất trước, tối đa 200 kỳ mỗi lượt, và cấp một lần. Kỳ cấp lỗi vẫn ở lại danh sách và được ghi log `plan_reconcile_failed`.
- **Lịch sử và sổ credit** nêu tên gói và nhãn thử nghiệm; sổ credit có loại `PLAN` (cộng) và `EXPIRY` (hết hạn). Đơn gói không hoàn tiền được.
- **Credit của gói được tiêu trước.** Xem [sổ credit](../credits/README.md#phần-credit-của-gói).

## Đường tới bảng giá

- **Tab «Gói tháng»** là tab đầu của khu thanh toán, kể cả khi thanh toán chưa mở.
- **«Nâng cấp»** nằm ở header từ 1024px, ở ngăn điều hướng khi hẹp hơn. Khi có khuyến mãi nó ghi phần trăm giảm lớn nhất và nêu tên chiến dịch cho trình đọc màn hình. Không đọc được danh sách gói thì nút vẫn còn, không có phần trăm. Thành viên ở gói cao nhất không thấy nút.
- **Dải khuyến mãi** nằm trên header và cuộn đi cùng trang, ghi tên chiến dịch, mức giảm lớn nhất và ngày cuối theo giờ Việt Nam. Đóng rồi thì ẩn cho chiến dịch đó trên trình duyệt đó (`localStorage`); trình duyệt chặn lưu trữ thì chỉ ẩn trong lần truy cập. Không hiện ở trình dựng workflow và chat.
- **Lời từ chối vì thiếu credit** dẫn thành viên chưa có gói sang trang gói, thành viên đang có gói sang trang nạp.
- **Trang nạp và lịch sử trống** dẫn thành viên chưa có gói sang trang gói.

Không đọc được gói hiện tại thì các lối vào xử lý như thành viên chưa có gói, còn trang gói và trang nạp có nút thử lại và không cho mua. Gói nổi bật chỉ nói rẻ hơn mỗi credit so với gói Cơ bản khi điều đó đúng ở giá đang hiện.

Dữ liệu: [giá khuyến mãi](../../ERD.md#giá-khuyến-mãi-của-gói-tháng-v20261223060), [kỳ gói](../../ERD.md#mua-và-nâng-cấp-gói-tháng-v20261223960).

## Sơ đồ use case

![Use case bảng giá và mua gói tháng](diagrams/images/use-case.svg)

[Nguồn PlantUML](diagrams/source/use-case.puml)

## Sơ đồ hoạt động

![Hoạt động chọn, mua và kích hoạt gói tháng](diagrams/images/activity.svg)

[Nguồn PlantUML](diagrams/source/activity.puml)

## Sơ đồ tuần tự

![Tuần tự mua, nâng cấp gói và cấp credit](diagrams/images/sequence.svg)

[Nguồn PlantUML](diagrams/source/sequence.puml)

## Sơ đồ lớp miền

![Các lớp miền của bảng giá và kỳ gói tháng](diagrams/images/domain-class.svg)

Sơ đồ mô tả quan hệ giữa gói (`CatalogueReader.PlanRow`), chu kỳ giá (`CatalogueReader.CycleRow`), giá khuyến mãi (`CatalogueReader.SaleRow`), sự kiện chuyển trạng thái thanh toán (`PaymentStatusChangedEvent`), kỳ gói đã kích hoạt (`StartedPlans.StartedPlan`) và bản ghi cấp credit gói (`PlanCreditRepository.Grant`). [Nguồn PlantUML](diagrams/source/domain-class.puml) · [ERD](../../ERD.md#mua-và-nâng-cấp-gói-tháng-v20261223960)

## Kiểm thử

Danh mục chi tiết từng ca kiểm thử Unit, Component, Integration và Thủ công nằm tại [testing.md](testing.md):

- **Unit test (backend):** [PLAN-UT-01](testing.md#plan-ut-01), [PLAN-UT-02](testing.md#plan-ut-02).
- **Component test (frontend):** [PLAN-CT-01](testing.md#plan-ct-01) đến [PLAN-CT-08](testing.md#plan-ct-08).
- **Integration test (backend):** [PLAN-IT-01](testing.md#plan-it-01) đến [PLAN-IT-05](testing.md#plan-it-05).
- **Nghiệm thu thủ công:** [PLAN-MT-01](testing.md#plan-mt-01).
