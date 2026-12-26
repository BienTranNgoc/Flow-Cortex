# Bản nháp và xuất bản nội dung

## UC-CNT-01 — Xem danh sách và trạng thái tài liệu

- **Tác nhân** — Nhân viên nội dung chỉ xem (`content.document.view`), Biên tập viên nội dung (`content.document.view` và `content.document.manage`).
- **Điều kiện trước** — Đã đăng nhập ứng dụng quản trị và mở [`/content/documents`](../../../admin/src/app/shell/nav.ts#L274) (yêu cầu `content.document.view`).
- **Luồng chính** — Giao diện tải danh sách tài liệu từ `GET /api/v1/admin/content/documents` và phân biệt ba trạng thái từ cặp `(draftVersion, publishedVersion)`: **Chưa xuất bản** (`publishedVersion = 0`), **Có nháp mới hơn** (`draftVersion > publishedVersion > 0`) và **Đã đồng bộ** (`draftVersion = publishedVersion > 0`).
- **Luồng thay thế** — Tài khoản chỉ có `content.document.view` chỉ xem được danh sách và nội dung mà không thực hiện chỉnh sửa/xuất bản.
- **Ngoại lệ** — Thiếu quyền `content.document.view` không nhìn thấy mục menu quản trị và bị từ chối ở API.
- **Kết quả** — Người quản trị nắm được trạng thái xuất bản của toàn bộ tài liệu nội dung và pháp lý.
- **Kiểm thử** — [CNT-UT-01](testing.md#cnt-ut-01) · [CNT-CT-01](testing.md#cnt-ct-01)

## UC-CNT-02 — Soạn và lưu bản nháp tài liệu

- **Tác nhân** — Biên tập viên nội dung (`content.document.manage`).
- **Điều kiện trước** — Mở trình sửa một tài liệu qua `GET /api/v1/admin/content/documents/{slug}`.
- **Luồng chính** — Biên tập viên chỉnh sửa siêu dữ liệu SEO, thêm/xóa/di chuyển thứ tự các mục nội dung (`sections`) và bấm **Save** để gửi `PUT /api/v1/admin/content/documents/{slug}` kèm `version` hiện tại. Thành công trả về bản nháp với phiên bản tăng lên và đưa nút **Save** về trạng thái vô hiệu hóa.
- **Luồng thay thế** — Tài liệu chưa từng có bản nháp (`version = 0`) cho phép lưu tạo bản nháp đầu tiên ngay cả khi chưa gõ thêm nội dung. Khi di chuyển hoặc xóa mục nội dung, giao diện thông báo vị trí mới qua vùng trạng thái và giữ tiêu điểm bàn phím trên nút thao tác hợp lệ kế tiếp. Payload gửi lên loại bỏ mọi khóa ID tạm của trình duyệt, chỉ giữ `type`, `schemaVersion`, `data`.
- **Ngoại lệ** — Khi bản nháp đã lưu không có thay đổi, nút **Save** bị vô hiệu hóa (`aria-disabled="true"`) và không phát sinh yêu cầu `PUT`. Khi số mục đạt `maxSections`, nút **Add section** bị ẩn kèm thông báo giới hạn.
- **Kết quả** — Bản nháp mới được lưu an toàn mà chưa làm thay đổi bản công khai đang hiển thị cho khách.
- **Kiểm thử** — [CNT-CT-02](testing.md#cnt-ct-02) · [CNT-CT-03](testing.md#cnt-ct-03)

## UC-CNT-03 — Xuất bản tài liệu và xem lịch sử phiên bản

- **Tác nhân** — Biên tập viên nội dung, Khách (đọc bản công khai).
- **Điều kiện trước** — Tài liệu đã có bản nháp hợp lệ thỏa `minSections`..`maxSections`.
- **Luồng chính** — Lưu nháp và xuất bản là hai thao tác tách biệt. Khi xuất bản qua `POST /api/v1/admin/content/documents/{slug}/publish`, bản nháp hiện tại trở thành bản công bố cho endpoint công khai `GET /api/v1/content/documents/{slug}` và được ghi vào danh sách lịch sử `GET /api/v1/admin/content/documents/{slug}/revisions`.
- **Luồng thay thế** — Các tài liệu có `publicHistory = true` (như văn bản pháp lý) cho phép khách xem lại các bản đã công bố trước đó phía ứng dụng thành viên.
- **Ngoại lệ** — Nội dung chưa xuất bản không xuất hiện trên endpoint công khai.
- **Kết quả** — Trạng thái tài liệu chuyển sang **Đã đồng bộ** và bản mới khả dụng công khai.
- **Kiểm thử** — [CNT-CT-01](testing.md#cnt-ct-01) · [CNT-AC-01](testing.md#cnt-ac-01)

## UC-CNT-04 — Duyệt và tải tệp lên thư viện media

- **Tác nhân** — Nhân viên nội dung chỉ xem (`content.media.view`), Biên tập viên nội dung (có quyền tải lên).
- **Điều kiện trước** — Đã đăng nhập ứng dụng quản trị, mở `/content/media` hoặc hộp chọn `MediaPicker` trong trình soạn thảo.
- **Luồng chính** — Giao diện tải danh sách media từ `GET /api/v1/admin/content/media`. Người có quyền tải lên sử dụng nút **Tải tệp lên** (`+ Upload file`) để mở hộp chọn tệp; nút này là điểm dừng `Tab` duy nhất của thao tác tải lên (`<input type="file">` ẩn không chiếm tiêu điểm bàn phím).
- **Luồng thay thế** — Người chỉ có quyền `content.media.view` (hoặc `MediaPicker` với `canUpload = false`) chỉ duyệt và chọn tệp sẵn có, không nhìn thấy nút tải lên.
- **Ngoại lệ** — Tệp không hợp lệ hoặc người thiếu quyền tải lên bị chặn.
- **Kết quả** — Tệp media được tải lên hoặc chọn chèn vào nội dung tài liệu đúng phân quyền và đảm bảo truy cập bàn phím.
- **Kiểm thử** — [CNT-CT-04](testing.md#cnt-ct-04)

## Quy tắc nghiệp vụ và API liên quan

- Trong menu quản trị, [`/content/documents`](../../../admin/src/app/shell/nav.ts#L274) cần `content.document.view`.
- API chính:
  - [`/api/v1/admin/content/documents/{slug}`](../../openapi.yaml#L2273)
  - [`/api/v1/admin/content/documents/{slug}/publish`](../../openapi.yaml#L9664)
  - [`/api/v1/admin/content/documents/{slug}/revisions`](../../openapi.yaml#L16849)
  - [`/api/v1/content/documents/{slug}`](../../openapi.yaml#L14217)

## Sơ đồ use case

![Use case bản nháp và xuất bản nội dung](diagrams/images/use-case.svg)

Phân tách quyền xem, biên tập bản nháp, xuất bản, quản lý thư viện media và đọc tài liệu công khai. [Nguồn PlantUML](diagrams/source/use-case.puml)

## Sơ đồ hoạt động

![Activity bản nháp và xuất bản nội dung](diagrams/images/activity.svg)

Luồng kiểm tra giới hạn mục, kiểm tra thay đổi trước khi lưu bản nháp theo phiên bản và tách riêng bước xuất bản. [Nguồn PlantUML](diagrams/source/activity.puml)

## Sơ đồ tuần tự

![Sequence bản nháp và xuất bản nội dung](diagrams/images/sequence.svg)

Tương tác giữa giao diện quản trị, backend và ứng dụng thành viên qua các endpoint bản nháp, xuất bản, lịch sử phiên bản và media. [Nguồn PlantUML](diagrams/source/sequence.puml)

## Sơ đồ lớp miền

Không áp dụng sơ đồ lớp miền riêng: nhóm quản trị nội dung vận hành trên tài liệu đánh phiên bản theo `slug` cùng bản sao xuất bản và danh sách tệp media độc lập, không tạo đồ thị quan hệ giữa nhiều thực thể miền cần sơ đồ lớp riêng.

## Kiểm thử

Danh mục ca kiểm thử chi tiết nằm tại [testing.md](testing.md):

- [CNT-UT-01](testing.md#cnt-ut-01) — Logic phân loại trạng thái `unpublished`, `draftAhead`, `synced` ([DocumentsPage.test.tsx](../../../admin/src/features/content/DocumentsPage.test.tsx#L32)).
- [CNT-CT-01](testing.md#cnt-ct-01) — Hiển thị cột trạng thái trên `/content/documents` ([DocumentsPage.test.tsx](../../../admin/src/features/content/DocumentsPage.test.tsx#L61)).
- [CNT-CT-02](testing.md#cnt-ct-02) — Chặn lưu bản không đổi, gửi đúng `version`, tạo bản nháp đầu tiên ([DocumentEditor.test.tsx](../../../admin/src/features/content/DocumentEditor.test.tsx#L59), [Gửi đúng phiên bản](../../../admin/src/features/content/DocumentEditor.test.tsx#L71)).
- [CNT-CT-03](testing.md#cnt-ct-03) — Giới hạn `maxSections` và quản lý tiêu điểm khi di chuyển/xóa mục ([DocumentEditor.test.tsx](../../../admin/src/features/content/DocumentEditor.test.tsx#L98)).
- [CNT-CT-04](testing.md#cnt-ct-04) — Kiểm thử bàn phím và ẩn nút tải lên media khi chỉ có quyền xem ([MediaBrowser.test.tsx](../../../admin/src/features/content/MediaBrowser.test.tsx#L35), [Ẩn tải lên](../../../admin/src/features/content/MediaBrowser.test.tsx#L47)).
