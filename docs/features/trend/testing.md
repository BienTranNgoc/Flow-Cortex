# Kiểm thử danh mục và thẻ xu hướng

Danh mục ca kiểm thử tiêu biểu cho [Danh mục và thẻ xu hướng](README.md). Liên kết trỏ trực tiếp tới các assertion trong bộ test tự động của ứng dụng quản trị (`admin`).

## Component test

### TREND-CT-01

- **UC liên quan** — [UC-TREND-01](README.md#uc-trend-01--xem-danh-mục-và-thẻ-xu-hướng).
- **Mục tiêu** — Xác nhận tài khoản chỉ có `content.trend_template.view` xem được cả hai thẻ **Danh mục** và **Thẻ từ khóa** ở chế độ chỉ đọc mà không có nút ghi; đồng thời giữ vùng thông báo `status` rỗng trong cây trợ năng ngay từ lần tải đầu.
- **Điều kiện** — Tài khoản `OPERATION_MANAGER` chỉ giữ `content.trend_template.view`, hoặc tài khoản quản trị chuẩn.
- **Dữ liệu** — 3 danh mục mặc định (`nguoi`, `san-pham`, `thu-cung`) và danh sách thẻ rỗng.
- **Các bước** — Mở `/content/trend-taxonomy`, kiểm tra thông báo chỉ đọc, chuyển sang thẻ `Tags` và kiểm tra vùng `role="status"`.
- **Kết quả mong đợi** — Không có nút bấm thao tác ghi nào cho tài khoản chỉ xem; thẻ `Tags` hiện trạng thái trống; vùng `status` hiện diện trong DOM mà không bị `display: none`.
- **Liên kết kiểm thử** — [Chỉ đọc cả hai thẻ](../../../admin/src/features/trend/TrendTaxonomyPage.test.tsx#L69) · [Giữ live region trong cây trợ năng](../../../admin/src/features/trend/TrendTaxonomyPage.test.tsx#L81)

### TREND-CT-02

- **UC liên quan** — [UC-TREND-02](README.md#uc-trend-02--tạo-ẩn-xóa-và-sắp-xếp-danh-mục-xu-hướng), [UC-TREND-03](README.md#uc-trend-03--tạo-xóa-và-sắp-xếp-thẻ-xu-hướng).
- **Mục tiêu** — Xác nhận thêm danh mục đóng hộp thoại và trả tiêu điểm về nút **Add category**, thêm thẻ đầu tiên từ trạng thái trống, kiểm tra độ dài tên phía client (1–30 ký tự cho thẻ) trước khi gửi và xử lý `422 category-key-exhausted` tại trường tên tiếng Việt.
- **Điều kiện** — Tài khoản có quyền quản lý danh mục/thẻ xu hướng.
- **Dữ liệu** — Danh mục `Đồ ăn` / `Food`, thẻ `Vui` / `Fun`, tên thẻ 31 ký tự, phản hồi `422 category-key-exhausted`.
- **Các bước** — Thêm danh mục, thêm thẻ từ trạng thái rỗng, gửi tên thẻ quá 30 ký tự và gửi danh mục bị trùng hết khóa.
- **Kết quả mong đợi** — Sau thêm danh mục, tiêu điểm quay về **Add category**; thẻ đầu tiên tạo xong ẩn thông báo trống; tên sai độ dài đánh dấu `aria-invalid` và không gọi `POST`; lỗi `422` giữ hộp thoại mở và báo lỗi tại ô tiếng Việt.
- **Liên kết kiểm thử** — [Trả tiêu điểm sau khi thêm danh mục](../../../admin/src/features/trend/TrendTaxonomyPage.test.tsx#L92) · [Thêm thẻ đầu tiên](../../../admin/src/features/trend/TrendTaxonomyPage.test.tsx#L117) · [Kiểm tra độ dài tên trước khi gửi](../../../admin/src/features/trend/TrendTaxonomyPage.test.tsx#L143) · [Báo lỗi 422 category-key-exhausted](../../../admin/src/features/trend/TrendTaxonomyPage.test.tsx#L163)

### TREND-CT-03

- **UC liên quan** — [UC-TREND-02](README.md#uc-trend-02--tạo-ẩn-xóa-và-sắp-xếp-danh-mục-xu-hướng), [UC-TREND-03](README.md#uc-trend-03--tạo-xóa-và-sắp-xếp-thẻ-xu-hướng).
- **Mục tiêu** — Xác nhận khi xóa danh mục đang được mẫu sử dụng (`409 category-in-use`), giao diện nêu số mẫu ảnh hưởng và gợi ý nút **Hide instead** (`PATCH visible: false`); với thẻ đang được dùng, hộp thoại xác nhận nêu rõ số mẫu sẽ mất thẻ trước khi gửi `DELETE`.
- **Điều kiện** — Danh mục `nguoi` có `usageCount = 2` (trả `409`), thẻ `t1` có `usageCount = 4`.
- **Dữ liệu** — Phản hồi `409 category-in-use` (`templateCount: 2`), `PATCH` `{ visible: false }`.
- **Các bước** — Xác nhận xóa `People`, bấm **Hide instead**; mở hộp thoại xóa thẻ `Fun` có 4 mẫu sử dụng.
- **Kết quả mong đợi** — Danh mục chuyển sang `Hidden` qua `PATCH`; hộp thoại xóa thẻ cảnh báo `4 templates lose this tag.` trước khi phát sinh bất kỳ yêu cầu `DELETE` nào.
- **Liên kết kiểm thử** — [Gợi ý ẩn khi danh mục đang dùng 409](../../../admin/src/features/trend/TrendTaxonomyPage.test.tsx#L184) · [Cảnh báo số mẫu mất thẻ trước khi xóa](../../../admin/src/features/trend/TrendTaxonomyPage.test.tsx#L214)

### TREND-CT-04

- **UC liên quan** — [UC-TREND-02](README.md#uc-trend-02--tạo-ẩn-xóa-và-sắp-xếp-danh-mục-xu-hướng).
- **Mục tiêu** — Xác nhận di chuyển dòng gửi toàn bộ danh sách thứ tự qua `PUT /api/v1/admin/trend/taxonomy/categories/order`, thông báo vị trí mới trong live region (tự đổi ngôn ngữ khi chuyển giao diện), giữ tiêu điểm trên nút và khi gặp `409 taxonomy-order-stale` thì báo danh sách cũ, tự tải lại danh sách mà không thử lại `PUT`.
- **Điều kiện** — Danh sách 3 danh mục `nguoi`, `san-pham`, `thu-cung`.
- **Dữ liệu** — `keys: ['san-pham', 'nguoi', 'thu-cung']`, phản hồi `409 taxonomy-order-stale`, chuyển ngôn ngữ `en` -> `vi`.
- **Các bước** — Bấm di chuyển `Products` lên, ẩn `People` rồi đổi ngôn ngữ sang tiếng Việt, và di chuyển `Pets` lên khi máy chủ trả `409`.
- **Kết quả mong đợi** — Gửi đủ danh sách `keys`, giữ tiêu điểm, live region đổi theo ngôn ngữ hiện hành; khi `409` chỉ có đúng 1 lệnh `PUT` và phát sinh lệnh `GET` nạp lại danh sách.
- **Liên kết kiểm thử** — [Gửi toàn bộ thứ tự và giữ tiêu điểm](../../../admin/src/features/trend/TrendTaxonomyPage.test.tsx#L227) · [Live region đổi theo ngôn ngữ](../../../admin/src/features/trend/TrendTaxonomyPage.test.tsx#L254) · [Báo thứ tự cũ 409 và tự tải lại](../../../admin/src/features/trend/TrendTaxonomyPage.test.tsx#L271)

## Nghiệm thu thủ công

### TREND-AC-01

- **UC liên quan** — [UC-TREND-01](README.md#uc-trend-01--xem-danh-mục-và-thẻ-xu-hướng), [UC-TREND-02](README.md#uc-trend-02--tạo-ẩn-xóa-và-sắp-xếp-danh-mục-xu-hướng), [UC-TREND-03](README.md#uc-trend-03--tạo-xóa-và-sắp-xếp-thẻ-xu-hướng).
- **Trạng thái** — **Chưa tự động hóa (nghiệm thu thủ công cuối-đến-cuối).**
- **Mục tiêu** — Xác nhận 4 danh mục khởi tạo từ migration (`nguoi`, `san-pham`, `thu-cung`, `nhay-chuyen-canh`) hiển thị đúng trên `/content/trend-taxonomy`, thứ tự danh mục và thẻ lưu bền vững qua hai API `categories/order` và `tags/order` tách biệt sau khi tải lại trang.
- **Điều kiện** — Môi trường chạy backend và admin với tài khoản có quyền `content.trend_template.*`.
- **Các bước** — Mở `/content/trend-taxonomy`, tạo mới danh mục và thẻ, đổi thứ tự cả hai thẻ rồi tải lại trình duyệt.
- **Kết quả mong đợi** — Dữ liệu và thứ tự của từng thẻ được giữ nguyên độc lập sau khi tải lại.
