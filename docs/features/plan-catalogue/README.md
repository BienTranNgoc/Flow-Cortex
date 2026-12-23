# Bảng giá gói tháng

**Chưa mua được gói nào.** Thành viên xem bốn gói tháng, giá niêm yết và giá khuyến mãi; nút của gói trả phí ghi «Sắp mở bán» và không làm gì. Mua, nâng cấp, gia hạn, gói hiện tại của thành viên và quy tắc "phải có gói trả phí mới được nạp" chưa được làm.

Phần máy chủ nằm trong `backend/modules/billing/` (gói `catalog`). Phần giao diện nằm trong `frontend/src/features/billing/`.

## Khi nào hiện ra

Trang gói, nút «Nâng cấp», dải khuyến mãi và liên kết ở lời từ chối chỉ hiện khi [màn hình nạp credit](../credit-topup/README.md#bật-tính-năng) dùng được, tức `GET /api/v1/features` trả cả `credits: true` và `simulatedTopups: true`. Không có công tắc riêng. Ở nơi khác (kể cả production hiện nay) địa chỉ `/billing/plans` chỉ báo chưa mở thanh toán và không trang nào dẫn tới nó.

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

## Đường tới bảng giá

- **Tab «Gói tháng»** là tab đầu của khu thanh toán.
- **«Nâng cấp»** nằm ở header từ 1024px, ở ngăn điều hướng khi hẹp hơn. Khi có khuyến mãi nó ghi phần trăm giảm lớn nhất và nêu tên chiến dịch cho trình đọc màn hình. Không đọc được danh sách gói thì nút vẫn còn, không có phần trăm.
- **Dải khuyến mãi** nằm trên header và cuộn đi cùng trang, ghi tên chiến dịch, mức giảm lớn nhất và ngày cuối theo giờ Việt Nam. Đóng rồi thì ẩn cho chiến dịch đó trên trình duyệt đó (`localStorage`); trình duyệt chặn lưu trữ thì chỉ ẩn trong lần truy cập. Không hiện ở trình dựng workflow và chat.
- **Lời từ chối vì thiếu credit** có thêm liên kết «Nâng cấp gói» cạnh liên kết nạp credit.

Trang gói còn có dòng «Các gói trả phí sắp mở bán. Hiện bạn có thể nạp thêm credit.» dẫn sang trang nạp. Gói nổi bật chỉ nói rẻ hơn mỗi credit so với gói Cơ bản khi điều đó đúng ở giá đang hiện.

Ca kiểm thử: [testing.md](testing.md). Dữ liệu: [ERD](../../ERD.md#giá-khuyến-mãi-của-gói-tháng-v20261223060).
