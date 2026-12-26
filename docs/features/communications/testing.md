# Kiểm thử thông báo và tùy chọn nhận tin

Danh mục ca kiểm thử tiêu biểu cho [Thông báo và tùy chọn nhận tin](README.md). Liên kết trỏ tới các assertion trong bộ test tự động của ứng dụng thành viên (`frontend`).

## Component test

### COM-CT-01

- **UC liên quan** — [UC-COM-01](README.md#uc-com-01--xem-danh-sách-và-đọc-thông-báo).
- **Mục tiêu** — Xác nhận hiển thị huy hiệu số tin chưa đọc (`0`, `7`, `99+`), đánh dấu đã đọc khi mở tin chưa đọc, chỉ điều hướng khi tin có liên kết đích nội bộ, xử lý lỗi tải kèm `Escape` trả tiêu điểm về nút chuông và đóng bảng khi bấm ra ngoài.
- **Điều kiện** — Thành viên đã đăng nhập, chuông thông báo `NotificationBell` được gắn trên giao diện.
- **Dữ liệu** — Tin `n1` chưa đọc có `link: "/workflows"`, tin `n2` đã đọc không có `link`; số chưa đọc `0`, `7`, `140`; phản hồi lỗi `500`.
- **Các bước** — Mở chuông, bấm `n1`, bấm `n2`, thử trường hợp lỗi `500` rồi nhấn `Escape`, và bấm ra ngoài bảng chuông.
- **Kết quả mong đợi** — `140` hiển thị `99+`; bấm `n1` gửi `POST /api/v1/notifications/n1/read`, đóng bảng và điều hướng tới `/workflows`; bấm `n2` giữ nguyên đường dẫn `/`; lỗi `500` hiện nút `Try again` và `Escape` đóng bảng trả tiêu điểm về nút chuông.
- **Liên kết kiểm thử** — [Hiển thị số chưa đọc](../../../frontend/src/features/notifications/NotificationBell.test.tsx#L45) · [Đọc và mở đích](../../../frontend/src/features/notifications/NotificationBell.test.tsx#L63) · [Thông báo không có đích](../../../frontend/src/features/notifications/NotificationBell.test.tsx#L80) · [Lỗi tải và Escape](../../../frontend/src/features/notifications/NotificationBell.test.tsx#L105)

### COM-CT-02

- **UC liên quan** — [UC-COM-01](README.md#uc-com-01--xem-danh-sách-và-đọc-thông-báo).
- **Mục tiêu** — Xác nhận hộp thư `/notifications` tải thêm phân trang (20 rồi 25 mục và ẩn nút tải thêm khi hết), chuyển thẻ bằng phím mũi tên và hiển thị thông báo rỗng cho thẻ Chưa đọc.
- **Điều kiện** — Thành viên mở `/notifications`.
- **Dữ liệu** — Trang 0 có 20 mục (`hasMore: true`), trang 1 có 5 mục (`hasMore: false`); trạng thái 0 tin chưa đọc.
- **Các bước** — Bấm **Load more** ở trang 0; ở trạng thái rỗng, đưa tiêu điểm vào thẻ `All` và nhấn `ArrowRight`.
- **Kết quả mong đợi** — Danh sách mở rộng lên 25 mục và ẩn nút **Load more**; phím mũi tên chuyển tiêu điểm và chọn sang thẻ `Unread` kèm thông báo hết tin chưa đọc.
- **Liên kết kiểm thử** — [Phân trang tải thêm](../../../frontend/src/features/notifications/NotificationsPage.test.tsx#L102) · [Chuyển thẻ bằng bàn phím và trạng thái rỗng](../../../frontend/src/features/notifications/NotificationsPage.test.tsx#L125)

### COM-CT-03

- **UC liên quan** — [UC-COM-02](README.md#uc-com-02--cập-nhật-tùy-chọn-nhận-tin).
- **Mục tiêu** — Xác nhận tùy chọn nhận tin đồng bộ giữa hộp thư và `/notifications/preferences`, chỉ hiện ba công tắc cộng đồng (`newFollower`, `postReply`, `postLike`) khi cờ `community` bật, gửi `PATCH` tuần tự theo thứ tự bấm khi đổi liên tiếp, hỗ trợ phím `Space` và hoàn tác kèm thông báo lỗi khi lưu thất bại kể cả sau khi đã đổi thẻ.
- **Điều kiện** — Thành viên mở `/notifications` hoặc `/notifications/preferences`.
- **Dữ liệu** — Cấu hình `{ inApp: true, careEmail: true, marketingEmail: true }`, cờ `community` bật/tắt, phản hồi `PATCH` chậm và lỗi `500`.
- **Các bước** — Chuyển công tắc khi `community` bật/tắt; chuyển liên tiếp hai lần trên cùng công tắc; chuyển công tắc ở hộp thư rồi chuyển sang trang cài đặt trước khi `PATCH` trả `500`; bật/tắt bằng phím `Space`.
- **Kết quả mong đợi** — Chỉ hiện công tắc cộng đồng khi `community: true`; hai lần bấm liên tiếp gửi tuần tự hai yêu cầu `PATCH` không để giá trị cũ ghi đè; bấm `Space` chỉ gửi trường thay đổi; khi `500` thì báo lỗi và khôi phục giá trị đã lưu trên thẻ đang xem.
- **Liên kết kiểm thử** — [Hiển thị tùy chọn cộng đồng theo cờ](../../../frontend/src/features/notifications/NotificationPreferencesPage.test.tsx#L28) · [Hoàn tác khi ghi lỗi](../../../frontend/src/features/notifications/NotificationPreferencesPage.test.tsx#L57) · [Lưu tuần tự khi đổi liên tiếp](../../../frontend/src/features/notifications/NotificationPreferencesPage.test.tsx#L73) · [Phím Space chỉ gửi trường đổi](../../../frontend/src/features/notifications/NotificationPreferencesPage.test.tsx#L116) · [Đổi thẻ khi đang lưu](../../../frontend/src/features/notifications/NotificationsPage.test.tsx#L70)

## Nghiệm thu thủ công

### COM-AC-01

- **UC liên quan** — [UC-COM-01](README.md#uc-com-01--xem-danh-sách-và-đọc-thông-báo), [UC-COM-02](README.md#uc-com-02--cập-nhật-tùy-chọn-nhận-tin).
- **Trạng thái** — **Chưa tự động hóa (nghiệm thu thủ công cuối-đến-cuối).**
- **Mục tiêu** — Xác nhận thông báo mới đẩy qua SSE cập nhật tức thời huy hiệu số chưa đọc trên chuông mà không cần tải lại trang.
- **Điều kiện** — Môi trường chạy backend và frontend; phát sinh sự kiện tạo thông báo cho tài khoản đang mở trình duyệt.
- **Các bước** — Giữ trang đang mở, kích hoạt một sự kiện tạo thông báo mới (ví dụ được người khác theo dõi khi bật cộng đồng), mở chuông và bấm vào thông báo.
- **Kết quả mong đợi** — Số chưa đọc tăng ngay lập tức; bấm vào tin làm giảm số chưa đọc và mở đúng trang đích.
