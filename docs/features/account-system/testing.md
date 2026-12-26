# Kiểm thử thanh toán, thông báo, tích hợp và tài liệu

Danh mục ca kiểm thử tiêu biểu cho [Thanh toán, thông báo, tích hợp và tài liệu](README.md). Liên kết trỏ tới các ca test tự động trong ứng dụng thành viên (`frontend`).

## Component test

### AS-CT-01

- **UC liên quan** — [UC-AS-02](README.md#uc-as-02--quản-lý-hồ-sơ-xuất-hóa-đơn).
- **Mục tiêu** — Xác nhận điều hướng hai tab thanh toán, chuyển đổi trường theo loại hồ sơ (doanh nghiệp/cá nhân), chặn gửi khi thiếu mã số thuế, hiển thị lỗi `422` từ máy chủ, giới hạn tối đa 20 hồ sơ và khôi phục tiêu điểm khi đóng hộp thoại bằng `Escape`.
- **Điều kiện** — Thành viên đã đăng nhập, mở `/billing/profiles`.
- **Dữ liệu** — Danh sách rỗng, danh sách 19 và 20 hồ sơ, phản hồi `422` cho `taxCode` và `billing_profile_limit_reached`.
- **Các bước** — Mở `/billing/profiles`, mở hộp thoại thêm hồ sơ, đổi loại sang `personal`, thử lưu thiếu mã số thuế, thử gửi với phản hồi `422`, kiểm tra trạng thái khi đủ 20 hồ sơ và nhấn `Escape`.
- **Kết quả mong đợi** — Tab liên kết đúng `/billing/transactions` và `/billing/profiles`; trường hiển thị đúng theo loại; thiếu mã số thuế không gọi `POST`; lỗi `422` giữ hộp thoại mở; đạt 20 hồ sơ thì vô hiệu hóa nút thêm; `Escape` đóng hộp thoại và trả tiêu điểm về nút mở.
- **Liên kết kiểm thử** — [Điều hướng và trạng thái rỗng](../../../frontend/src/features/billing/BillingProfilesPage.test.tsx#L32) · [Trường theo loại hồ sơ](../../../frontend/src/features/billing/BillingProfilesPage.test.tsx#L44) · [Chặn thiếu mã số thuế](../../../frontend/src/features/billing/BillingProfilesPage.test.tsx#L57) · [Lỗi 422 giữ hộp thoại](../../../frontend/src/features/billing/BillingProfilesPage.test.tsx#L72) · [Giới hạn 20 hồ sơ](../../../frontend/src/features/billing/BillingProfilesPage.test.tsx#L109) · [Trả tiêu điểm khi Escape](../../../frontend/src/features/billing/BillingProfilesPage.test.tsx#L145)

### AS-CT-02

- **UC liên quan** — [UC-AS-01](README.md#uc-as-01--tra-cứu-giao-dịch-và-yêu-cầu-hoàn-tiền).
- **Mục tiêu** — Xác nhận liên kết chính sách hoàn tiền, ràng buộc lý do tối thiểu 10 ký tự, gửi yêu cầu hoàn tiền thành công, xử lý hết hạn `409`, lỗi `500` giữ nguyên nội dung, trả tiêu điểm khi nhấn `Escape` và báo lỗi khi hủy yêu cầu đã vào xử lý (`409`).
- **Điều kiện** — Giao dịch `plan_purchase` hợp lệ (`verdict: "permitted"`) hoặc đã có yêu cầu đang chờ (`cancellable: true`).
- **Dữ liệu** — Lý do ngắn `"too short"` rồi bổ sung `"I bought the wrong plan."`; phản hồi `200`, `409` (`window_elapsed`, `refund_request_not_cancellable`) và `500`.
- **Các bước** — Mở khối hoàn tiền, bấm **Request a refund**, kiểm tra nút gửi theo độ dài lý do, gửi yêu cầu với từng phản hồi giả lập và bấm **Cancel request** khi đã có yêu cầu.
- **Kết quả mong đợi** — Nút gửi chỉ bật khi đủ 10 ký tự; gửi thành công hiển thị mã `HT-000042` và nút hủy; `409` đóng hộp thoại và hiện lý do hết hạn; `500` giữ hộp thoại cùng văn bản đã nhập; hủy bị `409` thông báo yêu cầu đã được xử lý.
- **Liên kết kiểm thử** — [Liên kết chính sách](../../../frontend/src/features/billing/RefundBlock.test.tsx#L73) · [Ràng buộc 10 ký tự và gửi yêu cầu](../../../frontend/src/features/billing/RefundBlock.test.tsx#L83) · [Hết hạn hoàn tiền 409](../../../frontend/src/features/billing/RefundBlock.test.tsx#L114) · [Giữ văn bản khi lỗi 500](../../../frontend/src/features/billing/RefundBlock.test.tsx#L143) · [Không hủy được khi 409](../../../frontend/src/features/billing/RefundBlock.test.tsx#L176)

### AS-CT-03

- **UC liên quan** — [UC-AS-03](README.md#uc-as-03--quản-lý-hộp-thư-và-tùy-chọn-thông-báo).
- **Mục tiêu** — Xác nhận đồng bộ ba công tắc `inApp`, `careEmail`, `marketingEmail` giữa panel tùy chọn nhanh và trang cài đặt thông báo, giữ trạng thái đang lưu khi đổi tab và hoàn tác kèm thông báo lỗi khi máy chủ từ chối.
- **Điều kiện** — Thành viên đã đăng nhập, mở `/notifications` và chuyển sang `/notifications/preferences`.
- **Dữ liệu** — Ba cài đặt `{ inApp: true, careEmail: true, marketingEmail: true }` và phản hồi lỗi `500` trễ cho `PATCH /api/v1/notifications/preferences`.
- **Các bước** — Bật/tắt công tắc ở panel nhanh, chuyển tab khi yêu cầu `PATCH` chưa trả về, sau đó hoàn tất phản hồi `500`.
- **Kết quả mong đợi** — Hai vị trí dùng chung đúng 3 cài đặt; chuyển tab giữ giá trị đang gửi và không đọc lại trùng; khi `500` thì báo lỗi và khôi phục giá trị đã lưu.
- **Liên kết kiểm thử** — [Hai vị trí dùng chung 3 tùy chọn](../../../frontend/src/features/notifications/NotificationsPage.test.tsx#L46) · [Đổi tab khi đang lưu và hoàn tác khi lỗi](../../../frontend/src/features/notifications/NotificationsPage.test.tsx#L70)

### AS-CT-04

- **UC liên quan** — [UC-AS-04](README.md#uc-as-04--tra-cứu-danh-mục-tích-hợp-dịch-vụ-ngoài).
- **Mục tiêu** — Xác nhận danh mục tích hợp từ máy chủ, đồng bộ bộ đếm lọc khi tìm kiếm và mô tả trạng thái **Coming soon** cho mục sắp ra mắt.
- **Điều kiện** — Thành viên mở `/integrations` với danh mục gồm `google`, `telegram`, `http`, `gmail` (`coming_soon`).
- **Dữ liệu** — Kết nối `google` đang bật, từ khóa tìm kiếm `"gmail"`.
- **Các bước** — Tải trang `/integrations`, kiểm tra nút **Manage**, mô tả thẻ `Gmail` và số đếm trên các nút lọc trước/sau khi tìm kiếm.
- **Kết quả mong đợi** — Mục sắp ra mắt không có nút hành động và gắn mô tả `Coming soon`; bộ đếm lọc cập nhật khớp từ khóa (`All (1)`, `Connected (0)`).
- **Liên kết kiểm thử** — [Danh mục, trạng thái và nhãn bộ lọc](../../../frontend/src/features/integrations/IntegrationsPage.test.tsx#L67)

### AS-CT-05

- **UC liên quan** — [UC-AS-05](README.md#uc-as-05--đọc-tài-liệu-hướng-dẫn-và-văn-bản-pháp-lý).
- **Mục tiêu** — Xác nhận điều hướng ba tab tài liệu theo URL, chuyển hướng URL cũ `?tab=api` và `?tab=guides` bằng `REPLACE`, và dựng mục lục theo tiêu đề Markdown trên trang văn bản pháp lý lẫn bản công bố trước đó.
- **Điều kiện** — Truy cập `/docs`, `/docs/api`, `/docs?tab=api`, `/docs?tab=guides` và `/legal/terms/history/{id}`.
- **Dữ liệu** — Tài liệu `legal-terms` có hai bản `rev-new` và `rev-old` chứa tiêu đề Markdown `# Overview` và `## Payments`.
- **Các bước** — Mở từng đường dẫn tài liệu và bản lịch sử văn bản pháp lý.
- **Kết quả mong đợi** — Tab tương ứng đánh dấu `aria-current="page"`; đường dẫn cũ `?tab=` chuyển hướng thay thế lịch sử; mục lục trang pháp lý trỏ tới `#legal-section-2` đúng tiêu đề; phân biệt ghi chú bản hiện tại và bản cũ.
- **Liên kết kiểm thử** — [Tab và mục lục Docs](../../../frontend/src/features/docs/DocsPage.test.tsx#L50) · [Chuyển hướng ?tab=api](../../../frontend/src/features/docs/DocsPage.test.tsx#L61) · [Mục lục phiên bản pháp lý](../../../frontend/src/features/legal/LegalVersionPage.test.tsx#L73) · [Phân biệt bản hiện tại và bản cũ](../../../frontend/src/features/legal/LegalVersionPage.test.tsx#L47)

## Nghiệm thu thủ công

### AS-AC-01

- **UC liên quan** — [UC-AS-01](README.md#uc-as-01--tra-cứu-giao-dịch-và-yêu-cầu-hoàn-tiền), [UC-AS-02](README.md#uc-as-02--quản-lý-hồ-sơ-xuất-hóa-đơn), [UC-AS-05](README.md#uc-as-05--đọc-tài-liệu-hướng-dẫn-và-văn-bản-pháp-lý).
- **Trạng thái** — **Chưa tự động hóa (nghiệm thu thủ công).**
- **Mục tiêu** — Kiểm tra trọn hành trình điều hướng giữa `/billing/transactions`, `/billing/profiles`, `/notifications`, `/integrations`, `/docs` và `/legal` trên trình duyệt thật với cả hai ngôn ngữ tiếng Việt và tiếng Anh.
- **Điều kiện** — Môi trường frontend và backend đang chạy, có tối thiểu một giao dịch đã quyết toán.
- **Các bước** — Mở từng trang, kiểm tra 9 trường chi tiết giao dịch, tạo/sửa/đặt mặc định/xóa hồ sơ hóa đơn, chuyển ngôn ngữ và mở các liên kết mục lục trên trang tài liệu và pháp lý.
- **Kết quả mong đợi** — Điều hướng thông suốt, không lỗi console, hiển thị đúng bản dịch và liên kết mục lục cuộn tới đúng tiêu đề.
