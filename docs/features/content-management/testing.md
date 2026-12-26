# Kiểm thử bản nháp và xuất bản nội dung

Danh mục ca kiểm thử tiêu biểu cho [Bản nháp và xuất bản nội dung](README.md). Liên kết trỏ trực tiếp tới các assertion trong bộ test tự động của ứng dụng quản trị (`admin`).

## Unit test

### CNT-UT-01

- **UC liên quan** — [UC-CNT-01](README.md#uc-cnt-01--xem-danh-sách-và-trạng-thái-tài-liệu).
- **Mục tiêu** — Xác nhận hàm `documentStatus` phân loại chính xác ba trạng thái từ cặp `(draftVersion, publishedVersion)`: chưa xuất bản (`publishedVersion = 0`), có nháp mới hơn (`draftVersion > publishedVersion > 0`) và đã đồng bộ (`draftVersion = publishedVersion > 0`).
- **Điều kiện** — Gọi trực tiếp hàm `documentStatus`.
- **Dữ liệu** — `(3, 0)`, `(0, 0)`, `(4, 3)` và `(2, 2)`.
- **Các bước** — Truyền từng cặp phiên bản vào `documentStatus`.
- **Kết quả mong đợi** — Trả lần lượt `unpublished` (`muted`), `draftAhead` (`warning`) và `synced` (`success`).
- **Liên kết kiểm thử** — [Chưa xuất bản](../../../admin/src/features/content/DocumentsPage.test.tsx#L32) · [Có nháp mới hơn](../../../admin/src/features/content/DocumentsPage.test.tsx#L43) · [Đã đồng bộ](../../../admin/src/features/content/DocumentsPage.test.tsx#L50)

## Component test

### CNT-CT-01

- **UC liên quan** — [UC-CNT-01](README.md#uc-cnt-01--xem-danh-sách-và-trạng-thái-tài-liệu).
- **Mục tiêu** — Xác nhận trang `/content/documents` hiển thị đúng cột trạng thái cho các tài liệu chưa xuất bản, có bản nháp mới và đã đồng bộ.
- **Điều kiện** — Tài khoản có `content.document.view`, API trả 3 tài liệu mẫu.
- **Dữ liệu** — `legal-refund` (`1/0`), `legal-terms` (`4/3`), `legal-privacy` (`2/2`).
- **Các bước** — Mở `/content/documents` và đọc văn bản cột trạng thái của 3 hàng.
- **Kết quả mong đợi** — Ba hàng lần lượt hiển thị `Unpublished`, `New draft` và `Synced`.
- **Liên kết kiểm thử** — [Phân biệt trạng thái xuất bản](../../../admin/src/features/content/DocumentsPage.test.tsx#L61)

### CNT-CT-02

- **UC liên quan** — [UC-CNT-02](README.md#uc-cnt-02--soạn-và-lưu-bản-nháp-tài-liệu).
- **Mục tiêu** — Xác nhận không gửi yêu cầu `PUT` khi bản nháp đã lưu không thay đổi, gửi đúng `version` khi có sửa đổi, cho phép tạo bản nháp đầu tiên khi `version = 0` dù chưa nhập thêm, và không rò rỉ trường ID phía client trong payload `sections`.
- **Điều kiện** — Tài khoản `CONTENT_EDITOR` có `content.document.view` và `content.document.manage`.
- **Dữ liệu** — Tài liệu `terms` ở `version = 3` (không đổi / sửa SEO title / thêm và di chuyển mục) và `version = 0`.
- **Các bước** — Bấm **Save** khi không sửa gì; sửa tiêu đề SEO rồi lưu; mở tài liệu `version = 0` và bấm **Save**; thêm mục, di chuyển mục rồi lưu.
- **Kết quả mong đợi** — Bản không đổi vô hiệu hóa nút Lưu và 0 yêu cầu `PUT`; sửa đổi gửi đúng `{ version: 3 }` và báo `Saved as version 4`; `version = 0` gửi `PUT` và tạo `version 1`; mỗi phần tử trong `sections` chỉ chứa đúng 3 khóa `data`, `schemaVersion`, `type`.
- **Liên kết kiểm thử** — [Không gửi lại bản không đổi](../../../admin/src/features/content/DocumentEditor.test.tsx#L59) · [Gửi đúng phiên bản](../../../admin/src/features/content/DocumentEditor.test.tsx#L71) · [Tạo bản nháp đầu tiên khi version = 0](../../../admin/src/features/content/DocumentEditor.test.tsx#L87) · [Không gửi ID nội bộ client](../../../admin/src/features/content/DocumentEditor.test.tsx#L176)

### CNT-CT-03

- **UC liên quan** — [UC-CNT-02](README.md#uc-cnt-02--soạn-và-lưu-bản-nháp-tài-liệu).
- **Mục tiêu** — Xác nhận giới hạn số mục `maxSections` và quản lý tiêu điểm/thông báo trạng thái khi di chuyển hoặc xóa mục nội dung bằng chuột và bàn phím.
- **Điều kiện** — Trình sửa `DocumentEditor` mở tài liệu có các mục `richText`.
- **Dữ liệu** — `maxSections = 1` (đủ và dưới giới hạn); danh sách 3 mục `['A', 'B', 'C']` và 1 mục `['A']`.
- **Các bước** — Kiểm tra ẩn/hiện nút **Add section**; di chuyển mục 3 lên hai lần bằng `Enter`, di chuyển ra biên, xóa mục giữa, xóa mục cuối và xóa mục duy nhất.
- **Kết quả mong đợi** — Đạt `maxSections` thì ẩn nút **Add section**; tiêu điểm luôn bám đúng nút thao tác hợp lệ kế tiếp và vùng `<output>` thông báo đúng vị trí/mục vừa thao tác.
- **Liên kết kiểm thử** — [Giới hạn maxSections](../../../admin/src/features/content/DocumentEditor.test.tsx#L98) · [Di chuyển mục bằng bàn phím](../../../admin/src/features/content/DocumentEditor.test.tsx#L116) · [Giữ tiêu điểm ở biên](../../../admin/src/features/content/DocumentEditor.test.tsx#L129) · [Quản lý tiêu điểm khi xóa mục](../../../admin/src/features/content/DocumentEditor.test.tsx#L148)

### CNT-CT-04

- **UC liên quan** — [UC-CNT-04](README.md#uc-cnt-04--duyệt-và-tải-tệp-lên-thư-viện-media).
- **Mục tiêu** — Xác nhận nút **+ Upload file** là điểm dừng `Tab` duy nhất (không focus vào `<input type="file">` ẩn), và bị ẩn hoàn toàn trên cả `MediaLibraryPage` lẫn `MediaPicker` khi người gọi chỉ có quyền `content.media.view` (`canUpload = false`).
- **Điều kiện** — Tài khoản quản trị đầy đủ quyền hoặc `VIEWER` chỉ giữ `content.media.view`.
- **Dữ liệu** — Thư viện media trống.
- **Các bước** — Di chuyển bằng phím `Tab` trên `/content/media`; mở `MediaLibraryPage` với quyền chỉ xem; mở `MediaPicker` với `canUpload = true` và `canUpload = false`.
- **Kết quả mong đợi** — `Tab` nhảy thẳng từ combobox tới nút **+ Upload file**; người chỉ xem và `canUpload = false` không thấy nút **+ Upload file**.
- **Liên kết kiểm thử** — [Điểm dừng Tab của nút tải lên](../../../admin/src/features/content/MediaBrowser.test.tsx#L35) · [Ẩn tải lên khi chỉ được xem](../../../admin/src/features/content/MediaBrowser.test.tsx#L47) · [Ẩn tải lên trong MediaPicker](../../../admin/src/features/content/MediaBrowser.test.tsx#L58)

## Nghiệm thu thủ công

### CNT-AC-01

- **UC liên quan** — [UC-CNT-03](README.md#uc-cnt-03--xuất-bản-tài-liệu-và-xem-lịch-sử-phiên-bản).
- **Trạng thái** — **Chưa tự động hóa (nghiệm thu thủ công cuối-đến-cuối).**
- **Mục tiêu** — Xác nhận sau khi bấm Xuất bản một tài liệu pháp lý tại `/content/documents`, trang công khai tương ứng phía thành viên hiển thị ngay nội dung mới và lưu bản trước vào danh sách lịch sử `/revisions`.
- **Điều kiện** — Chạy đủ backend, admin và frontend với tài khoản có quyền xuất bản nội dung.
- **Các bước** — Lưu bản nháp mới cho `legal-terms`, bấm xuất bản, kiểm tra trạng thái chuyển sang `Synced`, rồi mở `/legal/terms` và lịch sử phiên bản trên ứng dụng thành viên.
- **Kết quả mong đợi** — Trang công khai hiện nội dung vừa xuất bản; bản trước truy cập được trong lịch sử.
