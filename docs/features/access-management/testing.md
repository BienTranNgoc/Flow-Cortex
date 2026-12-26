# Kiểm thử vai trò và nhật ký quản trị

Danh mục ca kiểm thử tiêu biểu cho [Vai trò và nhật ký quản trị](README.md). Liên kết trỏ trực tiếp tới các assertion trong bộ test tự động của ứng dụng quản trị.

## Component test

### AM-CT-01

- **UC liên quan** — [UC-AM-02](README.md#uc-am-02--chuyển-công-tắc-chỉnh-sửa-rbac).
- **Mục tiêu** — Xác nhận quản trị viên tắt được công tắc chỉnh sửa RBAC kèm lý do, khóa nút tạo vai trò và phát hiện xung đột nếu trạng thái công tắc thay đổi trong lúc hộp thoại đang mở.
- **Điều kiện** — Tài khoản quản trị có quyền `system.role.manage`, công tắc ban đầu đang bật (`DEFAULT`).
- **Dữ liệu** — Vai trò tùy chỉnh `BIEN_TAP_VIEN`, lý do `"  Audit  "`.
- **Các bước** — Mở `/roles`, bấm công tắc **Role and permission changes**, nhập lý do, xác nhận tắt; sau đó mở lại hộp thoại trong kịch bản trạng thái bị đổi từ phiên khác và kiểm tra hành vi nút xác nhận.
- **Kết quả mong đợi** — Gửi `PUT /api/v1/admin/rbac/runtime` với `mutationsEnabled: false`, `reason: "Audit"`, khóa nút tạo vai trò; khi trạng thái đã thay đổi dưới hộp thoại đang mở thì hiện cảnh báo, vô hiệu hóa nút xác nhận và không gửi `PUT`.
- **Liên kết kiểm thử** — [Tắt công tắc kèm lý do](../../../admin/src/features/roles/RbacRuntimeSwitch.test.tsx#L100) · [Phát hiện thay đổi đồng thời dưới hộp thoại](../../../admin/src/features/roles/RbacRuntimeSwitch.test.tsx#L140) · [Gửi bình thường khi refetch giữ cùng trạng thái](../../../admin/src/features/roles/RbacRuntimeSwitch.test.tsx#L178)

### AM-CT-02

- **UC liên quan** — [UC-AM-01](README.md#uc-am-01--quản-lý-vai-trò-và-quyền), [UC-AM-02](README.md#uc-am-02--chuyển-công-tắc-chỉnh-sửa-rbac).
- **Mục tiêu** — Xác nhận hành vi khóa chỉnh sửa khi môi trường áp đặt chặn (`VETOED`), khi đọc công tắc gặp lỗi `500`, khi công tắc tắt ở trang chi tiết và chế độ chỉ đọc của người chỉ có `system.role.view`.
- **Điều kiện** — Tài khoản có `system.role.manage` (các nhánh veto/lỗi/tắt) hoặc `PLATFORM_OPERATOR` chỉ có `system.role.view`.
- **Dữ liệu** — Trạng thái công tắc `VETOED`, phản hồi lỗi `500`, trạng thái `OFF` và `ON`.
- **Các bước** — Mở `/roles` hoặc `/roles/BIEN_TAP_VIEN` theo từng trạng thái phản hồi API.
- **Kết quả mong đợi** — Khi `VETOED`, công tắc và nút tạo bị khóa; khi lỗi `500`, khóa chỉnh sửa và cho thử lại; khi `OFF` ở chi tiết vai trò thì khóa ô tên, ma trận quyền, nút lưu và xóa; người chỉ có `system.role.view` không thấy công tắc và không phát sinh yêu cầu `GET /api/v1/admin/rbac/runtime`.
- **Liên kết kiểm thử** — [Môi trường chặn sửa vai trò](../../../admin/src/features/roles/RbacRuntimeSwitch.test.tsx#L207) · [Lỗi đọc công tắc và thử lại](../../../admin/src/features/roles/RbacRuntimeSwitch.test.tsx#L222) · [Chế độ chỉ đọc không gọi API công tắc](../../../admin/src/features/roles/RbacRuntimeSwitch.test.tsx#L240) · [Khóa trang chi tiết khi công tắc tắt](../../../admin/src/features/roles/RbacRuntimeSwitch.test.tsx#L254)

### AM-CT-03

- **UC liên quan** — [UC-AM-01](README.md#uc-am-01--quản-lý-vai-trò-và-quyền).
- **Mục tiêu** — Đảm bảo không mất bản nháp khi đọc lại vai trò thất bại ở nền, và báo lỗi toàn trang khi tải lần đầu thất bại.
- **Điều kiện** — Đang mở chi tiết vai trò `KIEM_DUYET` với công tắc RBAC đang bật.
- **Dữ liệu** — Đổi tên vai trò thành `"Senior reviewer"`, giả lập phản hồi `500` khi refetch.
- **Các bước** — Sửa tên vai trò, kích hoạt tải lại khi máy chủ trả `500`, sau đó nhấn **Retry** khi máy chủ phục hồi; kiểm tra riêng trường hợp tải lần đầu gặp `500`.
- **Kết quả mong đợi** — Giá trị đang nhập `"Senior reviewer"` được giữ nguyên kèm thông báo và nút **Retry**; khi tải lại thành công thông báo lỗi biến mất; nếu tải lần đầu lỗi thì hiện thông báo lỗi toàn trang và không hiện biểu mẫu.
- **Liên kết kiểm thử** — [Giữ bản nháp sau lỗi đọc lại](../../../admin/src/features/roles/RoleDetailPage.test.tsx#L52) · [Lỗi tải lần đầu](../../../admin/src/features/roles/RoleDetailPage.test.tsx#L79)

### AM-CT-04

- **UC liên quan** — [UC-AM-03](README.md#uc-am-03--tra-cứu-và-xuất-nhật-ký-quản-trị).
- **Mục tiêu** — Xác nhận hiển thị bảng nhật ký, phân trang theo cursor, lọc theo tác nhân, tìm kiếm từ 3 ký tự, chặn khoảng ngày đảo ngược và mở/đóng khung chi tiết dòng.
- **Điều kiện** — Tài khoản `OPERATION_MANAGER` chỉ có quyền `system.audit_log.view`.
- **Dữ liệu** — Các bản ghi `AuditLogItem`, `nextCursor: "c1"`, từ khóa `"ma"` rồi `"mai"`, khoảng ngày `2026-11-16` đến `2026-11-15`.
- **Các bước** — Tải `/audit`, bấm tải thêm 50 dòng, bấm lọc theo tác nhân rồi gỡ chip, nhập từ khóa dưới 3 và đủ 3 ký tự, chọn khoảng ngày đảo ngược, bấm một dòng nhật ký rồi nhấn `Escape`.
- **Kết quả mong đợi** — Ẩn nút **Export CSV** khi thiếu quyền xuất; tải đúng trang kế tiếp bằng cursor; chỉ gửi tham số `q` từ 3 ký tự; không gửi yêu cầu khi ngày bắt đầu sau ngày kết thúc; mở bảng chi tiết hiển thị `errorCode`, `changeSummary`, IP và đóng khi nhấn `Escape`.
- **Liên kết kiểm thử** — [Hiển thị bảng và ẩn nút xuất](../../../admin/src/features/audit/AuditLogPage.test.tsx#L56) · [Phân trang cursor](../../../admin/src/features/audit/AuditLogPage.test.tsx#L77) · [Lọc theo tác nhân](../../../admin/src/features/audit/AuditLogPage.test.tsx#L145) · [Tìm kiếm từ 3 ký tự](../../../admin/src/features/audit/AuditLogPage.test.tsx#L168) · [Chặn khoảng ngày đảo ngược](../../../admin/src/features/audit/AuditLogPage.test.tsx#L183) · [Mở chi tiết và đóng bằng Escape](../../../admin/src/features/audit/AuditLogPage.test.tsx#L213)

### AM-CT-05

- **UC liên quan** — [UC-AM-03](README.md#uc-am-03--tra-cứu-và-xuất-nhật-ký-quản-trị).
- **Mục tiêu** — Xác nhận xuất CSV giữ nguyên bộ lọc đang chọn và xử lý đúng phản hồi từ chối `422` hoặc `503`.
- **Điều kiện** — Tài khoản quản trị có quyền `system.audit_log.export`.
- **Dữ liệu** — Bộ lọc trạng thái `failed`; phản hồi xuất `200`, `422` (quá giới hạn dòng) và `503` (không có `detail`).
- **Các bước** — Chọn bộ lọc trạng thái `failed`, nhấn **Export CSV** trong từng kịch bản phản hồi máy chủ.
- **Kết quả mong đợi** — Khi `200`, gọi `GET /api/v1/admin/audit-log/export?status=failed`, kích hoạt tải tệp `audit-log.csv` và báo hoàn tất; khi `422`, hiển thị lý do từ máy chủ và không tải tệp; khi `503` không có `detail`, hiển thị thông báo dự phòng.
- **Liên kết kiểm thử** — [Xuất đúng bộ lọc](../../../admin/src/features/audit/AuditLogPage.test.tsx#L101) · [Từ chối xuất tệp 422](../../../admin/src/features/audit/AuditLogPage.test.tsx#L123) · [Thông báo dự phòng khi 503](../../../admin/src/features/audit/AuditLogPage.test.tsx#L135) · [Lỗi tải trang và thử lại](../../../admin/src/features/audit/AuditLogPage.test.tsx#L230)

## Nghiệm thu thủ công

### AM-AC-01

- **UC liên quan** — [UC-AM-01](README.md#uc-am-01--quản-lý-vai-trò-và-quyền), [UC-AM-02](README.md#uc-am-02--chuyển-công-tắc-chỉnh-sửa-rbac), [UC-AM-03](README.md#uc-am-03--tra-cứu-và-xuất-nhật-ký-quản-trị).
- **Trạng thái** — **Chưa tự động hóa (nghiệm thu thủ công cuối-đến-cuối).**
- **Mục tiêu** — Kiểm chứng thực tế trên môi trường có backend thật rằng mọi thao tác tạo/sửa/xóa vai trò và chuyển công tắc RBAC đều sinh bản ghi tương ứng trong `/audit` và xuất CSV mở được bằng ứng dụng bảng tính.
- **Điều kiện** — Môi trường chạy đủ backend và ứng dụng quản trị; tài khoản super admin đang đăng nhập.
- **Các bước** — Tạo một vai trò tùy chỉnh, gán quyền, tắt rồi bật lại công tắc RBAC, sau đó mở `/audit` lọc theo tác nhân hiện tại và xuất CSV.
- **Kết quả mong đợi** — Các bản ghi nhật ký xuất hiện đúng hành động và đối tượng; tệp CSV tải về khớp các dòng đã lọc.
