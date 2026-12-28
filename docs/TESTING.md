# Kiểm thử Flow-Cortex

## Chạy test

- **Frontend và admin**, từ gốc repo với Node.js 22. Chạy `npm ci --ignore-scripts`, `npm run gen:api -w @flow-cortex/api-client`, sau đó `npm run test --workspaces --if-present`. [CI frontend](../.github/workflows/frontend-ci.yml)
- **Backend**, từ `backend/` với JDK 25 và Docker cho các ca dùng Testcontainers. Chạy `./gradlew --no-daemon build` hoặc `.\gradlew.bat --no-daemon build` trên Windows. Kiểm tra diff của snapshot OpenAPI nếu bộ test sinh lại tệp này. [CI backend](../.github/workflows/backend-ci.yml)
- **Worker**, từ `worker/` với Python 3.12 và uv. Chạy `uv sync --locked --no-build --extra overlay`, sau đó `uv run --frozen --no-build --extra overlay pytest -rs`. Xem CI để biết các suite chạy trong image chuyên dụng và fixture tương ứng. [CI worker](../.github/workflows/worker-ci.yml)
- **Hợp đồng và smoke test** chạy qua [CI contracts](../.github/workflows/contracts-ci.yml) và [Compose smoke](../.github/workflows/compose-smoke.yml). Xem [thiết lập cục bộ](../LOCAL_SETUP.md) khi cần dịch vụ thật.
- **Bộ E2E / API / tải cục bộ (local-only, không chạy trong CI):** nằm tại [local-e2e](../local-e2e/README.md) (Playwright UI/E2E, Postman/Newman, Grafana k6); yêu cầu cấu hình thông tin đăng nhập qua biến môi trường.

## Chọn tầng kiểm thử backend

Chọn tầng nhẹ nhất có thể quan sát hành vi cần kiểm chứng. Ví dụ, kiểm tra JSON lỗi và kiểm tra quyền truy cập trên cùng một endpoint có thể cần hai tầng khác nhau.

| Hành vi | Cách kiểm tra |
|---|---|
| Quy tắc nghiệp vụ, validator, mapper | JUnit thuần, ưu tiên khởi tạo trực tiếp |
| Routing, validation, JSON, mã HTTP | [MockMvc standaloneSetup](../backend/modules/billing/src/test/java/com/flowcortex/billing/catalog/CatalogueControllerWebTest.java), gắn advice khi kiểm tra ánh xạ lỗi |
| Phân quyền, filter, interceptor | `@WebMvcTest` với cấu hình liên quan hoặc `@SpringBootTest` khi cần cả chuỗi xử lý |
| Truy vấn, migration, khóa dữ liệu | `@DataJpaTest` với PostgreSQL và các migration liên quan (ví dụ [AbstractWorkflowDataJpaIT](../backend/modules/workflow/src/test/java/com/flowcortex/workflow/application/AbstractWorkflowDataJpaIT.java) dùng chung một container static mỗi JVM) |
| Luồng xuyên mô-đun, giao dịch, hàng đợi | `@SpringBootTest` với [AbstractPostgresBootTest](../backend/boot/app/src/test/java/com/flowcortex/AbstractPostgresBootTest.java) hoặc lớp nền của tính năng |

Tái sử dụng Spring context và container trong cùng JVM khi cấu hình tương đương. Dùng dữ liệu riêng cho từng ca, dọn trạng thái dùng chung và kiểm tra cả tác vụ nền nằm ngoài phạm vi rollback. Dùng `@DirtiesContext` khi cần context mới hoặc không thể cô lập bằng cách dọn có chọn lọc. Khi thay đổi cách cô lập, chạy riêng, chạy cùng bộ test và đổi thứ tự chạy.

## Báo cáo JaCoCo tổng hợp và xác minh dữ liệu

- Gộp nhanh từ dữ liệu `.exec` và manifest hiện có (chỉ biên dịch classes, không chạy lại test):
  `.\backend\gradlew.bat -p backend :jacocoAggregatedReport` (hoặc `./backend/gradlew -p backend :jacocoAggregatedReport` trên Linux/macOS).
