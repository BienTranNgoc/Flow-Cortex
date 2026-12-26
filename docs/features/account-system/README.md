# Thanh toán, thông báo, tích hợp và tài liệu

Đặc tả tổng hợp trải nghiệm điều hướng, dữ liệu hiển thị và kiểm thử giao diện của thành viên cho bốn phân hệ hỗ trợ tài khoản: Thanh toán, Tích hợp, Thông báo và Tài liệu/Pháp lý. Luồng chi tiết của từng dịch vụ độc lập xem thêm tại [Thông báo](../communications/README.md), [Kết nối dịch vụ ngoài](../integrations/README.md) và [Quản trị nội dung](../content-management/README.md).

## UC-AS-01 — Tra cứu giao dịch và yêu cầu hoàn tiền

- **Tác nhân** — Thành viên.
- **Điều kiện trước** — Thành viên đã đăng nhập và mở `/billing/transactions`.
- **Luồng chính** — Thành viên chuyển đổi giữa hai tab **Lịch sử thanh toán** (`/billing/transactions`) và **Hồ sơ xuất hóa đơn** (`/billing/profiles`). Danh sách dùng bộ lọc giao dịch đã quyết toán và phân trang của API. Khi mở chi tiết một giao dịch, giao diện hiển thị chín trường thông tin giao dịch, lịch sử sự kiện mới nhất trước và gọi `GET /api/v1/billing/transactions/{id}/refund-eligibility` để xác định quyền hoàn tiền. Nếu `verdict` là `permitted`, thành viên mở hộp thoại, nhập lý do từ 10 ký tự trở lên và gửi `POST /api/v1/billing/transactions/{id}/refund-request`.
- **Luồng thay thế** — Khi yêu cầu hoàn tiền đang ở trạng thái chờ xử lý và `cancellable` là `true`, thành viên có thể hủy yêu cầu qua `POST /api/v1/billing/transactions/{id}/refund-request/cancel`. Liên kết chính sách hoàn tiền mở `/legal/termination-refund` ở tab mới.
- **Ngoại lệ** — Nếu quyền hoàn tiền hết hạn trong lúc hộp thoại đang mở (`409 refund_not_eligible`), hộp thoại đóng và hiện lý do từ chối. Nếu máy chủ lỗi (`500`), hộp thoại giữ nguyên lý do đã nhập để thử lại. Nếu yêu cầu đã được chuyển sang xử lý khi bấm hủy (`409 refund_request_not_cancellable`), giao diện báo không thể hủy nữa. Nếu API kiểm tra điều kiện hoàn tiền lỗi, khối hoàn tiền tự ẩn để không che thông tin giao dịch.
- **Kết quả** — Thành viên theo dõi được lịch sử giao dịch và gửi/hủy yêu cầu hoàn tiền hợp lệ.
- **Kiểm thử** — [AS-CT-02](testing.md#as-ct-02) · [AS-AC-01](testing.md#as-ac-01)

## UC-AS-02 — Quản lý hồ sơ xuất hóa đơn

- **Tác nhân** — Thành viên.
- **Điều kiện trước** — Thành viên đã đăng nhập và mở `/billing/profiles`.
- **Luồng chính** — Giao diện tải danh sách qua `GET /api/v1/billing/profiles`. Thành viên có thể tạo mới (`POST /api/v1/billing/profiles`), sửa, đặt làm mặc định hoặc xóa hồ sơ xuất hóa đơn. Biểu mẫu chỉ hiển thị các trường phù hợp với loại đã chọn (mã số thuế cho doanh nghiệp, số giấy tờ tùy thân cho cá nhân).
- **Luồng thay thế** — Khi thành viên chưa có hồ sơ nào, trang hiển thị trạng thái rỗng kèm nút thêm hồ sơ và thanh điều hướng sang lịch sử thanh toán. Nhấn `Escape` đóng hộp thoại và trả tiêu điểm về nút mở.
- **Ngoại lệ** — Thiếu mã số thuế ở hồ sơ doanh nghiệp bị chặn tại trường và không gửi yêu cầu. Khi đã đủ 20 hồ sơ (`MAX_PROFILES = 20`), nút thêm bị vô hiệu hóa kèm giải thích. Phản hồi `422` từ máy chủ (sai định dạng mã số thuế hoặc `billing_profile_limit_reached`) giữ hộp thoại mở và hiển thị lỗi tương ứng.
- **Kết quả** — Danh sách hồ sơ xuất hóa đơn của thành viên được cập nhật chính xác và tối đa 20 hồ sơ.
- **Kiểm thử** — [AS-CT-01](testing.md#as-ct-01) · [AS-AC-01](testing.md#as-ac-01)

## UC-AS-03 — Quản lý hộp thư và tùy chọn thông báo

- **Tác nhân** — Thành viên.
- **Điều kiện trước** — Thành viên đã đăng nhập và mở `/notifications` hoặc `/notifications/preferences`.
- **Luồng chính** — Hộp thư hiển thị số chưa đọc, lọc theo trạng thái, đánh dấu đã đọc và tải thêm. Panel tùy chọn nhanh trên hộp thư và trang cài đặt riêng dùng chung ba cài đặt được API hỗ trợ: `inApp`, `careEmail` và `marketingEmail`.
- **Luồng thay thế** — Khi thành viên đổi tab sang trang cài đặt trong lúc yêu cầu `PATCH /api/v1/notifications/preferences` đang chạy, công tắc giữ nguyên giá trị đang gửi mà không tải lại trùng.
- **Ngoại lệ** — Nếu API từ chối cập nhật tùy chọn (`500`), tab đang hiển thị báo lỗi và khôi phục lựa chọn đã lưu trước đó.
- **Kết quả** — Tùy chọn nhận thông báo và trạng thái đọc được đồng bộ giữa hộp thư và trang cài đặt.
- **Kiểm thử** — [AS-CT-03](testing.md#as-ct-03)

## UC-AS-04 — Tra cứu danh mục tích hợp dịch vụ ngoài

- **Tác nhân** — Thành viên.
- **Điều kiện trước** — Thành viên đã đăng nhập và mở `/integrations`.
- **Luồng chính** — Danh mục lấy từ `GET /api/v1/connectors/directory` và trạng thái kết nối lấy từ `GET /api/v1/connectors`. Tìm kiếm và số đếm trong các nút bộ lọc dùng chung logic, giữ nguyên trạng thái cần kết nối lại và bị tắt; nhãn bộ lọc đọc kèm số kết quả.
- **Luồng thay thế** — Các mục sắp ra mắt (`coming_soon`) hiển thị thông tin giới thiệu, không có nút hành động và dùng nhãn trạng thái làm mô tả cho trình đọc màn hình.
- **Ngoại lệ** — Nếu đọc danh sách kết nối thất bại (`500`), trang báo lỗi và chỉ thử tải lại danh sách kết nối mà không gọi lại danh mục.
- **Kết quả** — Thành viên nắm rõ trạng thái từng dịch vụ ngoài và mở đúng luồng kết nối/quản lý.
- **Kiểm thử** — [AS-CT-04](testing.md#as-ct-04)

## UC-AS-05 — Đọc tài liệu hướng dẫn và văn bản pháp lý

- **Tác nhân** — Khách, Thành viên.
- **Điều kiện trước** — Truy cập các đường dẫn công khai `/docs`, `/docs/api`, `/docs/guides`, `/legal` hoặc `/legal/{doc}/history/{id}`.
- **Luồng chính** — Trang tài liệu tổ chức ba tab theo URL (`Overview`, `API Reference`, `Guides`) cùng mục lục theo nội dung đang đọc. Trang văn bản pháp lý và các bản đã công bố trước đó lấy dữ liệu từ `/api/v1/content/documents/{slug}` và sinh liên kết mục lục từ các tiêu đề Markdown.
- **Luồng thay thế** — Các URL cũ dùng `?tab=api` hoặc `?tab=guides` tự động chuyển hướng sang `/docs/api` hoặc `/docs/guides` với thao tác thay thế lịch sử trình duyệt (`REPLACE`). Trang lịch sử pháp lý phân biệt rõ bản mới nhất (bản hiện tại) với bản cũ hơn kèm liên kết đọc bản hiện tại.
- **Ngoại lệ** — Khi không đọc được bản hiện tại (`500`) lúc xem một bản lịch sử, giao diện không hiển thị ghi chú so sánh phiên bản nhưng vẫn cho đọc nội dung bản lịch sử đó.
- **Kết quả** — Người dùng điều hướng nhanh theo URL, mục lục và tra cứu đúng phiên bản pháp lý.
- **Kiểm thử** — [AS-CT-05](testing.md#as-ct-05) · [AS-AC-01](testing.md#as-ac-01)

## Sơ đồ use case

![Use case thanh toán, thông báo, tích hợp và tài liệu](diagrams/images/use-case.svg)

Tổng hợp tác vụ của khách và thành viên trên bốn phân hệ hỗ trợ tài khoản. [Nguồn PlantUML](diagrams/source/use-case.puml)

## Sơ đồ hoạt động

![Activity thanh toán và hồ sơ xuất hóa đơn](diagrams/images/activity.svg)

Luồng quản lý hồ sơ xuất hóa đơn (tối đa 20 hồ sơ) và yêu cầu hoàn tiền trên chi tiết giao dịch. [Nguồn PlantUML](diagrams/source/activity.puml)

## Sơ đồ tuần tự

![Sequence thanh toán và hồ sơ xuất hóa đơn](diagrams/images/sequence.svg)

Tương tác giữa giao diện thành viên và backend khi kiểm tra điều kiện hoàn tiền, gửi/hủy yêu cầu hoàn tiền và tạo hồ sơ xuất hóa đơn. [Nguồn PlantUML](diagrams/source/sequence.puml)

## Sơ đồ lớp miền

Không áp dụng sơ đồ lớp miền riêng cho nhóm `account-system`: đây là nhóm đặc tả điều hướng và trải nghiệm giao diện tổng hợp phía thành viên bắc cầu qua nhiều module khác nhau (billing, notifications, integrations, content); các thực thể dữ liệu chi tiết thuộc các nhóm nghiệp vụ tương ứng và [ERD](../../ERD.md).

## Kiểm thử

Danh mục ca kiểm thử chi tiết nằm tại [testing.md](testing.md):

- [AS-CT-01](testing.md#as-ct-01) — Điều hướng thanh toán và quản lý hồ sơ xuất hóa đơn ([BillingProfilesPage.test.tsx](../../../frontend/src/features/billing/BillingProfilesPage.test.tsx#L32)).
- [AS-CT-02](testing.md#as-ct-02) — Kiểm tra điều kiện, gửi và hủy yêu cầu hoàn tiền ([RefundBlock.test.tsx](../../../frontend/src/features/billing/RefundBlock.test.tsx)).
- [AS-CT-03](testing.md#as-ct-03) — Đồng bộ tùy chọn thông báo giữa hộp thư và trang cài đặt ([NotificationsPage.test.tsx](../../../frontend/src/features/notifications/NotificationsPage.test.tsx#L46)).
- [AS-CT-04](testing.md#as-ct-04) — Danh mục, bộ đếm lọc và trạng thái tích hợp ([IntegrationsPage.test.tsx](../../../frontend/src/features/integrations/IntegrationsPage.test.tsx#L67)).
- [AS-CT-05](testing.md#as-ct-05) — Tab tài liệu, chuyển hướng `?tab=` và mục lục văn bản pháp lý ([DocsPage.test.tsx](../../../frontend/src/features/docs/DocsPage.test.tsx#L50), [LegalVersionPage.test.tsx](../../../frontend/src/features/legal/LegalVersionPage.test.tsx#L73)).
