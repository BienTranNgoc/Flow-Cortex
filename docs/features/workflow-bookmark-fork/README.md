# Lưu và sao chép workflow

Thành viên lưu workflow để quay lại nhanh và sao chép workflow người khác đã mở cho phép chép thành bản nháp của mình. Giao diện dùng các API đã có (`PUT /workflows/{id}/bookmark`, `POST /workflows/{id}/fork`); backend bổ sung trường `bookmarked` vào `WorkflowResponse`.

## UC-WF-BF-01 — Lưu hoặc bỏ lưu workflow

- **Tác nhân** — Thành viên đã đăng nhập.
- **Điều kiện trước** — Workflow hiển thị với thành viên. Chủ sở hữu cũng được lưu workflow của chính mình.
- **Luồng chính** — Thành viên nhấn nút lưu trên thẻ workflow hoặc dòng trong danh sách. Giao diện đổi `aria-pressed` ngay, gửi một yêu cầu `PUT` rồi làm mới danh sách. Nhấn lần hai khi yêu cầu chưa xong không gửi thêm yêu cầu.
- **Luồng thay thế** — Lỗi 5xx hoặc mạng: hoàn tác và hiện thông báo không lưu được. `404`: hoàn tác, bỏ workflow khỏi danh sách đệm và báo không còn khả dụng.
- **Kết quả** — `GET /workflows` và `GET /workflows/{id}` trả `bookmarked` đúng với từng thành viên. [Kiểm thử](testing.md)

Nút lưu trên trang chi tiết nằm trong vùng đầu trang do tính năng slots cung cấp (`WorkflowHeaderActions`). Hook `useBookmark` dùng chung yêu cầu `PUT` với hook của chợ workflow; cập nhật lạc quan, hoàn tác và xử lý 404 nằm riêng trong `useBookmark`.

## UC-WF-BF-02 — Lọc danh sách Đã lưu

Nút "Saved only" trên trang `/workflows` lọc phía client theo `bookmarked`, không gửi yêu cầu. Khi chưa lưu workflow nào, trang hiện trạng thái rỗng `filterEmpty`; khi bỏ lưu dòng cuối, tiêu điểm chuyển về tiêu đề trang.

## UC-WF-BF-03 — Sao chép workflow thành bản nháp

- **Tác nhân** — Thành viên đã đăng nhập.
- **Điều kiện trước** — Nút chỉ hiện khi workflow không thuộc thành viên, chủ sở hữu bật `allowFork` và đó không phải workflow Product Video.
- **Luồng chính** — Nhấn nút, nút khóa (`aria-busy`) trong lúc chờ, rồi giao diện chuyển tới `/workflows/{id mới}`.
- **Luồng thay thế** — Mỗi từ chối có thông báo riêng: `403` chủ sở hữu tắt chép (tải lại workflow); `404` không còn khả dụng (ẩn nút, liên kết về `/workflows`); `409` workflow dựng sẵn (ẩn nút); `422` `CANNOT_FORK_OWN` (tải lại workflow), `CANNOT_FORK_CONNECTOR_STEP`, `FORK_REFERENCE_UNRESOLVED` (kèm một dòng cho mỗi bước); 5xx hoặc mạng giữ nút để thử lại.
- **Kết quả** — Bản nháp mới mang liên kết "Forked from" tới workflow gốc.

## Sơ đồ use case

![Use case lưu và sao chép workflow](diagrams/images/use-case.svg)

[Nguồn PlantUML](diagrams/source/use-case.puml)

## Sơ đồ hoạt động

![Activity lưu và sao chép workflow](diagrams/images/activity.svg)

[Nguồn PlantUML](diagrams/source/activity.puml) · [Kiểm thử](testing.md)
