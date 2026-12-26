# Thêm một tính năng xuyên các tầng

Ví dụ cần thêm bộ lọc cho [lịch sử chạy](../features/run-history/README.md).

1. Xác định ai được thấy dữ liệu và cách xử lý bộ lọc sai. Kiểm tra [ca giới hạn theo người gọi](../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/RunHistoryEndpointsIT.java#L76) và [lỗi tham số](../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/RunHistoryEndpointsIT.java#L126).
2. Tra GET /api/v1/runs trong [snapshot](../openapi.yaml). Lần từ controller tới truy vấn. Giữ điều kiện quyền và quy ước phân trang. Chỉ thêm migration khi cần đổi schema.
3. Cập nhật test trước khi thay đổi quy tắc. Sau khi thay HTTP, kiểm tra diff snapshot và sinh lại client. Nếu có bước worker mới, cập nhật [contract](../api/contracts.md) và chạy test cả hai đầu.
4. Đồng bộ URL và trạng thái giao diện, thử trường hợp tải lỗi, không có dữ liệu và đổi bộ lọc. Đối chiếu [ca ngày theo múi giờ](../../frontend/src/features/runHistory/RunHistoryPage.test.tsx#L93).
5. Cập nhật liên kết trong [ma trận](../testing/traceability-matrix.md), chạy `python scripts/check_docs.py` từ gốc repo và ghi các suite đã chạy, bỏ qua hoặc còn thiếu trong PR.
