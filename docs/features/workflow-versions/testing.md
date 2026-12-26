# Kiểm thử phiên bản workflow

Danh mục ca tiêu biểu cho [UC-WF-VER-01](README.md#uc-wf-ver-01--xem-danh-sách-phiên-bản) đến [UC-WF-VER-08](README.md#uc-wf-ver-08--đặt-phiên-bản-phát-hành). Ghi kết quả thực tế theo [hướng dẫn kiểm thử](../../TESTING.md).

## Integration test

Tất cả các ca dưới đây nằm trong [WorkflowVersionEndpointsIT](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/WorkflowVersionEndpointsIT.java).

### WF-VER-IT-01

- **UC** — UC-WF-VER-02
- **Mục tiêu** — Xác minh lưu phiên bản lần hai khi bản nháp không đổi trả `200` với `deduplicated: true` và không sinh số phiên bản mới.
- **Điều kiện & Dữ liệu** — Workflow nháp của chủ sở hữu đã lưu một phiên bản.
- **Bước** — Gửi `POST /versions` lần thứ hai mà không sửa bản nháp.
- **Kết quả mong đợi** — `200 OK`, `deduplicated = true`, giữ nguyên phiên bản gần nhất.
- **Bằng chứng** — [aSecondUnchangedSaveIsOkAndDeduplicated](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/WorkflowVersionEndpointsIT.java#L44)

### WF-VER-IT-02

- **UC** — UC-WF-VER-01
- **Mục tiêu** — Xác minh `limit` bằng `0` hoặc vượt trần `100` bị từ chối `400` nêu rõ tham số `limit`.
- **Điều kiện & Dữ liệu** — Workflow hợp lệ của người gọi.
- **Bước** — Gửi `GET /versions?limit=0` và `GET /versions?limit=101`.
- **Kết quả mong đợi** — `400 Bad Request` mang thông tin lỗi cho tham số `limit`.
- **Bằng chứng** — [aLimitOverTheCapIs400NamingTheParameter](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/WorkflowVersionEndpointsIT.java#L62) · [aLimitOfZeroIs400NamingTheParameter](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/WorkflowVersionEndpointsIT.java#L289)

### WF-VER-IT-03

- **UC** — UC-WF-VER-01, UC-WF-VER-03, UC-WF-VER-04
- **Mục tiêu** — Xác minh thành viên không sở hữu chỉ đọc được phiên bản đã phát hành dưới dạng khung (`skeleton: true`) và ghim được phiên bản đó.
- **Điều kiện & Dữ liệu** — Workflow chia sẻ/công khai đã phát hành ít nhất một phiên bản; tài khoản thành viên khác.
- **Bước** — Đọc chi tiết phiên bản đã phát hành và gửi `POST /pin`.
- **Kết quả mong đợi** — Phiên bản trả `skeleton = true`; ghim thành công và đọc lại được.
- **Bằng chứng** — [aNonOwnerReadsAReleasedVersionAsASkeletonAndPinsIt](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/WorkflowVersionEndpointsIT.java#L74)

### WF-VER-IT-04

- **UC** — UC-WF-VER-05, UC-WF-VER-06, UC-WF-VER-07, UC-WF-VER-08
- **Mục tiêu** — Xác minh người xem được workflow nhưng không phải chủ sở hữu nhận `403` trên bốn tuyến ghi (đổi ghi chú, khôi phục, sửa nóng, đặt bản phát hành).
- **Điều kiện & Dữ liệu** — Workflow hiển thị với thành viên khác.
- **Bước** — Gọi `PATCH /versions/{n}`, `POST /versions/{n}/rollback`, `POST /hotfix`, `PATCH /published-version` bằng tài khoản không sở hữu.
- **Kết quả mong đợi** — Cả bốn tuyến trả `403 Forbidden`.
- **Bằng chứng** — [aNonOwnerWhoCanSeeTheWorkflowCannotRename](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/WorkflowVersionEndpointsIT.java#L148) · [aNonOwnerWhoCanSeeTheWorkflowCannotRollBack](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/WorkflowVersionEndpointsIT.java#L153) · [aNonOwnerWhoCanSeeTheWorkflowCannotHotfix](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/WorkflowVersionEndpointsIT.java#L158) · [aNonOwnerWhoCanSeeTheWorkflowCannotSetThePublishedVersion](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/WorkflowVersionEndpointsIT.java#L163)

### WF-VER-IT-05

- **UC** — UC-WF-VER-05, UC-WF-VER-06, UC-WF-VER-07, UC-WF-VER-08
- **Mục tiêu** — Xác minh người không có quyền xem workflow nhận `404` trên bốn tuyến ghi để không lộ sự tồn tại của workflow.
- **Điều kiện & Dữ liệu** — Workflow riêng tư và một tài khoản ngoài quyền truy cập.
- **Bước** — Gọi cùng bốn tuyến ghi phiên bản.
- **Kết quả mong đợi** — Cả bốn tuyến trả `404 Not Found`.
- **Bằng chứng** — [aCallerWhoCannotSeeTheWorkflowCannotRename](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/WorkflowVersionEndpointsIT.java#L168) · [aCallerWhoCannotSeeTheWorkflowCannotRollBack](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/WorkflowVersionEndpointsIT.java#L173) · [aCallerWhoCannotSeeTheWorkflowCannotHotfix](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/WorkflowVersionEndpointsIT.java#L178) · [aCallerWhoCannotSeeTheWorkflowCannotSetThePublishedVersion](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/WorkflowVersionEndpointsIT.java#L183)

### WF-VER-IT-06

- **UC** — UC-WF-VER-02, UC-WF-VER-06
- **Mục tiêu** — Xác minh đổi ghi chú trên phiên bản `publish` bị từ chối theo đúng ngôn ngữ người gọi, và workflow dựng sẵn (Ad Video) trả `409` trên mọi tuyến ghi.
- **Điều kiện & Dữ liệu** — Phiên bản có `source = PUBLISH` với `Accept-Language: vi`; workflow Ad Video.
- **Bước** — Gửi `PATCH /versions/{n}` trên bản `publish`; gửi các lệnh ghi phiên bản trên workflow Ad Video.
- **Kết quả mong đợi** — Đổi ghi chú bản `publish` trả `422` tiếng Việt; workflow dựng sẵn trả `409`.
- **Bằng chứng** — [renamingAPublishVersionIsRefusedInVietnameseForAVietnameseCaller](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/WorkflowVersionEndpointsIT.java#L127) · [theOwnerOfTheProductVideoWorkflowIsRefusedEveryVersionWriteWith409](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/WorkflowVersionEndpointsIT.java#L188)

### WF-VER-IT-07

- **UC** — UC-WF-VER-04
- **Mục tiêu** — Xác minh chủ sở hữu tự ghim workflow của mình hoặc ghim phiên bản chưa phát hành đều trả `422` ở trường `version`.
- **Điều kiện & Dữ liệu** — Workflow có bản đã phát hành và bản chưa phát hành.
- **Bước** — Chủ sở hữu gọi `POST /pin`; thành viên khác gọi `POST /pin` cho số phiên bản chưa phát hành.
- **Kết quả mong đợi** — Cả hai trả `422 Unprocessable Entity` với `errors.version`.
- **Bằng chứng** — [theOwnerPinningTheirOwnWorkflowIs422OnTheVersionField](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/WorkflowVersionEndpointsIT.java#L212) · [pinningAVersionThatWasNeverReleasedIs422OnTheVersionField](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/WorkflowVersionEndpointsIT.java#L227)

### WF-VER-IT-08

- **UC** — UC-WF-VER-03
- **Mục tiêu** — Xác minh các nhánh từ chối của `GET /diff`: non-owner đọc `draft` trả `403`, tham chiếu sai trả `400`, chưa có bản phát hành trả `404`, workflow không thấy trả `404`.
- **Điều kiện & Dữ liệu** — Workflow chưa phát hành, workflow đã phát hành, tài khoản owner/non-owner/stranger.
- **Bước** — Gửi các yêu cầu `GET /diff` với tham số `source`/`target` tương ứng.
- **Kết quả mong đợi** — Trả đúng mã trạng thái `403`, `400`, `404` và thông điệp lỗi theo trường.
- **Bằng chứng** — [aNonOwnerCannotDiffTheLiveDraft](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/WorkflowVersionEndpointsIT.java#L246) · [anInvalidDiffSideIs400NamingTheParameter](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/WorkflowVersionEndpointsIT.java#L115) · [aBadTargetRefInADiffIs400NamingTheTargetParameter](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/WorkflowVersionEndpointsIT.java#L262) · [diffingPublishedBeforeAnyVersionExistsIs404NoneYet](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/WorkflowVersionEndpointsIT.java#L275) · [aWorkflowTheCallerCannotSeeIsNotFound](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/WorkflowVersionEndpointsIT.java#L103)

## Component test

### WF-VER-CT-01

- **UC** — UC-WF-VER-01
- **Mục tiêu** — Kiểm tra `VersionsPanel`: bộ điều khiển chủ sở hữu vs thành viên khác, nút "Load more" theo con trỏ, trạng thái hết danh sách, workflow Ad Video, đang tải, lỗi 5xx có "Retry" và 404 không "Retry".
- **Điều kiện & Dữ liệu** — Mock API `/versions` theo từng trạng thái.
- **Bước** — Render `VersionsPanel` ở từng vai trò và trạng thái phản hồi.
- **Kết quả mong đợi** — Hiển thị đúng điều khiển, nối trang mới theo `nextBeforeVersion` và xử lý lỗi đúng quy ước.
- **Bằng chứng** — [VersionsPanel.test.tsx](../../../frontend/src/features/workflow/versions/VersionsPanel.test.tsx)

### WF-VER-CT-02

- **UC** — UC-WF-VER-02, UC-WF-VER-05, UC-WF-VER-06, UC-WF-VER-08
- **Mục tiêu** — Kiểm tra các thao tác ghi: Lưu (`201` và `200 deduplicated`), chặn ghi chú 201 ký tự, Rename chỉ mở cho `manual`/`hotfix`, "Set as published" gửi `versionId`.
- **Điều kiện & Dữ liệu** — `VersionsPanel` ở vai trò chủ sở hữu.
- **Bước** — Nhập ghi chú, bấm Save, Hotfix, Rename, Set as published.
- **Kết quả mong đợi** — Gửi đúng payload và chặn yêu cầu khi ghi chú vượt 200 ký tự.
- **Bằng chứng** — [VersionActions.test.tsx](../../../frontend/src/features/workflow/versions/VersionActions.test.tsx)

### WF-VER-CT-03

- **UC** — UC-WF-VER-07
- **Mục tiêu** — Kiểm tra hộp thoại xác nhận khôi phục: xác nhận gửi đúng một POST, Hủy hoặc Escape không gửi và trả tiêu điểm về nút "Roll back".
- **Điều kiện & Dữ liệu** — Danh sách có ít nhất một phiên bản.
- **Bước** — Mở hộp thoại Roll back rồi thử Xác nhận, Hủy và nhấn phím Escape.
- **Kết quả mong đợi** — Chỉ xác nhận mới gọi API; hủy trả focus về nút gốc.
- **Bằng chứng** — [RollbackConfirm.test.tsx](../../../frontend/src/features/workflow/versions/RollbackConfirm.test.tsx)

### WF-VER-CT-04

- **UC** — UC-WF-VER-03, UC-WF-VER-04
- **Mục tiêu** — Kiểm tra hộp thoại so sánh (`source=draft&target=3`, ẩn `draft` với non-owner, hiện cảnh báo khung) và luồng ghim/bỏ ghim cùng biểu ngữ.
- **Điều kiện & Dữ liệu** — `VersionDiffDialog` và `PinControl` với owner và non-owner.
- **Bước** — Chọn hai phía để so sánh; thực hiện Pin và Unpin.
- **Kết quả mong đợi** — Gửi đúng tham số diff và hiển thị/ẩn biểu ngữ ghim sau phản hồi.
- **Bằng chứng** — [VersionDiffDialog.test.tsx](../../../frontend/src/features/workflow/versions/VersionDiffDialog.test.tsx) · [PinControl.test.tsx](../../../frontend/src/features/workflow/versions/PinControl.test.tsx)

### WF-VER-CT-05

- **UC** — UC-WF-VER-02, UC-WF-VER-05, UC-WF-VER-06, UC-WF-VER-07, UC-WF-VER-08
- **Mục tiêu** — Kiểm tra phản ứng giao diện khi máy chủ từ chối (mất quyền sở hữu 403, workflow dựng sẵn 409, phiên bản bị mất 404, ghi chú quá dài 400).
- **Điều kiện & Dữ liệu** — Phản hồi lỗi tương ứng bảng `errorMap`.
- **Bước** — Kích hoạt từng thao tác ghi và kiểm tra cập nhật UI.
- **Kết quả mong đợi** — Hiển thị thông báo đúng và làm mới/gỡ bảng theo đúng quy ước.
- **Bằng chứng** — [VersionsPanelRefusals.test.tsx](../../../frontend/src/features/workflow/versions/VersionsPanelRefusals.test.tsx)

### WF-VER-CT-06

- **UC** — UC-WF-VER-01 đến UC-WF-VER-08
- **Mục tiêu** — Kiểm tra ánh xạ lỗi S2-1 đến S2-14 bằng cả tiếng Anh và tiếng Việt.
- **Điều kiện & Dữ liệu** — Tập mã lỗi và cấu trúc ProblemDetail.
- **Bước** — Chạy hàm ánh xạ lỗi trong `errorMap`.
- **Kết quả mong đợi** — Mỗi trường hợp trả đúng thông điệp bản địa hóa và hành động hồi phục.
- **Bằng chứng** — [errorMap.test.ts](../../../frontend/src/features/workflow/versions/errorMap.test.ts)

### WF-VER-CT-07

- **UC** — UC-WF-VER-01 đến UC-WF-VER-08
- **Mục tiêu** — Kiểm tra trợ năng (tên truy cập, vùng cuộn bảng khác biệt có `tabindex="0"`, kích thước mục tiêu chạm và bố cục CSS).
- **Điều kiện & Dữ liệu** — Các thành phần bảng phiên bản và hộp thoại so sánh.
- **Bước** — Render và kiểm tra thuộc tính ARIA/keyboard/CSS.
- **Kết quả mong đợi** — Đạt yêu cầu truy cập và không lỗi bố cục.
- **Bằng chứng** — [versionsA11y.test.tsx](../../../frontend/src/features/workflow/versions/versionsA11y.test.tsx)

### WF-VER-CT-08

- **UC** — UC-WF-VER-01, UC-WF-VER-02
- **Mục tiêu** — Kiểm tra hook `useVersions`: khóa làm mới, phân trang theo con trỏ và cờ `deduplicated`.
- **Điều kiện & Dữ liệu** — Query client và mock dữ liệu phân trang.
- **Bước** — Gọi các hàm đọc trang, tải thêm và mutation lưu phiên bản.
- **Kết quả mong đợi** — Quản lý đúng cache key, con trỏ và cờ `deduplicated`.
- **Bằng chứng** — [useVersions.test.ts](../../../frontend/src/features/workflow/useVersions.test.ts)

## Nghiệm thu thủ công

### WF-VER-MT-01

- **UC** — UC-WF-VER-01 đến UC-WF-VER-08
- **Trạng thái** — Chưa tự động hóa (nghiệm thu thủ công trên trình duyệt).
- **Mục tiêu** — Kiểm tra `VersionsPanel`, hộp thoại khôi phục và hộp thoại so sánh ở độ rộng 375 px và 1920 px.
- **Điều kiện** — Trang chi tiết workflow có gắn `VersionsSlot` (`WorkflowAfterStart`).
- **Bước** — Mở trang ở hai kích thước màn hình, mở từng hộp thoại và cuộn bảng khác biệt.
- **Kết quả mong đợi** — Không cuộn ngang toàn trang, bảng khác biệt cuộn gọn trong vùng của nó.
