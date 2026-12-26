# Thiết kế Check CV

**Phương án nghiên cứu v4.** Sơ đồ dưới đây mô tả đề xuất có bước duyệt. Luồng hiện tại cho phép bỏ qua JD và yêu cầu gợi ý riêng, xem [đặc tả hiện hành](README.md) và [controller](../../../backend/modules/cvcheck/src/main/java/com/flowcortex/cvcheck/web/CvCheckController.java#L88).

```mermaid
sequenceDiagram
    actor C as Ứng viên
    participant A as Backend
    participant W as Worker
    participant J as Kho việc làm
    C->>A: Gửi CV và JD
    A->>W: Yêu cầu trích xuất và đánh giá
    W-->>A: Trả tín hiệu đánh giá
    A-->>C: Hiện bản sửa để duyệt
    C->>A: Xác nhận
    opt Bật gợi ý
        A->>J: Truy hồi tin phù hợp
        J-->>A: Trả ứng viên kết quả
    end
    A-->>C: Hiện kết quả
```

## Bản CV chỉnh sửa được (đã triển khai, UC-CV-02)

Module `cvcheck`: [`CvDocumentController`](../../../backend/modules/cvcheck/src/main/java/com/flowcortex/cvcheck/web/CvDocumentController.java), [`CvDocumentService`](../../../backend/modules/cvcheck/src/main/java/com/flowcortex/cvcheck/application/CvDocumentService.java), [`CvSplitter`](../../../backend/modules/cvcheck/src/main/java/com/flowcortex/cvcheck/application/CvSplitter.java), [`CvSuggestionLocator`](../../../backend/modules/cvcheck/src/main/java/com/flowcortex/cvcheck/application/CvSuggestionLocator.java). Báo cáo của lần chạy được đọc qua cổng `CvCheckRunRecorder`, do `workflow` triển khai. Schema: migration `V2026.12.24.140`, [ERD](../../ERD.md).

```mermaid
sequenceDiagram
    actor C as Thành viên
    participant A as CvDocumentController
    participant W as workflow (CvCheckRunRecorder)
    participant D as PostgreSQL
    C->>A: POST /documents (runId, CV)
    A->>D: Đã có bản cho runId?
    A->>W: findCompletedReport(runId, owner)
    W-->>A: Tiêu đề và báo cáo
    A->>D: INSERT ... ON CONFLICT DO NOTHING, phiên bản OPENED
    A-->>C: Bản CV kèm vị trí đề xuất
    C->>A: PUT /documents/{id} (revision, mục, trạng thái)
    A->>D: SELECT ... FOR UPDATE, giữ phiên bản, cập nhật (một giao dịch)
    A-->>C: Bản mới, hoặc 409 kèm bản hiện tại
```

## Đánh giá (dự kiến)

- Ưu tiên trích xuất PDF trong worker. Dự kiến chuyển sang xử lý ảnh nếu trích xuất văn bản không đủ. Cần xác minh ranh giới giữa fallback và yêu cầu che dữ liệu cá nhân trước khi gửi nội dung ra ngoài. Ca nghiệm thu phải kiểm tra payload tại ranh giới này.
- Mô hình dùng để tính tín hiệu phù hợp CV–JD và mã hóa tài liệu cho truy hồi. Dẫn phiên bản mô hình đang phục vụ về [quy trình huấn luyện](ml/training.md).
- Kho việc làm đã có [schema và migration](../../ERD.md#kho-việc-làm-cho-cv-checker-v20261203470--v20261203471-v20261216200). Đối chiếu [chu kỳ đồng bộ và cấu hình nguồn](../../../backend/boot/app/src/main/resources/application.yml#L938) khi kiểm tra môi trường.
