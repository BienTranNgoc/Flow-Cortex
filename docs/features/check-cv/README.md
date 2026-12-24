# Check CV

**Trạng thái: Dự kiến.** Trang này ghi phạm vi sản phẩm đã mô tả trong kế hoạch Check CV v4. Các nhánh dưới đây cần xác nhận khi triển khai.

## UC-CV-01 — Đánh giá CV theo mô tả công việc

Ứng viên cung cấp một CV và một mô tả công việc (JD) mỗi lượt. Kết quả dự kiến gồm đánh giá độ phù hợp và đề xuất sửa CV để ứng viên duyệt. Gợi ý việc làm mặc định bật và có thể tắt trên biểu mẫu. Các màn hình cần mô tả khi triển khai gồm biểu mẫu khởi chạy, tiến độ, kết quả đánh giá và duyệt chỉnh sửa.

```mermaid
flowchart TD
    Input["Nộp một CV và một JD"] --> Parse["Trích xuất và kiểm tra nội dung"]
    Parse --> Valid{"Đủ dữ liệu để đánh giá?"}
    Valid -->|Không| Error["Báo vấn đề với đầu vào"]
    Valid -->|Có| Score["Đánh giá độ phù hợp"]
    Score --> Rewrite["Đề xuất sửa CV"]
    Rewrite --> Approval["Chờ ứng viên duyệt"]
    Approval --> Recommend{"Bật gợi ý việc làm?"}
    Recommend -->|Có| Search["Truy hồi việc làm phù hợp"]
    Recommend -->|Không| Result["Trả kết quả"]
    Search --> Result
```

Xem [thiết kế](design.md), [ca kiểm thử](testing.md), [huấn luyện](ml/training.md) và [đánh giá mô hình](ml/evaluation.md).

## UC-CV-02 — Giữ và sửa bản CV của một lần đánh giá

**Đã triển khai ở backend; chưa có màn hình.** Công tắc `cvStudio` (`FLOWCORTEX_CV_STUDIO_ENABLED`) mặc định tắt.

Thành viên đã đăng nhập:

- Mở CV của một lần đánh giá đã hoàn tất (`POST /api/v1/cv-check/documents`, multipart `runId` và `cvFile` hoặc `cvText`). Lần đầu trả 201, các lần sau trả 200 với bản đã có và không đọc CV gửi kèm. Không gọi mô hình, không trừ credit, không tính vào hạn mức ngày.
- Đọc và liệt kê bản CV (`GET .../documents`, có thể lọc theo `runId`; `GET .../documents/{id}`).
- Lưu toàn bộ mục và trạng thái đề xuất với `revision` hiện tại (`PUT .../documents/{id}`); áp dụng, từ chối và hoàn tác đều là lưu thường.
- Xem, giữ và khôi phục phiên bản (`GET|POST .../{id}/versions`, `GET .../{id}/versions/{versionId}`, `POST .../{versionId}/restore`).
- Xóa một bản hoặc tất cả (`DELETE .../{id}`, `DELETE .../documents`), kể cả khi công tắc đang tắt.

Phản hồi của `POST /api/v1/cv-check` thành công mang header `X-Run-Id` khi lần chạy được ghi vào lịch sử.

```mermaid
flowchart TD
    Open["Mở CV của một lần đánh giá"] --> Exists{"Đã có bản CV?"}
    Exists -->|Có| Return["Trả bản đã lưu (200)"]
    Exists -->|Không| Run{"Lần chạy của mình, hoàn tất, chưa xóa, có báo cáo?"}
    Run -->|Không| NotFound["404 cv-run-not-found"]
    Run -->|Có| Read{"Đọc được CV, không quá 40.000 ký tự?"}
    Read -->|Không| Refused["400 hoặc 422 theo lý do"]
    Read -->|Có| Split["Tách mục và dòng, lưu kèm đề xuất (201)"]
    Split --> Edit["Sửa và lưu theo revision"]
    Edit --> Stale{"revision còn mới?"}
    Stale -->|Không| Conflict["409 cv-document-changed kèm bản hiện tại"]
    Stale -->|Có| Edit
```

### Quy tắc

- Tách theo quy tắc cố định: mỗi dòng không trống của CV nằm trong một tiêu đề mục hoặc một dòng nội dung; dấu đầu dòng thành cờ `bullet`; thông tin liên hệ giữ nguyên. Tiêu đề không nhận ra thì ở lại thành dòng thường; dòng ngắn viết hoa lạ (ví dụ tên người ở cột bên) có thể thành một mục `OTHER`, thành viên tự sửa.
- Vị trí của đề xuất được tính lại ở mỗi phản hồi (mã mục dòng, `start`, `length` theo đơn vị UTF-16), tối đa 10 vị trí. Khác khoảng trắng, dạng Unicode, dấu đầu dòng và chỗ che thông tin liên hệ được bỏ qua; khác chữ thì không khớp.
- `hasBlank` đánh dấu câu đề xuất còn chỗ trống trong ngoặc vuông; `unsupportedNumbers` liệt kê số không có trong CV lúc mở.
- Giới hạn khi lưu: 60.000 ký tự, 100 mục, 1.000 dòng, 5.000 ký tự mỗi dòng, 200 mỗi tiêu đề (400 `cv-document-invalid`). Khi mở, CV tách ra vượt giới hạn bị từ chối 400 `cv-too-long`; không cắt bớt.
- Nội dung bị thay được giữ thành phiên bản khi client yêu cầu (`keepVersion`) hoặc khi phiên bản mới nhất đã cũ ít nhất 5 phút; giữ bản lúc mở và 19 bản mới nhất.
- Ngân sách riêng 120 lượt mỗi phút mỗi thành viên (`FLOWCORTEX_CV_STUDIO_PER_MINUTE`), không phụ thuộc công tắc và hạn mức của Check CV.

### Dữ liệu cá nhân

Chỉ CV mà chủ của nó mở để sửa mới được lưu: toàn văn đã tách (kể cả tên, email, số điện thoại, liên kết), các đề xuất và phiên bản, trong `cv_document` và `cv_document_version`. Tệp tải lên không được lưu; nội dung CV không được ghi log. Thành viên xóa bằng `DELETE`: bản CV và mọi phiên bản bị xóa ngay và vĩnh viễn. Xóa lần chạy khỏi lịch sử không xóa bản CV; xóa dòng người dùng xóa theo (khóa ngoại CASCADE). Báo cáo trong lịch sử chạy không bị đụng tới.
