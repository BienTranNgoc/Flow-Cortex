# Vai trò và nhật ký quản trị

## UC-AM-01 — Quản lý vai trò và quyền

- **Tác nhân** — Quản trị viên (có quyền `system.role.manage`), Nhân viên vận hành (chỉ có quyền `system.role.view`).
- **Điều kiện trước** — Đã đăng nhập ứng dụng quản trị và mở [`/roles`](../../../admin/src/app/shell/nav.ts#L217) (yêu cầu `system.role.view`). Để tạo, sửa tên/mô tả, cập nhật ma trận quyền hoặc xóa vai trò tùy chỉnh, tài khoản cần `system.role.manage` và công tắc chỉnh sửa RBAC phải đang bật.
- **Luồng chính** — Quản trị viên xem danh sách vai trò, mở chi tiết một vai trò hoặc tạo vai trò mới. Giao diện nạp danh mục quyền từ `GET /api/v1/admin/permission-catalog` và chi tiết vai trò từ `GET /api/v1/admin/roles/{code}`. Quản trị viên chỉnh tên, mô tả (với vai trò tùy chỉnh) và tập khóa quyền trong ma trận rồi lưu. Hệ thống cập nhật tập quyền qua `PUT /api/v1/admin/roles/{code}/permissions` kèm `expectedVersion`, sau đó đổi tên/mô tả nếu có thay đổi.
- **Luồng thay thế** — Người dùng chỉ có quyền `system.role.view` xem được danh sách và chi tiết vai trò ở chế độ chỉ đọc; giao diện ẩn công tắc RBAC, nút tạo/lưu/xóa và không gọi API công tắc runtime. Vai trò hệ thống không cho đổi tên/mô tả hay xóa; vai trò `ADMIN` (super admin) và vai trò người dùng cuối khóa chỉnh sửa ma trận quyền.
- **Ngoại lệ** — Khi mã vai trò không hợp lệ hoặc không tồn tại (`404`), giao diện hiển thị trạng thái không tìm thấy. Khi tải lại vai trò ở nền bị lỗi (`500`), giao diện giữ nguyên bản nháp đang chỉnh và cung cấp nút **Retry** để người sửa không mất thay đổi. Nếu thiếu khóa quyền `view` đi kèm khóa thao tác, giao diện chặn lưu trước khi gọi API. Phản hồi `409` khi lưu quyền báo phiên bản cũ và cho nạp lại; phản hồi `422` hiển thị chi tiết từng lỗi bị từ chối; xóa vai trò đang có tài khoản sử dụng bị từ chối `409`.
- **Kết quả** — Vai trò và tập quyền được lưu đồng bộ cùng `permissionsVersion` mới; cache danh sách vai trò, tài khoản quản trị và `auth/me` được làm mới.
- **Kiểm thử** — [AM-CT-02](testing.md#am-ct-02) · [AM-CT-03](testing.md#am-ct-03) · [AM-AC-01](testing.md#am-ac-01)

## UC-AM-02 — Chuyển công tắc chỉnh sửa RBAC

- **Tác nhân** — Quản trị viên (có quyền `system.role.manage`).
- **Điều kiện trước** — Đang mở `/roles`, môi trường không khóa cứng công tắc ở mức cấu hình máy chủ (`source !== 'VETOED'`).
- **Luồng chính** — Quản trị viên bật hoặc tắt công tắc chỉnh sửa vai trò và quyền, nhập lý do tùy chọn trong hộp thoại xác nhận và gửi `PUT /api/v1/admin/rbac/runtime`. Khi tắt, nút tạo vai trò và toàn bộ thao tác sửa/xóa trên trang chi tiết vai trò bị khóa kèm thông báo lý do.
- **Luồng thay thế** — Khi đang mở hộp thoại mà một phiên khác làm mới cùng trạng thái như lúc mở, thao tác xác nhận vẫn được gửi bình thường.
- **Ngoại lệ** — Nếu môi trường cấu hình chặn cứng (`VETOED`), công tắc bị vô hiệu hóa ở trạng thái tắt và không cho chỉnh sửa vai trò. Nếu đọc trạng thái công tắc gặp lỗi (`500`), giao diện khóa chỉnh sửa và hiển thị nút thử lại. Nếu trạng thái công tắc đã bị người khác thay đổi trong lúc hộp thoại đang mở, giao diện hiện cảnh báo, khóa nút xác nhận và không gửi yêu cầu `PUT`.
- **Kết quả** — Trạng thái `mutationsEnabled` mới được áp dụng ngay cho cả trang danh sách và trang chi tiết vai trò.
- **Kiểm thử** — [AM-CT-01](testing.md#am-ct-01) · [AM-CT-02](testing.md#am-ct-02) · [AM-AC-01](testing.md#am-ac-01)

## UC-AM-03 — Tra cứu và xuất nhật ký quản trị

- **Tác nhân** — Nhân viên vận hành (`system.audit_log.view`), Quản trị viên (`system.audit_log.view` và `system.audit_log.export`).
- **Điều kiện trước** — Đã đăng nhập ứng dụng quản trị và mở [`/audit`](../../../admin/src/app/shell/nav.ts#L193) (yêu cầu `system.audit_log.view`).
- **Luồng chính** — Giao diện nạp bộ giá trị lọc từ `GET /api/v1/admin/audit-log/facets` và trang đầu gồm 50 dòng mới nhất từ `GET /api/v1/admin/audit-log`. Người dùng có thể lọc theo từ khóa (từ 3 ký tự, debounce 300 ms), hành động, loại tài nguyên, trạng thái, khoảng ngày hoặc lọc nhanh theo tác nhân của một dòng qua chip lọc; bấm tải thêm theo `nextCursor`; mở bảng chi tiết từng dòng để xem `changeSummary`, `errorCode`, IP và đóng bằng `Escape`.
- **Luồng thay thế** — Khi có quyền `system.audit_log.export`, người dùng nhấn **Export CSV** để gọi `GET /api/v1/admin/audit-log/export` giữ nguyên toàn bộ bộ lọc hiện hành và tải tệp `audit-log.csv`. Nếu không có quyền xuất, nút **Export CSV** bị ẩn.
- **Ngoại lệ** — Khoảng ngày có ngày bắt đầu sau ngày kết thúc bị chặn ngay phía giao diện và không gọi máy chủ. Nếu máy chủ từ chối xuất với `422` (vượt giới hạn số dòng), giao diện hiển thị lý do và không tải tệp. Nếu phản hồi `503` không có chi tiết, giao diện hiển thị thông báo dự phòng. Khi tải trang đầu thất bại (`500`), hiển thị cảnh báo kèm nút thử lại.
- **Kết quả** — Người dùng tra cứu được lịch sử thao tác quản trị hoặc tải về bản CSV khớp bộ lọc.
- **Kiểm thử** — [AM-CT-04](testing.md#am-ct-04) · [AM-CT-05](testing.md#am-ct-05) · [AM-AC-01](testing.md#am-ac-01)

## Quy tắc nghiệp vụ và API liên quan

- Quyền vào menu quản trị: [`/roles`](../../../admin/src/app/shell/nav.ts#L217) cần `system.role.view`, [`/audit`](../../../admin/src/app/shell/nav.ts#L193) cần `system.audit_log.view`.
- Việc xem nhật ký và xuất tệp kiểm tra hai khóa quyền độc lập (`system.audit_log.view` và `system.audit_log.export`).
- API chính:
  - [`/api/v1/admin/roles/{code}/permissions`](../../openapi.yaml#L2022)
  - [`/api/v1/admin/audit-log`](../../openapi.yaml#L17137)
  - [`/api/v1/admin/audit-log/export`](../../openapi.yaml#L17222)

## Sơ đồ use case

![Use case vai trò và nhật ký quản trị](diagrams/images/use-case.svg)

Sơ đồ tách thao tác chỉ xem của nhân viên vận hành với thao tác quản lý vai trò, chuyển công tắc RBAC và xuất nhật ký của quản trị viên. [Nguồn PlantUML](diagrams/source/use-case.puml)

## Sơ đồ hoạt động

![Activity vai trò và nhật ký quản trị](diagrams/images/activity.svg)

Luồng kiểm tra quyền, trạng thái công tắc RBAC khi sửa vai trò và luồng lọc/xuất nhật ký quản trị. [Nguồn PlantUML](diagrams/source/activity.puml)

## Sơ đồ tuần tự

![Sequence vai trò và nhật ký quản trị](diagrams/images/sequence.svg)

Tương tác giữa giao diện quản trị và backend cho cập nhật công tắc RBAC, lưu quyền vai trò kèm `expectedVersion`, tra cứu và xuất CSV nhật ký quản trị. [Nguồn PlantUML](diagrams/source/sequence.puml)

## Sơ đồ lớp miền

Không áp dụng sơ đồ lớp miền riêng cho nhóm này: mã vai trò được biểu diễn bằng đối tượng giá trị đơn lẻ `Role` ([Role.java](../../../backend/modules/user/src/main/java/com/flowcortex/user/domain/Role.java)), còn công tắc RBAC và nhật ký quản trị là cấu hình runtime và dòng log phẳng, không tạo đồ thị quan hệ giữa nhiều thực thể miền cần minh họa.

## Kiểm thử

Danh mục ca kiểm thử chi tiết nằm tại [testing.md](testing.md):

- [AM-CT-01](testing.md#am-ct-01) — Bật/tắt công tắc RBAC kèm lý do và phát hiện thay đổi đồng thời.
- [AM-CT-02](testing.md#am-ct-02) — Khóa chỉnh sửa khi môi trường chặn (`VETOED`), lỗi đọc công tắc hoặc chỉ có quyền xem.
- [AM-CT-03](testing.md#am-ct-03) — Giữ bản nháp vai trò khi đọc lại ở nền thất bại và báo lỗi tải lần đầu.
- [AM-CT-04](testing.md#am-ct-04) — Lọc, phân trang cursor, kiểm tra khoảng ngày và mở chi tiết dòng nhật ký.
- [AM-CT-05](testing.md#am-ct-05) — Xuất CSV giữ nguyên bộ lọc và xử lý từ chối `422` / `503`.
