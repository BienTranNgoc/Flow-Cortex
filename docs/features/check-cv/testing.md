# Kiểm thử Check CV

Danh mục ca tiêu biểu cho [UC-CV-01](README.md#uc-cv-01--đánh-giá-cv-và-tìm-việc) và [UC-CV-02](README.md#uc-cv-02--giữ-và-sửa-bản-cv-của-một-lần-đánh-giá). Kết quả chất lượng NLP được quản lý riêng trong [đánh giá mô hình](ml/evaluation.md).

## Unit test

### CV-UT-01

- **Use case:** UC-CV-01
- **Mục tiêu:** Xác minh quy tắc công tắc tắt dừng trước khi tính phí, hoàn phí và hạn mức theo đúng loại lỗi, và gắn header `X-Run-Id` chỉ khi ghi được lượt chạy vào lịch sử.
- **Điều kiện & dữ liệu:** `CvCheckController` với các giả lập tắt công tắc, lỗi nhà cung cấp, từ chối nội dung, gợi ý không có tin phù hợp và lỗi ghi lịch sử.
- **Bước:** Gọi các điểm cuối đánh giá và gợi ý việc làm trong `CvCheckControllerTest`.
- **Kết quả mong đợi:** Cờ tắt trả `503` không trừ phí; lỗi nhà cung cấp hoàn cả điểm và hạn mức; từ chối nội dung chỉ hoàn điểm; gợi ý rỗng hoàn điểm; `X-Run-Id` chỉ xuất hiện khi ghi lịch sử thành công.
- **Bằng chứng:** [Tắt cờ trước khi tính phí](../../../backend/modules/cvcheck/src/test/java/com/flowcortex/cvcheck/web/CvCheckControllerTest.java#L74) · [Lỗi nhà cung cấp hoàn điểm và hạn mức](../../../backend/modules/cvcheck/src/test/java/com/flowcortex/cvcheck/web/CvCheckControllerTest.java#L133) · [Từ chối nội dung chỉ hoàn điểm](../../../backend/modules/cvcheck/src/test/java/com/flowcortex/cvcheck/web/CvCheckControllerTest.java#L144) · [Gợi ý rỗng hoàn điểm](../../../backend/modules/cvcheck/src/test/java/com/flowcortex/cvcheck/web/CvCheckControllerTest.java#L180) · [Header X-Run-Id và lỗi ghi lịch sử](../../../backend/modules/cvcheck/src/test/java/com/flowcortex/cvcheck/web/CvCheckControllerTest.java#L363).

### CV-UT-02

- **Use case:** UC-CV-02
- **Mục tiêu:** Tách CV cố định xử lý chính xác tiêu đề có dấu tổ hợp, chữ giãn, đánh số, cột bên, CV không tiêu đề và bảo toàn đủ mọi dòng không trống.
- **Điều kiện & dữ liệu:** Các văn bản CV giả lập đa dạng bố cục trong `CvSplitterTest`.
- **Bước:** Chạy trình tách `CvSplitter`.
- **Kết quả mong đợi:** Không làm rơi dòng nội dung nào, nhận diện đúng tiêu đề và cờ `bullet`.
- **Bằng chứng:** [`CvSplitterTest`](../../../backend/modules/cvcheck/src/test/java/com/flowcortex/cvcheck/application/CvSplitterTest.java).

### CV-UT-03

- **Use case:** UC-CV-02
- **Mục tiêu:** Định vị đúng đề xuất theo vị trí UTF-16 (bỏ qua khoảng trắng, Unicode, dấu đầu dòng, chỗ che thông tin liên hệ), phát hiện `hasBlank`, `unsupportedNumbers` và bảo đảm thời gian chạy ở mức giới hạn.
- **Điều kiện & dữ liệu:** Các cặp nội dung CV và câu đề xuất mẫu trong `CvSuggestionLocatorTest`.
- **Bước:** Chạy `CvSuggestionLocator`.
- **Kết quả mong đợi:** Trả đúng tối đa 10 vị trí khớp, gắn cờ chỗ trống và số không có trong CV ban đầu.
- **Bằng chứng:** [`CvSuggestionLocatorTest`](../../../backend/modules/cvcheck/src/test/java/com/flowcortex/cvcheck/application/CvSuggestionLocatorTest.java).

### CV-UT-04

- **Use case:** UC-CV-02
- **Mục tiêu:** Kiểm tra biên kích thước của `CvDocumentContent` (100 mục, 1.000 dòng, 5.000 ký tự/dòng, 200 ký tự/tiêu đề, 60.000 tổng ký tự) và từ chối mã trùng, mã sai định dạng, loại mục lạ hoặc ký tự điều khiển.
- **Điều kiện & dữ liệu:** Các cấu trúc `CvSection` và `CvItem` tại biên hợp lệ và vượt 1 đơn vị.
- **Bước:** Gọi `CvDocumentContent.checked(...)`.
- **Kết quả mong đợi:** Chấp nhận đúng biên và ném `CvCheckProblem` (`cv-document-invalid`) khi vượt hoặc sai cấu trúc.
- **Bằng chứng:** [`CvDocumentContentTest`](../../../backend/modules/cvcheck/src/test/java/com/flowcortex/cvcheck/application/CvDocumentContentTest.java#L49).

### CV-UT-05

- **Use case:** UC-CV-02
- **Mục tiêu:** Kiểm soát công tắc `cvStudio` (chặn mọi thao tác trừ xóa), ngân sách riêng 120 lượt/phút, xung đột `409 cv-document-changed` và từ chối thành viên khác.
- **Điều kiện & dữ liệu:** `CvDocumentService` và `CvDocumentController` với trạng thái bật/tắt cờ và bộ đếm rate limit.
- **Bước:** Chạy `CvDocumentServiceTest` và `CvDocumentControllerTest`.
- **Kết quả mong đợi:** Xóa hoạt động cả khi cờ tắt, vượt 120 lượt/phút bị giới hạn, `revision` cũ trả `409`.
- **Bằng chứng:** [`CvDocumentServiceTest`](../../../backend/modules/cvcheck/src/test/java/com/flowcortex/cvcheck/application/CvDocumentServiceTest.java#L56) · [`CvDocumentControllerTest`](../../../backend/modules/cvcheck/src/test/java/com/flowcortex/cvcheck/web/CvDocumentControllerTest.java).

### CV-UT-06

- **Use case:** UC-CV-02
- **Mục tiêu:** Bảo đảm báo cáo CV chỉ đọc được từ lượt chạy thuộc chính thành viên, ở trạng thái hoàn tất và chưa bị xóa.
- **Điều kiện & dữ liệu:** Các lượt chạy ở nhiều trạng thái khác nhau trong `CvCheckRunRecorderAdapterTest`.
- **Bước:** Gọi truy xuất báo cáo theo `ownerId` và `runId`.
- **Kết quả mong đợi:** Từ chối lượt của người khác, lượt chưa hoàn tất hoặc đã xóa.
- **Bằng chứng:** [`CvCheckRunRecorderAdapterTest`](../../../backend/modules/workflow/src/test/java/com/flowcortex/workflow/application/CvCheckRunRecorderAdapterTest.java).

## Component test

### CV-CT-01

- **Use case:** UC-CV-01
- **Mục tiêu:** Gửi đánh giá CV kèm JD trên `/check-cv` và phân biệt rõ lỗi của JD với lỗi của tệp CV.
- **Điều kiện & dữ liệu:** Trang `CvCheckPage` với đầu vào CV hợp lệ, JD hợp lệ và JD vi phạm.
- **Bước:** Tải/nhập CV và JD rồi gửi biểu mẫu trên `CvCheckPage.test.tsx`.
- **Kết quả mong đợi:** Hiển thị báo cáo kèm đối chiếu JD khi hợp lệ và báo lỗi riêng đúng trường khi JD lỗi.
- **Bằng chứng:** [Đánh giá có JD](../../../frontend/src/features/cvCheck/CvCheckPage.test.tsx#L297) · [Phân biệt lỗi JD](../../../frontend/src/features/cvCheck/CvCheckPage.test.tsx#L395).

## Kiểm thử giao diện

### CV-UI-01

- **Use case:** UC-CV-01
- **Mục tiêu:** PDF xem trước tại `/check-cv` mặc định vừa cả trang theo rộng và cao khung; đổi kích thước khung, phóng to, chọn **Vừa trang**, chuyển trang rồi đổi tệp giữ đúng tỷ lệ và quay về trang đầu.
- **Điều kiện & dữ liệu:** Thành phần `CvPdfPreview` với PDF mẫu nhiều trang.
- **Bước:** Render `CvPdfPreview`, thay đổi kích thước/zoom, chuyển trang và thay tệp mới.
- **Kết quả mong đợi:** Giữ tỷ lệ trang, chỉ cuộn vùng PDF khi chuyển trang và đặt lại trang 1 ở mức vừa trang khi đổi tệp.
- **Bằng chứng:** [`CvPdfPreview.test.tsx`](../../../frontend/src/features/cvCheck/CvPdfPreview.test.tsx).

### CV-UI-02

- **Use case:** UC-CV-01
- **Trạng thái:** Chưa tự động hóa (kiểm tra trình duyệt ở các mốc màn hình 375, 916 và 1440 px).
- **Mục tiêu:** Xác nhận PDF tổng hợp 1 trang và nhiều trang hiển thị trọn trang mặc định, thanh điều khiển nằm dưới vùng cuộn và không gây nhảy chiều cao khi PDF tải xong.
- **Điều kiện & dữ liệu:** PDF tổng hợp 1 trang và nhiều trang mở trên `/check-cv`.
- **Bước:** Kiểm tra hiển thị ở độ rộng 375 px, 916 px và 1440 px.
- **Kết quả mong đợi:** Bố cục ổn định, không giật chiều cao vùng cuộn.

### CV-UI-03

- **Use case:** UC-CV-01
- **Mục tiêu:** Mở PDF 12 trang chỉ dựng tối đa 8 trang đầu, thanh thông tin vẫn báo đủ 12 trang và có ghi chú dưới trang cuối.
- **Điều kiện & dữ liệu:** PDF giả lập 12 trang trong `CvPdfPreview.test.tsx`.
- **Bước:** Render `CvPdfPreview` với tệp 12 trang.
- **Kết quả mong đợi:** Chỉ render 8 trang đầu, hiển thị tổng số 12 trang kèm ghi chú giới hạn.
- **Bằng chứng:** [`CvPdfPreview.test.tsx`](../../../frontend/src/features/cvCheck/CvPdfPreview.test.tsx).

### CV-UI-04

- **Use case:** UC-CV-01
- **Mục tiêu:** Tại `/runs/:runId`, mở thẻ việc làm không tự gọi API tìm việc và bấm đúp **Tìm việc phù hợp** chỉ gửi đúng một yêu cầu.
- **Điều kiện & dữ liệu:** Báo cáo đã lưu trên `CvCheckHistoryView`.
- **Bước:** Mở thẻ việc làm rồi bấm đúp nút tìm việc.
- **Kết quả mong đợi:** 0 yêu cầu khi mở thẻ; đúng 1 yêu cầu khi bấm đúp.
- **Bằng chứng:** [`CvCheckHistoryView.test.tsx`](../../../frontend/src/features/cvCheck/CvCheckHistoryView.test.tsx).

### CV-UI-05

- **Use case:** UC-CV-01
- **Mục tiêu:** Lượt kiểm tra thất bại với mã `unavailable`, `busy` hoặc `blocked` hiển thị thông báo theo ngôn ngữ giao diện, không lộ mã lỗi kỹ thuật và không khẳng định đã hoàn điểm.
- **Điều kiện & dữ liệu:** Lượt chạy lịch sử lỗi với 3 mã lỗi trên `CvCheckHistoryView`.
- **Bước:** Render từng trạng thái lỗi.
- **Kết quả mong đợi:** Thông báo thân thiện đúng ngôn ngữ, không chứa mã lỗi thô và không hứa hẹn hoàn điểm.
- **Bằng chứng:** [`CvCheckHistoryView.test.tsx`](../../../frontend/src/features/cvCheck/CvCheckHistoryView.test.tsx).

### CV-UI-06

- **Use case:** UC-CV-01
- **Mục tiêu:** Chỉ gửi yêu cầu dịch báo cáo khi ngôn ngữ báo cáo khác ngôn ngữ giao diện (kể cả khi báo cáo tiếng Anh có nhắc tên riêng tiếng Việt).
- **Điều kiện & dữ liệu:** Báo cáo tiếng Anh chứa tên riêng tiếng Việt và báo cáo tiếng Việt trên `CvCheckHistoryView`.
- **Bước:** Mở lần lượt hai báo cáo ở từng ngôn ngữ giao diện.
- **Kết quả mong đợi:** Chỉ gọi dịch khi ngôn ngữ báo cáo thực sự khác ngôn ngữ giao diện.
- **Bằng chứng:** [`CvCheckHistoryView.test.tsx`](../../../frontend/src/features/cvCheck/CvCheckHistoryView.test.tsx).

## Integration test

### CV-IT-01

- **Use case:** UC-CV-01 (đề xuất v4)
- **Trạng thái:** Chưa tự động hóa.
- **Mục tiêu:** Nộp PDF có lớp văn bản và JD hợp lệ (dữ liệu tổng hợp), xác nhận trích xuất đủ dữ liệu và chuyển sang đánh giá.
- **Điều kiện & dữ liệu:** PDF tổng hợp có lớp văn bản và JD hợp lệ.
- **Bước:** Gửi đánh giá qua luồng v4 đầy đủ.
- **Kết quả mong đợi:** Trích xuất đầy đủ văn bản và hoàn tất báo cáo đánh giá.

### CV-IT-02

- **Use case:** UC-CV-01 (đề xuất v4)
- **Trạng thái:** Chưa tự động hóa.
- **Mục tiêu:** Nộp PDF scan hợp lệ đi qua nhánh fallback theo cấu hình, trả dữ liệu trích xuất hoặc thông báo lỗi hiển thị được nếu xử lý thất bại.
- **Điều kiện & dữ liệu:** PDF dạng ảnh scan tổng hợp.
- **Bước:** Gửi qua luồng v4 với nhánh OCR/fallback.
- **Kết quả mong đợi:** Trích xuất được văn bản hoặc báo lỗi rõ ràng.

### CV-IT-03

- **Use case:** UC-CV-01 (đề xuất v4)
- **Trạng thái:** Chưa tự động hóa.
- **Mục tiêu:** Xác minh payload tại mỗi lời gọi ra nhà cung cấp ngoài đã che đúng dữ liệu cá nhân theo ranh giới trong [thiết kế](design.md).
- **Điều kiện & dữ liệu:** CV chứa thông tin cá nhân giả lập (PII).
- **Bước:** Quan sát payload gửi ra dịch vụ ngoài khi chạy đánh giá.
- **Kết quả mong đợi:** Mọi trường cần bảo vệ đã được che trước khi rời hệ thống.

### CV-IT-04

- **Use case:** UC-CV-02
- **Mục tiêu:** Mở song song, lưu song song (kiểm tra khóa lạc quan `revision`), quy tắc mốc 5 phút lưu phiên bản, giữ tối đa 20 phiên bản (bản mở đầu + 19 bản gần nhất), khôi phục phiên bản và xóa sạch dữ liệu.
- **Điều kiện & dữ liệu:** PostgreSQL thật qua `CvDocumentServiceIT` với dữ liệu CV giả lập.
- **Bước:** Chạy các kịch bản đồng thời, chuỗi lưu theo thời gian, khôi phục và xóa.
- **Kết quả mong đợi:** Không tạo trùng bản CV khi mở song song, lưu song song phát hiện xung đột `409`, giới hạn 20 phiên bản và xóa sạch không để lại phiên bản mồ côi.
- **Bằng chứng:** [`CvDocumentServiceIT`](../../../backend/boot/app/src/test/java/com/flowcortex/app/cvcheck/CvDocumentServiceIT.java).

### CV-IT-05

- **Use case:** UC-CV-02
- **Mục tiêu:** Xác minh toàn bộ đường chính CV Studio qua HTTP (mở 201/200, đọc, lưu, phiên bản, khôi phục, xóa) mà không làm thay đổi số dư credit hay hạn mức Check CV.
- **Điều kiện & dữ liệu:** Ứng dụng Spring Boot đầy đủ trong `CvDocumentEndpointsIT`.
- **Bước:** Gọi chuỗi HTTP trên `/api/v1/cv-check/documents`.
- **Kết quả mong đợi:** Mọi thao tác trả mã HTTP chính xác, credit và hạn mức ngày giữ nguyên.
- **Bằng chứng:** [`CvDocumentEndpointsIT`](../../../backend/boot/app/src/test/java/com/flowcortex/app/cvcheck/CvDocumentEndpointsIT.java).

## Nghiệm thu thủ công

### CV-AC-01

- **Use case:** UC-CV-01 (đề xuất v4)
- **Trạng thái:** Chưa tự động hóa.
- **Mục tiêu:** Khi tạo đề xuất chỉnh sửa theo thiết kế v4, lượt chạy dừng để người dùng xem và quyết định trước khi tiếp tục qua bước duyệt.
- **Điều kiện & dữ liệu:** Môi trường bật nhánh duyệt đề xuất v4 và CV tổng hợp.
- **Bước:** Chạy luồng tạo đề xuất và xác nhận điểm dừng duyệt.
- **Kết quả mong đợi:** Lượt chạy tạm dừng chờ duyệt và chỉ tiếp tục sau khi người dùng xác nhận.

### CV-AC-02

- **Use case:** UC-CV-01 (đề xuất v4)
- **Trạng thái:** Chưa tự động hóa.
- **Mục tiêu:** Chạy hai lần với công tắc gợi ý việc làm bật và tắt để xác nhận nhánh bật truy hồi kết quả phù hợp và nhánh tắt bỏ qua bước truy hồi.
- **Điều kiện & dữ liệu:** CV tổng hợp và kho việc làm có dữ liệu thử nghiệm.
- **Bước:** Chạy đánh giá với cấu hình bật rồi tắt gợi ý việc làm.
- **Kết quả mong đợi:** Nhánh bật trả danh sách việc làm phù hợp; nhánh tắt không gọi truy hồi.
