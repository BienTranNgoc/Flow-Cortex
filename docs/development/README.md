# Bắt đầu phát triển

1. Đọc [bản đồ repo](project-structure.md), sau đó chuẩn bị công cụ theo [LOCAL_SETUP](../../LOCAL_SETUP.md). Từ checkout sạch, kiểm tra phiên bản Node 22, JDK 25, Python 3.12, uv và Docker theo [hướng dẫn test](../TESTING.md).
2. Từ gốc repo chạy `npm ci --ignore-scripts` và `npm run gen:api -w @flow-cortex/api-client`. Nếu sinh client thất bại, kiểm tra [snapshot](../openapi.yaml) trước khi mở giao diện.
3. Thử `npm run test -w flow-cortex-frontend -- src/features/runHistory/RunHistoryPage.test.tsx`. Đọc [trang lịch sử](../features/run-history/README.md) và tìm ca đổi nhịp làm mới. Ca này chạy với dữ liệu giả lập, không cần khởi động toàn bộ stack.
4. Dùng [quy ước](coding-conventions.md) và [quy trình thêm tính năng](adding-a-feature.md) trước khi mở PR.
