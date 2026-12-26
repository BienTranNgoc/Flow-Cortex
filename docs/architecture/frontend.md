# Ứng dụng thành viên

[main.tsx](../../frontend/src/main.tsx) đăng ký ngôn ngữ hiện tại cho API client. [App.tsx](../../frontend/src/App.tsx) đặt BrowserRouter trong QueryClientProvider. Tra tuyến ở đây rồi lần sang thư mục tính năng, chẳng hạn /runs mở lịch sử chạy. Nội dung dịch nằm trong [locales](../../frontend/src/locales), thành phần dùng chung trong [ui-kit](../../packages/ui-kit), hạ tầng đa ngôn ngữ trong [i18n](../../packages/i18n).

## Từ bộ lọc tới dữ liệu

1. [RunHistoryPage](../../frontend/src/features/runHistory/RunHistoryPage.tsx#L183) chuyển bộ lọc vào useRunHistoryQuery. Trang giữ trạng thái tương tác như dòng đang đổi tên hoặc xóa.
2. [useRunHistory](../../frontend/src/features/runHistory/useRunHistory.ts) dùng nhóm khóa run-history, chuyển tham số cho listRuns và dùng authHeaders, unwrap từ [api-client](../../packages/api-client/src). Dữ liệu danh sách từ máy chủ do TanStack Query quản lý. Khi điều tra kết quả cũ, kiểm tra cả khóa truy vấn và hành vi giữ dữ liệu trang trước.
3. [RunHistoryController](../../backend/modules/workflow/src/main/java/com/flowcortex/workflow/web/RunHistoryController.java#L76) nhận GET /api/v1/runs, áp dụng người dùng hiện tại và chuyển bộ lọc cho history.list. Trang mặc định có 20 dòng. [Kiểm thử trang](../../frontend/src/features/runHistory/RunHistoryPage.test.tsx#L178) kiểm tra chỉ số tổng hợp riêng.

Trang chi tiết đang chạy có [kết nối SSE](../ARCHITECTURE.md#cơ-chế-thực-thi-workflow). Khi danh sách không đổi nhưng trang chi tiết vẫn cập nhật, kiểm tra cơ chế làm mới của từng màn hình trước khi kiểm tra broker.
