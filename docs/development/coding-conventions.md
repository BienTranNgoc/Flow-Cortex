# Quy ước làm việc

- Đọc [quy ước repo](../../AGENTS.md) và [quy ước tài liệu](../AGENTS.md). Tạo nhánh từ origin/development. PR tính năng nhắm development và có tiêu đề Conventional Commits.
- Tìm cách làm sẵn có trong cùng module. Dùng API công khai khi gọi sang module khác. Kiểm tra dữ liệu đi qua biên tin cậy trước khi dùng. Giữ chú thích cho lý do khó suy ra và hợp đồng cổng công khai.
- Dùng package chung cho client, giao diện và bản dịch. Checkout độc lập phải build được. Tránh tham chiếu sang repo bên cạnh và tránh sửa tay tệp sinh tự động.
- Với [Flyway](../../scripts/check-migration-version.sh), chọn phiên bản lớn hơn mốc cao nhất trên origin/development và kiểm tra lại trước merge. Với HTTP, xem [quy trình snapshot](../api/README.md).
- Ghi thay đổi hành vi vào đặc tả, liên kết test, cập nhật sơ đồ và [ADR](../ADR.md) nếu có quyết định lâu dài. Không đưa khóa hay dữ liệu người dùng vào ví dụ.
