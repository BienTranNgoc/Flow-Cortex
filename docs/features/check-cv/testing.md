# Kiểm thử Check CV

## Xem trước PDF tại `/check-cv`

- **CV-UI-01 · Tự động.** PDF mặc định vừa cả trang theo rộng và cao của khung. Đổi kích thước khung, phóng to, chọn **Vừa trang**, chuyển trang rồi đổi tệp. Kỳ vọng giữ tỷ lệ trang, chỉ cuộn vùng PDF khi chuyển trang và trở về trang đầu ở mức vừa trang khi đổi tệp. [Kiểm thử CvPdfPreview](../../../frontend/src/features/cvCheck/CvPdfPreview.test.tsx)
- **CV-UI-02 · Trình duyệt.** Thử PDF tổng hợp một trang và nhiều trang ở 375, 916 và 1440 px. Kỳ vọng PDF hiển thị trọn trang ở mức mặc định, thanh điều khiển nằm dưới vùng cuộn và không làm đổi chiều cao vùng này khi PDF tải xong.
- **CV-UI-03 · Tự động.** Mở PDF 12 trang. Kỳ vọng chỉ dựng 8 trang đầu, thanh thông tin vẫn ghi 12 trang và có ghi chú dưới trang cuối. [Kiểm thử CvPdfPreview](../../../frontend/src/features/cvCheck/CvPdfPreview.test.tsx)

## Báo cáo đã lưu tại `/runs/:runId`

- **CV-UI-04 · Tự động.** Mở thẻ việc làm rồi bấm đúp **Tìm việc phù hợp**. Kỳ vọng mở thẻ không gửi yêu cầu tính điểm và bấm đúp chỉ gửi một yêu cầu. [Kiểm thử CvCheckHistoryView](../../../frontend/src/features/cvCheck/CvCheckHistoryView.test.tsx)
- **CV-UI-05 · Tự động.** Mở lượt kiểm tra thất bại với mã `unavailable`, `busy` hoặc `blocked`. Kỳ vọng hiện thông báo theo ngôn ngữ giao diện, không hiện mã lỗi và không khẳng định đã hoàn điểm. [Kiểm thử CvCheckHistoryView](../../../frontend/src/features/cvCheck/CvCheckHistoryView.test.tsx)
- **CV-UI-06 · Tự động.** Mở báo cáo tiếng Anh có nhắc tên riêng tiếng Việt và báo cáo tiếng Việt. Kỳ vọng chỉ gửi yêu cầu dịch khi ngôn ngữ báo cáo khác ngôn ngữ giao diện. [Kiểm thử CvCheckHistoryView](../../../frontend/src/features/cvCheck/CvCheckHistoryView.test.tsx)

## UC-CV-01

Các ca dưới đây đang ở trạng thái **Chưa tự động hóa**. Khi triển khai, gắn liên kết tới assertion tương ứng và dùng mẫu CV tổng hợp trong fixture.

- **CV-IT-01 · Integration.** Nộp PDF có lớp văn bản và JD hợp lệ. Kỳ vọng trích xuất đủ dữ liệu và chuyển sang đánh giá.
- **CV-IT-02 · Integration.** Nộp PDF scan với nội dung hợp lệ. Kỳ vọng đi qua nhánh fallback theo cấu hình và trả dữ liệu trích xuất hoặc lỗi có thể hiển thị nếu xử lý thất bại.
- **CV-IT-03 · Integration.** Đưa dữ liệu cá nhân giả lập vào CV. Quan sát payload tại mỗi lời gọi ngoài và xác nhận các trường cần bảo vệ đã được che theo ranh giới được chốt trong [thiết kế](design.md).
- **CV-AC-01 · Nghiệm thu.** Tạo đề xuất chỉnh sửa. Kỳ vọng lần chạy dừng để người dùng xem và quyết định trước khi tiếp tục qua bước duyệt.
- **CV-AC-02 · Nghiệm thu.** Chạy hai lần với gợi ý việc làm bật và tắt. Kỳ vọng nhánh bật truy hồi và hiển thị kết quả phù hợp, nhánh tắt bỏ qua truy hồi.

Kết quả chất lượng NLP được quản lý trong [đánh giá mô hình](ml/evaluation.md).
