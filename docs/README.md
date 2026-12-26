# Tài liệu Flow-Cortex

Xem [Phân tích hệ thống](SYSTEM-ANALYSIS.md) để hiểu tác nhân và phạm vi, [Kiến trúc](ARCHITECTURE.md) để theo dõi cách các thành phần phối hợp, [ERD](ERD.md) để tra cứu dữ liệu và [ADR](ADR.md) để đọc lý do của các quyết định thiết kế. Hợp đồng HTTP nằm trong [OpenAPI](openapi.yaml). Xem [Kiểm thử](TESTING.md) để chạy test và lấy bằng chứng cho báo cáo.

## Hai lộ trình đọc

- **Phát triển và tích hợp** — [Bắt đầu](development/README.md) → [Kiến trúc](ARCHITECTURE.md) → [HTTP và thông điệp](api/README.md) → [Kiểm thử](TESTING.md).
- **Báo cáo kỹ thuật** — [Yêu cầu và tác nhân](SYSTEM-ANALYSIS.md) → [Thiết kế](ARCHITECTURE.md) → [Dữ liệu](ERD.md) → đặc tả bên dưới → [Ma trận kiểm thử](testing/traceability-matrix.md).

## Đặc tả nghiệp vụ

- [Tài khoản và xác thực](features/accounts/README.md) — có mã triển khai và test. Đặc tả gồm luồng người dùng và admin.
- [Giao diện đăng nhập theo mùa](features/auth-seasonal-look/README.md) — quản trị viên bật ngay hoặc hẹn giờ giao diện Giáng sinh, Tết cho các trang công khai dùng chung khung đăng nhập; hết giờ trang tự về Mặc định.
- [Thanh toán, thông báo, tích hợp và tài liệu](features/account-system/README.md) — điều hướng, dữ liệu hiện có và kiểm thử giao diện thành viên.
- [Tạo video quảng cáo](features/ad-video/README.md) — có định nghĩa workflow và test tích hợp.
- [Dịch video tiếng Trung](features/video-translation/README.md) — có các bước dịch và lồng tiếng trong mã nguồn. Phạm vi ghép bước và cấu hình chạy được ghi trong đặc tả.
- [Video theo kịch bản cảnh](features/composed-video/README.md) — cổng backend biến kịch bản đã duyệt thành một lượt chạy có giá biết trước và một video dọc, sau công tắc mặc định tắt. Thành viên soạn, xem giá và chạy trên thẻ kịch bản trong trò chuyện.
- [Trình soạn quy trình](features/workflow-builder/README.md) — đã có danh sách, canvas, kiểm tra sẵn sàng, xuất bản và hủy xuất bản. Xem đặc tả để phân biệt phần biểu mẫu theo schema còn dự kiến.
- [Check CV](features/check-cv/README.md) — API đánh giá và chỉnh sửa tài liệu đã có trong snapshot. Compose mặc định bật `FLOWCORTEX_CV_CHECK_ENABLED`. Xem điều kiện và giới hạn của từng luồng trong đặc tả.
- [Lưu và sao chép workflow](features/workflow-bookmark-fork/README.md) — đã gắn vào giao diện: nút lưu trên thẻ, danh sách và đầu trang chi tiết workflow, bộ lọc Đã lưu, nút Sao chép (`ForkButton`) và liên kết "Forked from" trong vùng đầu trang.
- [Chia sẻ, đánh giá và chuyển workflow](features/workflow-sharing-reviews/README.md) — hộp thoại chia sẻ và trang `/w/{khóa}`, báo cáo workflow, đánh giá có ảnh, xuất và nhập tệp workflow trong trang quản trị.
- [Ảnh bìa và kết quả mẫu của quy trình](features/workflow-showcase/README.md) — chủ sở hữu chọn ảnh bìa từ Kho và ghim một lần chạy đã hoàn thành; cả hai hiện trên thẻ và trang chi tiết.
- [Kho dữ liệu của quy trình](features/workflow-data-store/README.md) — chủ quy trình xem và sửa các mục ở trang chi tiết; bước đọc bằng `{data:KHÓA}` và ghi bằng `data_store.set`; người khác chỉ đọc được mục đã bật.
- [Thùng rác của thành viên](features/member-trash/README.md) — `/trash`: khôi phục hoặc xóa vĩnh viễn quy trình và tài sản đã xóa, khi cờ `trash` bật.
- [Phiên bản workflow](features/workflow-versions/README.md) — bảng phiên bản (`VersionsPanel`: xem, lưu, khôi phục, sửa nóng, so sánh, đặt bản phát hành, ghim) đã gắn vào trang chi tiết workflow trong vùng sau biểu mẫu bắt đầu (`VersionsSlot`).
- [Lượt chạy và phê duyệt](features/run-history/README.md) — tại `/runs`, thành viên xem kết quả, lọc, gắn sao, đổi tên, xóa lượt đã kết thúc và xuất CSV. Tab **Cần duyệt** lọc theo `waiting_approval` và làm mới số lượt chờ mỗi 15 giây khi có lượt chờ, mỗi 60 giây khi chưa có lượt chờ hoặc số đếm. Tỉ lệ thành công là `completed / runs` từ cùng phản hồi `GET /api/v1/runs/usage-summary`. Cả hai số tính cả lượt đã xóa mềm trong khoảng thời gian đã chọn. [Kiểm thử nhịp làm mới](../frontend/src/features/runHistory/RunHistoryPage.test.tsx#L201) · [Kiểm thử tỉ lệ thành công](../frontend/src/features/runHistory/RunHistoryPage.test.tsx#L178) · [Kiểm thử menu bằng bàn phím](../frontend/src/features/runHistory/RunHistoryPage.test.tsx#L396) · [Kiểm thử lượt đã xóa](../backend/boot/app/src/test/java/com/flowcortex/app/workflow/RunHistoryEndpointsIT.java#L287).
- [Lịch chạy workflow](features/workflow-schedules/README.md) — tab **Lịch chạy** mở `/runs/schedules` khi cờ `schedules` bật. Bảng đặt lịch của từng workflow (`SchedulePanel`: hằng ngày, hằng tuần, hằng tháng, tạm dừng, chạy ngay, lịch sử) nằm trong trang chi tiết workflow, sau biểu mẫu bắt đầu (`ScheduleSlot`).
- [Chạy hàng loạt](features/batch-runs/README.md) — đã gắn vào giao diện: danh sách có bộ lọc workflow và trạng thái, trang chi tiết đọc lại mỗi 5 giây, tạm dừng, hủy và chạy lại dòng thất bại một lần. Hộp thoại bắt đầu chạy hàng loạt (`BatchStartDialog`: dán dòng hoặc tải tệp, tối đa 500 dòng, 1 đến 10 lượt chạy cùng lúc, 5 lượt chưa xong) đã gắn vào trang chi tiết workflow trong vùng sau biểu mẫu bắt đầu (`BatchSlot`).
- [Biểu mẫu đầu vào của workflow](features/workflow-input-form/README.md) — chủ workflow khai báo tối đa 30 trường; trang chạy, chạy hàng loạt, lịch và thẻ trò chuyện dùng chung một phép kiểm tra; bước đọc một trường bằng `{input:khóa}`.
- [Thử lại và chạy tiếp lượt chạy](features/run-resume/README.md) — bước lỗi có Thử lại, Đặt lại và Thực thi; lượt chạy đã kết thúc có Thử lại lượt chạy từ một bước. Backend kiểm tra số dư tín dụng trước khi thử lại hoặc thực thi một bước, và mỗi từ chối 404 hoặc 409 mang một `code` máy đọc được.
- [Lược đồ tham số của bước workflow](features/workflow-step-params/README.md) — `GET /api/v1/step-types` công bố tham số, model, tier và bảng giá của từng loại bước (55 loại, loại nào cũng có lược đồ khai báo); backend kiểm tra tham số và ghim model hoặc tier khi lưu bước, khóa loại của bước đã lưu, và admin đặt tier cho dòng model. `llm.text` đã định tuyến theo ghim; các loại bước cũ vẫn giữ nguyên.
- [Bước văn bản, đọc tài liệu và xuất tệp](features/workflow-document-steps/README.md) — chữ cố định, kiểm tra văn bản, lưu mẫu, đọc PDF, DOCX, XLSX tải lên và xuất XLSX, DOCX, PDF, CSV. Tám loại bước đều miễn phí và chạy trong backend.
- [Tính toán trên bảng và vẽ biểu đồ](features/workflow-table-steps/README.md) — lọc, cột tính toán, nhóm, sắp xếp; biểu đồ cột, đường, tròn ở trang lượt chạy, kèm bảng số liệu.
- [Gửi kết quả quy trình qua Telegram, email và Slack](features/workflow-delivery/README.md) — tin luôn tới chính người chạy, mỗi lần thử gửi nhiều nhất một lần, mỗi kênh một cờ mặc định tắt.
- [Bước sinh văn bản `llm.text` và định tuyến ghim](features/llm-text/README.md) — bước `llm.text` chạy inline trên `Pool.PROVIDER` ở chế độ `text` hoặc `json`, định tuyến xác định qua `ModelCatalog` (`model` > `tier` > mặc định) và tính phí kết hợp (kiểm tra số dư theo `TextPrices` trước khi chạy, trừ credit theo token thực tế trong giao dịch hoàn tất bước).
- [Mô hình chat và sổ sử dụng](features/chat-models/README.md) — quản trị viên chọn và xếp thứ tự mô hình cho chat của thành viên; mỗi lượt chat ghi mô hình, token, chi phí và kết cục vào `chat_turn_usage`, xem và xuất ở trang mức dùng.
- [Nạp credit bằng VietQR mô phỏng](features/credit-topup/README.md) — không có ngân hàng và không có tiền: ba gói nạp, đơn có mã VietQR, thông báo ngân hàng giả lập và cộng credit đúng một lần. Chỉ bật được với profile `dev`, mặc định tắt. Khi VietQR tắt, có thể bật luồng dự phòng qua cổng thanh toán thử.
- [Bảng giá gói tháng](features/plan-catalogue/README.md) — bốn gói tháng với giá niêm yết và giá khuyến mãi, trang `/billing/plans`, nút «Nâng cấp», dải khuyến mãi, mua và nâng cấp gói bằng chuyển khoản mô phỏng. Chưa gia hạn được; chỉ hiện ở nơi có màn hình nạp credit.

## Quản trị và các dịch vụ liên quan

Các nhóm dưới đây có dấu vết triển khai trong [frontend](../frontend/src/features), [admin](../admin/src/features) hoặc [backend](../backend/modules). Xác nhận phạm vi phát hành từ môi trường đích trước khi dùng danh mục này làm danh sách chức năng đang mở cho người dùng. Tạo trang theo [quy ước đóng góp](../AGENTS.md) khi có nội dung cần duy trì.

- [Quyền và kiểm toán](features/access-management/README.md) — người dùng, vai trò và quyền quản trị.
- [Quản lý workflow](features/workflow-builder/README.md) — tạo, sửa, chia sẻ workflow và lịch sử chạy.
- [Bảng điều khiển vận hành](features/workflow-operations/README.md) — thống kê lượt chạy và các mục cần xử lý trong admin.
- [Dữ liệu, tài nguyên và trò chuyện AI](features/data-assets-ai/README.md) — Kho, Thực thể và không gian Trò chuyện.
- `billing` — credit, thanh toán và cấu hình thanh toán. [Sổ credit và điều chỉnh credit](features/credits/README.md) — thành viên xem mọi khoản cộng, trừ; quản trị viên cộng hoặc trừ credit kèm lý do. [Nạp credit](features/credit-topup/README.md) — chọn gói, thanh toán tại cổng thử và xem kết quả.
- [Trò chuyện](features/member-chat/README.md) — sửa tin đã gửi, hàng đợi tin, nháp, đánh giá câu trả lời và nhật ký hội thoại có kiểm soát cho quản trị viên.
- [Cộng đồng](features/community/README.md) — trang hồ sơ công khai `/u/{tên}`, theo dõi, chặn, quyền riêng tư và bảng tin `/community`, sau cờ `community` (mặc định tắt).
- [Thông báo](features/communications/README.md) — thông báo.
- [Làm quen hệ thống](features/onboarding/README.md) — hướng dẫn người dùng mới.
- [Hỗ trợ](features/support/README.md) — quyền đọc bài hướng dẫn và bố cục chi tiết yêu cầu phía quản trị.
- [Quản trị nội dung](features/content-management/README.md) — quản trị nội dung. Trong thư viện và hộp chọn media, nút **Tải tệp lên** mở hộp chọn tệp và là điểm dừng Tab duy nhất của thao tác tải lên. [Kiểm thử bàn phím](../admin/src/features/content/MediaBrowser.test.tsx#L35)
- [Công tắc tính năng](features/platform-settings/README.md)
- [Kết nối dịch vụ ngoài](features/integrations/README.md)
- [Rà soát thanh toán](features/payment-management/README.md)
- [Theo dõi tác vụ media](features/media-jobs/README.md)
- [Danh mục và thẻ xu hướng](features/trend/README.md)
- [Khám phá quy trình](features/marketplace/README.md)
