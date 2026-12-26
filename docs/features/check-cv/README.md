# Check CV

**Đã có đánh giá, xem báo cáo, tìm việc theo yêu cầu, dịch báo cáo và API backend cho bản CV chỉnh sửa được.** [Cấu hình gốc](../../../backend/boot/app/src/main/resources/application.yml#L932) bật `FLOWCORTEX_CV_CHECK_ENABLED` mặc định; Studio chỉnh sửa CV có công tắc riêng (`FLOWCORTEX_CV_STUDIO_ENABLED`, mặc định tắt). Các hướng nghiên cứu trong [đặc tả ban đầu](../../CHECKCV_SPEC.md) và [hướng dẫn kho việc làm](../../CV_CHECK_JOB_FEED_IMPLEMENTATION.md) cần đối chiếu với cấu hình triển khai.

Xem thêm [thiết kế](design.md), [huấn luyện](ml/training.md) và [đánh giá mô hình](ml/evaluation.md).

## UC-CV-01 — Đánh giá CV và tìm việc

- **Tác nhân** — Thành viên đã đăng nhập.
- **Điều kiện trước** — `FLOWCORTEX_CV_CHECK_ENABLED=true`, thành viên đăng nhập hợp lệ, còn hạn mức ngày và đủ credit (nếu bật tính phí).
- **Luồng chính** —
  1. Thành viên mở `/check-cv`, tải lên PDF (xem trước mặc định vừa khung, dựng tối đa 8 trang đầu với tệp dài hơn) hoặc dán nội dung CV, và có thể bổ sung mô tả công việc (JD).
  2. Giao diện gọi [API đánh giá](../../openapi.yaml#L6350) (`POST /api/v1/cv-check`, hỗ trợ JSON hoặc multipart). Backend kiểm tra công tắc, tính phí và hạn mức, đánh giá CV và ghi lượt chạy vào lịch sử (phản hồi thành công kèm header `X-Run-Id` khi ghi lịch sử thành công).
  3. Thành viên xem điểm tổng, từng tiêu chí và phần đối chiếu JD (nếu có); có thể mở lại báo cáo từ `/runs/:runId`.
  4. Khi cần, thành viên chủ động bấm tìm việc ([API gợi ý việc làm](../../openapi.yaml#L6409)) hoặc bấm dịch báo cáo ([API dịch báo cáo](../../openapi.yaml#L6391)). Việc chỉ mở thẻ việc làm chưa gửi yêu cầu tính điểm.
- **Luồng thay thế** — Mở báo cáo trong lịch sử chỉ gửi yêu cầu dịch khi ngôn ngữ báo cáo khác ngôn ngữ giao diện. Bấm đúp **Tìm việc phù hợp** chỉ gửi một yêu cầu duy nhất.
- **Ngoại lệ** — Khi `FLOWCORTEX_CV_CHECK_ENABLED=false`, API dừng ngay trước khi tính phí hoặc trừ hạn mức (`503`). Nếu PDF không phải CV hoặc JD không hợp lệ, giao diện phân biệt rõ lỗi theo từng đầu vào. Khi lỗi nhà cung cấp, backend hoàn cả điểm và hạn mức; khi từ chối do nội dung, chỉ hoàn điểm (không hoàn hạn mức); khi gợi ý việc làm không có tin phù hợp, hoàn điểm. Trên màn lịch sử `/runs/:runId`, lượt thất bại (`unavailable`, `busy`, `blocked`) hiển thị thông báo đã bản địa hóa, không lộ mã lỗi kỹ thuật và không khẳng định đã hoàn điểm.
- **Kết quả** — Thành viên nhận báo cáo đánh giá CV, đối chiếu JD, danh sách việc làm phù hợp (theo yêu cầu) và bản dịch báo cáo nếu cần.
- **Kiểm thử liên quan** — [CV-UT-01](testing.md#cv-ut-01), [CV-CT-01](testing.md#cv-ct-01), [CV-UI-01](testing.md#cv-ui-01) đến [CV-UI-06](testing.md#cv-ui-06), [CV-IT-01](testing.md#cv-it-01) đến [CV-IT-03](testing.md#cv-it-03), [CV-AC-01](testing.md#cv-ac-01), [CV-AC-02](testing.md#cv-ac-02).

## UC-CV-02 — Giữ và sửa bản CV của một lần đánh giá

- **Tác nhân** — Thành viên đã đăng nhập (chủ lượt đánh giá).
- **Điều kiện trước** — **Đã triển khai ở backend; chưa có màn hình.** `FLOWCORTEX_CV_STUDIO_ENABLED=true` (ngoại trừ thao tác xóa vẫn hoạt động cả khi công tắc tắt) và tồn tại lượt đánh giá CV của chính thành viên đã hoàn tất, chưa xóa và có báo cáo.
- **Luồng chính** —
  1. Thành viên mở bản CV của một lần đánh giá qua `POST /api/v1/cv-check/documents` (multipart gồm `runId` và `cvFile` hoặc `cvText`). Lần đầu hệ thống tách mục/dòng theo quy tắc cố định, lưu `cv_document` kèm đề xuất và trả `201`; các lần mở lại trả `200` với bản đã lưu mà không đọc lại tệp gửi kèm. Thao tác này không gọi mô hình AI, không trừ credit và không tính vào hạn mức Check CV.
  2. Thành viên đọc danh sách (`GET /api/v1/cv-check/documents`, lọc theo `runId`) và chi tiết (`GET .../documents/{id}`), trong đó mỗi phản hồi tự tính lại tối đa 10 vị trí đề xuất theo đơn vị UTF-16, kèm `hasBlank` và `unsupportedNumbers`.
  3. Thành viên lưu toàn bộ mục và trạng thái đề xuất kèm `revision` hiện tại qua `PUT .../documents/{id}` (áp dụng, từ chối và hoàn tác đề xuất đều là thao tác lưu chuẩn).
  4. Thành viên xem, chủ động lưu hoặc khôi phục phiên bản cũ (`GET|POST .../{id}/versions`, `GET .../{id}/versions/{versionId}`, `POST .../{versionId}/restore`).
  5. Thành viên có thể xóa một bản (`DELETE .../{id}`) hoặc toàn bộ (`DELETE .../documents`), kể cả khi công tắc `cvStudio` đang tắt.
- **Luồng thay thế** — Hệ thống tự giữ lại phiên bản nội dung bị thay khi client gửi `keepVersion` hoặc phiên bản gần nhất đã cũ ít nhất 5 phút, giữ lại bản lúc mở và tối đa 19 bản mới nhất.
- **Ngoại lệ** — Lần chạy không thuộc chủ, chưa hoàn tất, đã xóa hoặc thiếu báo cáo trả `404` (`cv-run-not-found`). Mở CV vượt giới hạn tách trả `400` (`cv-too-long`, không cắt bớt); đọc tệp lỗi trả `400`/`422`. Lưu vượt giới hạn (60.000 ký tự, 100 mục, 1.000 dòng, 5.000 ký tự/dòng, 200 ký tự/tiêu đề) hoặc sai mã/trùng mã/ký tự điều khiển trả `400` (`cv-document-invalid`). Lưu với `revision` cũ trả `409` (`cv-document-changed`) kèm bản hiện tại. Vượt ngân sách 120 lượt/phút (`FLOWCORTEX_CV_STUDIO_PER_MINUTE`) trả `429` (`cv-check-rate-limited`).
- **Kết quả** — Bản CV đã tách cấu trúc, lịch sử phiên bản (tối đa 20 bản) và trạng thái từng đề xuất được lưu bền vững, cho phép khôi phục hoặc xóa vĩnh viễn theo yêu cầu chủ sở hữu.
- **Kiểm thử liên quan** — [CV-UT-02](testing.md#cv-ut-02) đến [CV-UT-06](testing.md#cv-ut-06), [CV-IT-04](testing.md#cv-it-04), [CV-IT-05](testing.md#cv-it-05).

## Quy tắc và dữ liệu cá nhân

### Quy tắc tách và định vị đề xuất (CV Studio)

- Tách theo quy tắc cố định: mỗi dòng không trống của CV nằm trong một tiêu đề mục hoặc một dòng nội dung; dấu đầu dòng thành cờ `bullet`; thông tin liên hệ giữ nguyên. Tiêu đề không nhận ra giữ lại thành dòng thường; dòng ngắn viết hoa lạ có thể thành một mục `OTHER` để thành viên tự sửa.
- Vị trí của đề xuất được tính lại ở mỗi phản hồi (mã mục dòng, `start`, `length` theo đơn vị UTF-16), tối đa 10 vị trí. Khác khoảng trắng, dạng Unicode, dấu đầu dòng và chỗ che thông tin liên hệ được bỏ qua; khác chữ thì không khớp.
- `hasBlank` đánh dấu câu đề xuất còn chỗ trống trong ngoặc vuông; `unsupportedNumbers` liệt kê số không có trong CV lúc mở.
- Giới hạn khi lưu: 60.000 ký tự, 100 mục, 1.000 dòng, 5.000 ký tự mỗi dòng, 200 ký tự mỗi tiêu đề (`400 cv-document-invalid`). Khi mở, CV tách ra vượt giới hạn bị từ chối `400 cv-too-long`, không cắt bớt.
- Ngân sách riêng 120 lượt mỗi phút mỗi thành viên (`FLOWCORTEX_CV_STUDIO_PER_MINUTE`), độc lập với công tắc và hạn mức của Check CV.

### Dữ liệu cá nhân

Chỉ CV mà chủ của nó chủ động mở để sửa mới được lưu vào `cv_document` và `cv_document_version` (toàn văn đã tách kể cả tên, email, số điện thoại, liên kết, các đề xuất và phiên bản). Tệp tải lên không được lưu; nội dung CV không được ghi log. Khi thành viên gọi `DELETE`, bản CV và mọi phiên bản bị xóa ngay và vĩnh viễn. Xóa lần chạy khỏi lịch sử không xóa bản CV; xóa tài khoản người dùng xóa theo nhờ khóa ngoại `ON DELETE CASCADE`. Báo cáo trong lịch sử chạy không bị thay đổi.

## Sơ đồ use case

![Use case Check CV và CV Studio](diagrams/images/use-case.svg)

[Nguồn PlantUML](diagrams/source/use-case.puml)

## Sơ đồ hoạt động

![Hoạt động đánh giá CV, gợi ý việc làm và chỉnh sửa bản CV](diagrams/images/activity.svg)

[Nguồn PlantUML](diagrams/source/activity.puml)

## Sơ đồ tuần tự

![Tuần tự đánh giá CV và quản lý bản CV chỉnh sửa được](diagrams/images/sequence.svg)

[Nguồn PlantUML](diagrams/source/sequence.puml)

## Sơ đồ lớp miền

![Các lớp miền của tính năng Check CV và CV Studio](diagrams/images/domain-class.svg)

Sơ đồ mô tả bản CV lưu trữ (`CvDocumentRepository.DocumentRow`), phiên bản lịch sử (`CvDocumentRepository.VersionRow`), nội dung có kiểm định biên (`CvDocumentContent`, `CvSection`, `CvItem`, `CvSuggestionState`) và bản ghi tính phí/hạn mức (`CvCheckMetering.Charge`). [Nguồn PlantUML](diagrams/source/domain-class.puml) · [ERD](../../ERD.md#bản-cv-chỉnh-sửa-được-v20261224140)

## Kiểm thử

Danh mục chi tiết từng ca kiểm thử Unit, Component, Giao diện, Integration và Nghiệm thu nằm tại [testing.md](testing.md):

- **Unit test (backend):** [CV-UT-01](testing.md#cv-ut-01) đến [CV-UT-06](testing.md#cv-ut-06).
- **Component test (frontend):** [CV-CT-01](testing.md#cv-ct-01).
- **Kiểm thử giao diện (frontend):** [CV-UI-01](testing.md#cv-ui-01) đến [CV-UI-06](testing.md#cv-ui-06).
- **Integration test (backend):** [CV-IT-01](testing.md#cv-it-01) đến [CV-IT-05](testing.md#cv-it-05).
- **Nghiệm thu thủ công:** [CV-AC-01](testing.md#cv-ac-01), [CV-AC-02](testing.md#cv-ac-02).
