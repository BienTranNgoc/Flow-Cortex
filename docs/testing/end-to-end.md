# Kiểm thử trên hệ thống cục bộ

Dùng [hướng dẫn local-e2e](../../local-e2e/README.md) để chuẩn bị backend, hai giao diện, tài khoản thử và bí mật qua biến môi trường. Kiểm tra URL đích trước khi chạy. Chỉ dùng dữ liệu giả và project biệt lập.

| Bước | Thao tác từ local-e2e/ | Bằng chứng |
|---|---|---|
| API | Chạy Newman với [collection](../../local-e2e/api/flow-cortex.postman_collection.json) và môi trường local theo mục 4 của hướng dẫn | Tên assertion, mã HTTP và báo cáo đã lọc token |
| UI | Chạy `npm ci`, `npx playwright install chromium`, rồi `npx playwright test tests/ui-smoke.spec.ts` | Kết quả từng màn hình, ảnh hoặc trace khi lỗi |
| Nghiệp vụ | Chạy `npx playwright test tests/business-flows.spec.ts` trên cùng bộ dữ liệu | Đối chiếu thay đổi từ UI với API hoặc trạng thái lưu |
| Tải | Chạy [kịch bản k6](../../local-e2e/perf/load-test.js) theo mục 6, ghi số người dùng ảo, thời lượng, cấu hình và phiên bản | Lưu p95, tỉ lệ lỗi, thông lượng và biểu đồ queue cùng khoảng thời gian |

Nếu smoke không đạt, xử lý [readiness](../../LOCAL_SETUP.md) trước khi đo tải. Không gộp kết quả chạy với cấu hình khác nhau. Job [ui-capture](../../.github/workflows/ui-capture.yml) tạo ảnh đối chiếu, không thay cho kiểm tra hành vi.
