# Bảng giá gói tháng

Thành viên xem bốn gói tháng, mua một gói trả phí, nâng lên gói cao hơn hoặc mua sẵn kỳ tiếp theo bằng [chuyển khoản VietQR mô phỏng](../credit-topup/README.md). **Đây là mô phỏng: không có ngân hàng và không có tiền.** Hết kỳ thì credit gói chưa dùng bị xóa và thành viên về gói Miễn phí, trừ khi đã mua kỳ tiếp theo. Để thử mà không chờ một tháng, thành viên [tua ngày gói của mình](#tua-thời-gian-để-thử).

Phần máy chủ nằm trong `backend/modules/billing/` (gói `catalog`, `plan`, `vietqr`) và `backend/modules/credit/`. Phần giao diện nằm trong `frontend/src/features/billing/`.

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

- **Đang ở gói Miễn phí** (kể cả kỳ đã hết): thẻ Miễn phí ghi «Đang sử dụng», nút của gói trả phí mở đơn ngay (`POST /api/v1/billing/plan-orders` với `{planId, replaceOrderId?, forNextPeriod?}`).
- **Đang có gói:** trang hiện thẻ «Gói hiện tại» (tên, ngày hết kỳ và số ngày còn lại, credit của gói còn lại, credit đã mua và được tặng còn lại) và bỏ thẻ Miễn phí. Gói đang chạy ghi «Đang sử dụng». Gói cao hơn dẫn tới trang xác nhận `/billing/plans/upgrade/{planId}`; trang này chỉ mở đơn khi bấm nút thanh toán và đưa mọi trường hợp không áp dụng về trang gói. Gói thấp hơn chỉ mở hộp thoại giải thích, không tính tiền: trước 7 ngày cuối kỳ hộp thoại nêu ngày mua được kỳ tiếp theo, trong 7 ngày cuối thì dẫn sang trang gia hạn. Khi đã mua kỳ tiếp theo, cả gói cao hơn lẫn gói thấp hơn chỉ mở hộp thoại giải thích.
- **Giá và credit** do máy chủ lấy từ catalogue lúc mở đơn (giá khuyến mãi nếu đang chạy) và giữ nguyên cho đơn đó. Gói Miễn phí, gói lạ hoặc ngừng bán trả `404` `plan_not_found`. Mua cho bây giờ: gói đang chạy trả `409` `plan_already_active`, gói thấp hơn trả `409` `plan_change_not_allowed`, kèm `planId`, `endsAt` và `renewalOpensAt`; đang có kỳ tiếp theo thì nâng cấp trả `409` `next_plan_waiting`.
- **Một đơn mở** dùng chung cho gói và nạp credit; hộp thoại «tiếp tục hay tạo mới» giống nhau. Đơn cho kỳ tiếp theo là một mặt hàng khác với đơn nâng cấp của cùng gói (`<gói>:monthly-next` so với `<gói>:monthly`, mô tả có «kỳ tiếp theo»).
- **Đơn đã trả:** khi không có gói nào đang chạy, gói bắt đầu ngay, kéo dài một tháng theo giờ Việt Nam (tháng ngắn thì đến ngày cuối). Đơn mua cho bây giờ, gói cao hơn gói đang chạy và chưa có kỳ tiếp theo thì nâng cấp: kỳ cũ kết thúc ngay, trả đủ giá gói mới; credit chưa dùng của gói cũ chuyển tiếp, tối đa bằng credit mỗi tháng của gói mới. Mọi đơn khác khi chưa có kỳ tiếp theo thành **kỳ tiếp theo**, kể cả đơn mở cho bây giờ hoặc mở trước 7 ngày cuối.
- **Tiền đến khi đã có kỳ tiếp theo:** khoản được ghi đã trả, vào [danh sách cần kiểm tra](../credit-topup/README.md#khoản-cần-kiểm-tra) với lý do `plan_not_applicable`, không đổi gói và credit.
- **Màn hình thanh toán** dùng chung `/billing/topups/{orderId}`. Nó chỉ báo gói đã kích hoạt khi kỳ đang chạy và credit đã vào ví; trước đó nói đã nhận tiền và đang xử lý. Gói mua cho kỳ tiếp theo (`plan.outcome: scheduled`, kèm `startsAt`) thì nói đã đặt lịch, ngày bắt đầu và credit được cộng lúc đó, không cộng gì ngay. Chi tiết thanh toán cũng vậy (`creditStatus: scheduled`, `planStartsAt`). Danh sách lịch sử thanh toán ghi số credit kèm ngày được cộng («+N Điểm từ {ngày}»).
- **Lịch sử và sổ credit** nêu tên gói và nhãn thử nghiệm; sổ credit có loại `PLAN` (cộng) và `EXPIRY` (hết hạn). Đơn gói không hoàn tiền được.
- **Credit của gói được tiêu trước.** Xem [sổ credit](../credits/README.md#phần-credit-của-gói).

## Mua kỳ tiếp theo

- **Khi nào mua được:** từ 00:00 giờ Việt Nam của ngày cách ngày hết kỳ 7 ngày cho đến khi hết kỳ, khi chưa mua kỳ tiếp theo. Mua được mọi gói trả phí đang bán, giá là giá của ngày mở đơn (hết đợt khuyến mãi thì là giá niêm yết). Chỉ một kỳ được chờ.
- **Từ chối** (`409`, không lưu gì): chưa tới 7 ngày cuối trả `renewal_not_open` kèm `opensAt` và `endsAt`; đã có kỳ tiếp theo trả `next_plan_waiting` kèm `planId`, `name`, `nameEn`, `startsAt`; không có gói đang chạy trả `no_running_plan`.
- **Trang gia hạn** `/billing/renew` hiện các gói trả phí, gợi ý gói đang chạy («Gia hạn gói này») và nêu mỗi gói khác hơn hoặc kém bao nhiêu credit mỗi tháng và giá theo giá hôm nay. Gói đang chạy không còn bán thì không gợi ý gói nào và không nêu chênh lệch. Khi chưa mua được, trang nêu lý do thay cho các gói: chưa tới ngày, đã đặt lịch, hoặc cần một gói trả phí đang chạy. Trang chỉ có khi thanh toán mở cho thành viên; nơi khác đưa về trang gói.
- **Thông báo trên trang gói:** trong 7 ngày cuối khi chưa mua kỳ tiếp theo, thẻ «Gói hiện tại» báo số ngày còn lại và có nút «Gia hạn». Đã mua thì thẻ nêu gói chờ và ngày bắt đầu. Trong 7 ngày đầu của một kỳ mua sẵn, thẻ báo kỳ mới đã bắt đầu, credit được cộng và credit của kỳ trước đã hết hiệu lực.

## Khi kỳ kết thúc

- **Kỳ tiếp theo** chạy từ đúng thời điểm đó. Không có thì thành viên ở gói Miễn phí, **không được tặng thêm credit**.
- **Credit của gói** chưa dùng bị xóa (`EXPIRY`); credit đã mua và được tặng giữ nguyên. Credit của gói quay về ví sau đó (một bước chạy bị lỗi được hoàn) cũng bị xóa theo cách đó.
- **Chậm khoảng một phút.** Việc xóa và cấp credit của kỳ mua sẵn do tác vụ `credit.plan-credit-reconcile` chạy mỗi phút làm, nên trong khoảng một phút sau khi hết kỳ, credit cũ vẫn còn tiêu được và credit mới chưa vào ví. Trạng thái gói (tên gói, quyền nạp thêm) đổi đúng thời điểm vì đọc theo ngày.
- **Tác vụ** cập nhật từng thành viên trong một giao dịch riêng: người có kỳ đã bắt đầu mà chưa có credit (kỳ mua sẵn không chờ; kỳ khác chờ sự kiện 2 phút), và người còn credit gói mà không còn gói. Một thành viên lỗi được ghi log `plan_reconcile_failed` và không chặn người khác.
- **Trang gói** trong 30 ngày sau khi hết kỳ, hoặc đến khi có gói mới, báo thành viên đã về gói Miễn phí, số credit gói đã hết hiệu lực (khi đã biết; `lastPlanExpiry` của `GET /api/v1/credits/balance` cùng `periodId` với `ended` của `GET /api/v1/billing/plan`) và số credit đã mua và được tặng còn lại.

## Tua thời gian để thử

Ai trả được bằng chuyển khoản mô phỏng thì thấy thẻ «Bảng thử nghiệm» bên cạnh thẻ gói đang chạy. `POST /api/v1/billing/plan/simulated-time` với `{to: "renewal_window" | "period_end"}` dời ngày của **riêng kỳ đang chạy và kỳ tiếp theo của người gọi** sớm lại: tới còn đúng 7 ngày, hoặc tới hết kỳ. Đồng hồ máy chủ, giá, đơn và thành viên khác không đổi. Đang trong 7 ngày cuối thì nút thứ nhất bị khóa và nêu lý do; API trả `409` `already_in_renewal_window`, không có gói trả `409` `no_running_plan`, công tắc tắt trả `503`. Sau khi tua tới hết kỳ, trang đọc lại số dư mỗi giây, tối đa 10 lần, cho tới khi thấy credit đã đổi.

## Đường tới bảng giá

- **Tab «Gói tháng»** là tab đầu của khu thanh toán, kể cả khi thanh toán chưa mở.
- **«Nâng cấp»** nằm ở header từ 1024px, ở ngăn điều hướng khi hẹp hơn. Khi có khuyến mãi nó ghi phần trăm giảm lớn nhất và nêu tên chiến dịch cho trình đọc màn hình. Không đọc được danh sách gói thì nút vẫn còn, không có phần trăm. Thành viên ở gói cao nhất không thấy nút.
- **Dải khuyến mãi** nằm trên header và cuộn đi cùng trang, ghi tên chiến dịch, mức giảm lớn nhất và ngày cuối theo giờ Việt Nam. Đóng rồi thì ẩn cho chiến dịch đó trên trình duyệt đó (`localStorage`); trình duyệt chặn lưu trữ thì chỉ ẩn trong lần truy cập. Không hiện ở trình dựng workflow và chat.
- **Lời từ chối vì thiếu credit** dẫn thành viên chưa có gói sang trang gói, thành viên đang có gói sang trang nạp.
- **Trang nạp và lịch sử trống** dẫn thành viên chưa có gói sang trang gói.

Không đọc được gói hiện tại thì các lối vào xử lý như thành viên chưa có gói, còn trang gói và trang nạp có nút thử lại và không cho mua. Gói nổi bật chỉ nói rẻ hơn mỗi credit so với gói Cơ bản khi điều đó đúng ở giá đang hiện.

Ca kiểm thử: [testing.md](testing.md). Dữ liệu: [giá khuyến mãi](../../ERD.md#giá-khuyến-mãi-của-gói-tháng-v20261223060), [kỳ gói](../../ERD.md#mua-và-nâng-cấp-gói-tháng-v20261223960), [hết kỳ](../../ERD.md#hết-kỳ-gói-v20261224130).
