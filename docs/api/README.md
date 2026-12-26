# Tra cứu API

[OpenAPI](../openapi.yaml) mô tả HTTP. Xem [phiên](authentication.md), [lỗi](error-handling.md), [hợp đồng dữ liệu](contracts.md) và [sự kiện](events.md) khi tích hợp. Dùng operationId để tìm hàm tương ứng trong client.

## Đọc một trang lịch sử

Gọi `GET /api/v1/runs?page=0&size=20&favorite=true` với phiên của thành viên. [RunHistoryController](../../backend/modules/workflow/src/main/java/com/flowcortex/workflow/web/RunHistoryController.java#L55) đánh số trang từ 0, mặc định 20 dòng, cho phép 1 đến 100 dòng mỗi trang. Có thể lọc theo status, workflowId, from, to và favorite. Phạm vi do tài khoản hiện tại quyết định. Khi đổi bộ lọc hãy quay về trang đầu. Kiểm tra quy ước phân trang theo từng controller trước khi áp dụng cho endpoint khác.

## Tái tạo snapshot khi thay đổi HTTP

1. Chuẩn bị JDK và Docker theo [hướng dẫn test](../TESTING.md). Từ backend chạy `./gradlew :boot:app:test --tests '*OpenApiSnapshotTest' --rerun-tasks` hoặc dùng gradlew.bat trên Windows.
2. [OpenApiSnapshotTest](../../backend/boot/app/src/test/java/com/flowcortex/app/openapi/OpenApiSnapshotTest.java#L241) đọc /v3/api-docs.yaml từ ứng dụng thử và ghi vào đường dẫn được Gradle cấp. [Ca kiểm tra operationId](../../backend/boot/app/src/test/java/com/flowcortex/app/openapi/OpenApiSnapshotTest.java) phát hiện hậu tố tự sinh khi tên trùng.
3. Từ gốc repo chạy `git diff -- docs/openapi.yaml`. So sánh đường dẫn, operationId, mã phản hồi, kiểu, trường bắt buộc và khả năng nhận null với client hiện dùng. Nếu có thay đổi ngoài dự kiến, sửa nơi khai báo rồi sinh lại.
4. Sau khi cài workspace theo TESTING, chạy `npm run gen:api -w @flow-cortex/api-client` và các test bị ảnh hưởng. [Cấu hình sinh client](../../packages/api-client/orval.config.ts) là điểm kiểm tra khi sai tên hàm hoặc đường dẫn.
