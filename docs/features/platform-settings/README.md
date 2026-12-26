# Công tắc tính năng

## UC-PS-01 — Xem danh sách công tắc tính năng hiệu lực

- **Tác nhân** — Nhân viên vận hành (`platform.setting.view`), Quản trị viên (`platform.setting.view` và `platform.setting.update`).
- **Điều kiện trước** — Đã đăng nhập ứng dụng quản trị và mở [`/features`](../../../admin/src/app/shell/nav.ts#L187) (yêu cầu `platform.setting.view`).
- **Luồng chính** — Giao diện tải song song danh sách tính năng hiệu lực từ `GET /api/v1/admin/features` và danh mục cấu hình runtime từ `GET /api/v1/admin/settings`. Trang ghép hai danh sách theo `settingKey` để hiển thị rõ ba loại: công tắc đổi lúc chạy (có điều khiển bật/tắt), công tắc chỉ cấu hình qua biến môi trường (chỉ đọc, kèm ghi chú cần khởi động lại máy chủ) và công tắc runtime đang bị môi trường chặn (`VETOED`).
- **Luồng thay thế** — Tài khoản chỉ có quyền `platform.setting.view` nhìn thấy thông báo chỉ đọc, công tắc bị vô hiệu hóa và không có nút đặt lại giá trị cấu hình.
- **Ngoại lệ** — Khi tải `/api/v1/admin/features` lỗi, trang báo lỗi và cung cấp nút **Retry** để đọc lại trước khi kết luận một tính năng bị tắt. Khi `/api/v1/admin/features` thành công nhưng `/api/v1/admin/settings` lỗi, trang hiện cảnh báo làm mới thất bại và hạ các công tắc runtime về chỉ đọc với giá trị hiệu lực mà không gắn nhầm nhãn chỉ môi trường.
- **Kết quả** — Người xem nắm chính xác trạng thái bật/tắt hiệu lực và nguồn quyết định của từng tính năng.
- **Kiểm thử** — [PS-CT-01](testing.md#ps-ct-01) · [PS-CT-03](testing.md#ps-ct-03) · [PS-CT-04](testing.md#ps-ct-04)

## UC-PS-02 — Cập nhật giá trị công tắc lúc chạy

- **Tác nhân** — Quản trị viên (có quyền `platform.setting.update`).
- **Điều kiện trước** — Đang mở `/features`, công tắc có `settingKey` hợp lệ và không ở trạng thái bị môi trường chặn (`VETOED`).
- **Luồng chính** — Quản trị viên chuyển công tắc bật/tắt hoặc đặt lại giá trị cấu hình mặc định. Giao diện gửi `PUT /api/v1/admin/settings/{key}` với giá trị mới; backend ghi vào `app_setting` và chèn một dòng lịch sử bất biến vào `app_setting_change` trong cùng giao dịch.
- **Luồng thay thế** — Quản trị viên có thể xem lịch sử thay đổi của một khóa qua `GET /api/v1/admin/settings/{key}/history`.
- **Ngoại lệ** — Công tắc chỉ cấu hình qua môi trường không có thao tác ghi trên màn hình. Công tắc runtime bị biến môi trường phủ quyết (`VETOED`) giữ trạng thái tắt và nêu rõ bị cấu hình máy chủ tắt. Người thiếu quyền `platform.setting.update` không thể gửi thay đổi.
- **Kết quả** — Giá trị công tắc được cập nhật tức thì ở trạng thái `STORED` kèm người sửa và thời điểm sửa.
- **Kiểm thử** — [PS-CT-02](testing.md#ps-ct-02) · [PS-CT-03](testing.md#ps-ct-03) · [PS-AC-01](testing.md#ps-ac-01)

## Quy tắc nghiệp vụ và API liên quan

- Quyền vào menu quản trị: [`/features`](../../../admin/src/app/shell/nav.ts#L187) cần `platform.setting.view`; thao tác ghi cần `platform.setting.update`.
- Cờ chỉ cấu hình qua môi trường không có thao tác ghi trên màn hình. Với cờ cho phép đổi lúc chạy, môi trường vẫn có thể chặn (`VETOED`).
- API liên quan:
  - [`/api/v1/admin/features`](../../openapi.yaml#L16823)
  - [`/api/v1/admin/settings`](../../openapi.yaml#L16386)
  - [`/api/v1/admin/settings/{key}`](../../openapi.yaml#L1963)
  - [`/api/v1/admin/settings/{key}/history`](../../openapi.yaml#L16398)

## Sơ đồ use case

![Use case công tắc tính năng](diagrams/images/use-case.svg)

Phân tách quyền xem và quyền cập nhật công tắc tính năng giữa nhân viên vận hành và quản trị viên. [Nguồn PlantUML](diagrams/source/use-case.puml)

## Sơ đồ hoạt động

![Activity công tắc tính năng](diagrams/images/activity.svg)

Luồng tải song song danh sách hiệu lực và cấu hình runtime, hạ chế độ chỉ đọc khi lỗi và cập nhật giá trị khi đủ quyền. [Nguồn PlantUML](diagrams/source/activity.puml)

## Sơ đồ tuần tự

![Sequence công tắc tính năng](diagrams/images/sequence.svg)

Tương tác giữa giao diện quản trị, backend và PostgreSQL khi tải cấu hình hiệu lực, chuyển công tắc lúc chạy và tra cứu lịch sử. [Nguồn PlantUML](diagrams/source/sequence.puml)

## Sơ đồ lớp miền

Không áp dụng sơ đồ lớp miền riêng: dữ liệu cấu hình chỉ gồm bảng khóa-giá trị phẳng `app_setting` và bảng lịch sử chỉ thêm `app_setting_change` không có khóa ngoại ([ERD](../../ERD.md#cấu-hình-runtime-v20261111180-v20261111320)), không tạo đồ thị quan hệ nhiều thực thể miền.

## Kiểm thử

Danh mục ca kiểm thử chi tiết nằm tại [testing.md](testing.md):

- [PS-CT-01](testing.md#ps-ct-01) — Phân biệt công tắc runtime, chỉ môi trường và `VETOED` ([FeatureSwitchesPage.test.tsx](../../../admin/src/features/featureSwitches/FeatureSwitchesPage.test.tsx#L62)).
- [PS-CT-02](testing.md#ps-ct-02) — Tắt công tắc runtime qua `PUT /api/v1/admin/settings/{key}` ([FeatureSwitchesPage.test.tsx](../../../admin/src/features/featureSwitches/FeatureSwitchesPage.test.tsx#L89)).
- [PS-CT-03](testing.md#ps-ct-03) — Chế độ chỉ đọc khi thiếu `platform.setting.update` ([FeatureSwitchesPage.test.tsx](../../../admin/src/features/featureSwitches/FeatureSwitchesPage.test.tsx#L117)).
- [PS-CT-04](testing.md#ps-ct-04) — Thử tải lại khi `/admin/features` lỗi và hạ chỉ đọc khi `/admin/settings` lỗi ([FeatureSwitchesPage.test.tsx](../../../admin/src/features/featureSwitches/FeatureSwitchesPage.test.tsx#L130)).
