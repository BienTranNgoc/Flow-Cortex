# Bản đồ mã nguồn

| Cần tìm | Điểm vào | Lần tiếp đến |
|---|---|---|
| Màn hình thành viên hoặc quản trị | [frontend](../../frontend/src/features), [admin](../../admin/src/features) | Route, component, hook và test cùng tính năng |
| Thành phần chung | [packages](../../packages) | api-client cho kiểu sinh từ OpenAPI, ui-kit cho giao diện, i18n cho ngôn ngữ |
| Đường HTTP | [OpenAPI](../openapi.yaml) | Controller → dịch vụ → repository hoặc cổng [module](../../backend/modules) |
| Khởi động và kiểm thử tích hợp | [boot/app](../../backend/boot/app/src) | Cấu hình, migration, test liên module |
| Xử lý bất đồng bộ | [contracts](../../contracts), [worker](../../worker/src/flowcortex_worker) | Schema, handler, [test](../../worker/tests) và thông điệp trả về |
| Hạ tầng | [infra](../../infra), [observability](../../observability) | [Compose](../../docker-compose.yml), [CI](../../.github/workflows/ci.yml) và [sự cố](../../LOCAL_SETUP.md) |

Ví dụ khi tỉ lệ thành công khác số dòng đang xem, tìm usage-summary trong snapshot, kiểm tra phạm vi thời gian của API rồi đối chiếu [test hiển thị](../../frontend/src/features/runHistory/RunHistoryPage.test.tsx#L178). Tổng hợp và danh sách phân trang có thể có phạm vi khác nhau.