- Chạy đầy đủ mọi suite backend (gồm `:boot:app:multiInstanceTest`, cần Docker) rồi tổng hợp:
  `.\backend\gradlew.bat -p backend :jacocoAggregatedTestReport`.
- Đầu ra đặt tại `backend/build/reports/jacoco/aggregated/` gồm `html/index.html`, `jacocoAggregatedReport.xml` và `summary.md`. Bảng tóm tắt hiển thị coverage riêng của từng project (`standalone`), nguồn dữ liệu xét ngưỡng (`standalone`, `standalone (app merged/local)`, hoặc `combined (own + :boot:app)` cho `:modules:content` và `:modules:trash`), ngưỡng áp dụng và trạng thái từng project.
- Trước khi tạo báo cáo, `:jacocoVerifyManifests` kiểm tra SHA Git, mã nhận diện classes, tính toàn vẹn file `.exec`, đủ suite/shard và trạng thái chạy lọc:
  - `FULL`: đủ dữ liệu khớp phiên bản cho toàn bộ project Java có mã production.
  - `PARTIAL`: còn thiếu suite/project, có file `.exec` thiếu manifest bị bỏ qua hoặc có lượt chạy lọc; cục bộ vẫn sinh bảng kèm danh sách thiếu, không dùng để kết luận đạt ngưỡng toàn bộ.
  - `INVALID`: không có dữ liệu dùng được, file hỏng hoặc lệch SHA/classes; dừng build với lý do cụ thể.
- Trên [CI backend](../.github/workflows/backend-ci.yml), `modules-check` tải lên artifact `backend-module-coverage`, `app-it` và `app-multi-instance-and-openapi` tải lên `backend-jacoco-exec-*`; job `jacoco-verify` tải module vào `backend/build/jacoco-merged-all` và app vào `backend/boot/app/build/jacoco-merged`, rồi chạy `-PjacocoMerged=true -PjacocoRequireFull=true :jacocoAggregatedReport` (chỉ chấp nhận `FULL`, không chạy lại test), đồng thời xuất `backend-jacoco-aggregated` và bảng vào Step Summary.
- Gradle yêu cầu từng project đạt ít nhất 90% LINE. Coverage tổng không bù cho project dưới ngưỡng. Xem [quy tắc kiểm thử backend](../agent-kit/rules/backend-testing.md).

## Quản lý ca kiểm thử

Unit test kiểm tra quy tắc riêng lẻ. Component test kiểm tra biểu mẫu và phản hồi giao diện. Integration test kiểm tra các thành phần phối hợp như API, DB và RabbitMQ. End-to-end kiểm tra hành trình hoàn chỉnh trong môi trường phù hợp. Test thực thi nằm cùng thành phần triển khai. Dùng fixture trong suite tương ứng và dữ liệu giả lập cho thông tin cá nhân.

Ghi ca tiêu biểu trong `features/<slug>/testing.md` hoặc mục **Kiểm thử** của trang tính năng. Mỗi ca có mã, yêu cầu liên quan, mức test, điều kiện và thao tác, kết quả mong đợi và liên kết đến đúng hàm test. Ghi **Chưa tự động hóa** khi chưa xác định được test chứng minh. Nếu QA cần kịch bản thủ công độc lập, đặt trong `acceptance.md` và dẫn từ danh mục theo mã ca.

## Bằng chứng cho báo cáo

Với mỗi đợt chạy, ghi commit, ngày, suite/lệnh, môi trường và phiên bản, số ca đạt/thất bại/bỏ qua, cùng liên kết CI hoặc log còn truy cập được. Dùng kết quả quan sát ở lần chạy này để báo cáo. Assertion trong mã cho biết điều test kiểm tra, còn log cho biết kết quả thực tế.

Chương kiểm thử lấy phương pháp từ trang này, ca tiêu biểu từ trang tính năng và kết quả từ đợt chạy đã chọn. Chỉ số mô hình Check CV nằm trong [đánh giá NLP](features/check-cv/ml/evaluation.md).
