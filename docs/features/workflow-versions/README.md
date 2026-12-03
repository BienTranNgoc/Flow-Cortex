# Phiên bản workflow

Chủ sở hữu lưu, đặt ghi chú, so sánh, khôi phục, sửa nóng và chọn phiên bản phát hành của workflow. Thành viên khác xem được workflow thì ghim một phiên bản đã phát hành để chạy ổn định. Giao diện dùng các API đã có dưới `/workflows/{id}/versions`, `/diff`, `/hotfix`, `/published-version` và `/pin`; slice này không đổi mã nguồn backend, chỉ bổ sung test tích hợp cho ma trận từ chối.

Bảng điều khiển là thành phần `VersionsPanel` trong `frontend/src/features/workflow/versions/`. Vị trí gắn vào trang workflow (`VersionsSlot` sau biểu mẫu bắt đầu) phụ thuộc tính năng slots chưa có trong nhánh này, nên phần gắn là kế hoạch.

## UC-WF-VER-01 — Xem danh sách phiên bản

- **Tác nhân** — Thành viên xem được workflow, trừ workflow Product Video.
- **Luồng chính** — Mở bảng "Versions". Giao diện gửi `GET /versions?limit=50`, hiện phiên bản mới nhất trước với số, ghi chú, nhãn nguồn (`manual`, `publish`, `rollback`, `hotfix`), thời điểm phát hành và dấu phiên bản đang phát hành. Khi `nextBeforeVersion` khác `null`, nút "Load more" gửi `beforeVersion` bằng con trỏ đó và nối thêm hàng.
- **Luồng thay thế** — Đang tải hiện khung chờ; lỗi 5xx hiện khối lỗi có "Retry"; `404` hiện khối lỗi không có "Retry" và liên kết về `/workflows`; danh sách rỗng hiện trạng thái rỗng.
- **Kết quả** — Người không sở hữu chỉ thấy phiên bản đã phát hành.

## UC-WF-VER-02 — Chủ sở hữu quản lý phiên bản

- **Tác nhân** — Chủ sở hữu workflow.
- **Luồng chính** — "Save version" gửi `POST /versions` với ghi chú tối đa 200 ký tự; "Hotfix" gửi `POST /hotfix` với ghi chú tối đa 200 ký tự; "Rename" (chỉ hàng `manual` và `hotfix`) gửi `PATCH /versions/{n}`; "Set as published" gửi `PATCH /published-version` với `versionId`; "Roll back" mở hộp thoại xác nhận rồi gửi `POST /versions/{n}/rollback`. Mỗi thành công đánh dấu workflow và danh sách phiên bản là cũ.
- **Luồng thay thế** — Ghi chú dài 201 ký tự: bộ đếm báo lỗi và nút khóa, không gửi yêu cầu. Lưu khi bản nháp không đổi trả `200` với `deduplicated: true`: hiện "Nothing changed since the last version." và không thêm hàng. Khôi phục khi bản nháp đã trùng hiện "The draft already matched this version.". Hủy hoặc nhấn Escape ở hộp thoại không gửi yêu cầu và trả tiêu điểm về nút "Roll back".
- **Từ chối** — `403` chủ sở hữu đã đổi (tải lại workflow, ẩn nút ghi); `409` workflow dựng sẵn (gỡ bảng); `404` phiên bản không còn (tải lại danh sách); `422` theo trường `errors.source`, `errors.version`, `errors.versionId`; `400` theo `errors.changelog` hoặc `errors.note` hiện ngay dưới ô nhập. Bảng ánh xạ đầy đủ S2-1 đến S2-14 nằm trong [errorMap.ts](../../../frontend/src/features/workflow/versions/errorMap.ts).

## UC-WF-VER-03 — So sánh hai phiên bản

- **Tác nhân** — Thành viên xem được workflow.
- **Luồng chính** — "Compare versions" mở hộp thoại có hai ô chọn. Mỗi ô có số phiên bản, `published` và chỉ với chủ sở hữu có thêm `draft`. "Show differences" gửi đúng một yêu cầu `GET /diff?source=…&target=…` và liệt kê bước thêm, bớt, đổi. Bảng nằm trong vùng cuộn có `tabindex="0"` và tên truy cập.
- **Luồng thay thế** — Người không sở hữu nhận `skeleton: true`: chỉ thấy tên và loại bước kèm thông báo nội dung bị ẩn. `403` `draftOwnerOnly` bỏ lựa chọn `draft`. `404` `noneYet` báo chưa có phiên bản phát hành.

## UC-WF-VER-04 — Ghim và bỏ ghim phiên bản

- **Tác nhân** — Thành viên không sở hữu workflow.
- **Luồng chính** — "Pin" trên một hàng mở hộp thoại lý do (tối đa 200 ký tự) rồi gửi `POST /pin` với `version` và `reason`. Khi đã ghim, biểu ngữ "You run version N" kèm nút "Unpin" gửi `DELETE /pin` (trả `204`) và biểu ngữ biến mất.
- **Luồng thay thế** — Chủ sở hữu không bao giờ được mời ghim; nếu máy chủ trả `422` `errors.version` khi workflow đã thuộc người gọi thì hiện thông báo chủ sở hữu luôn chạy bản nháp và ẩn nút ghim.

## Sơ đồ use case

![Use case phiên bản workflow](diagrams/images/use-case.svg)

[Nguồn PlantUML](diagrams/source/use-case.puml)

## Sơ đồ hoạt động

![Activity phiên bản workflow](diagrams/images/activity.svg)

[Nguồn PlantUML](diagrams/source/activity.puml) · [Kiểm thử](testing.md)
