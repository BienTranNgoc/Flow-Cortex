# Kiểm thử Flow-Cortex

[Chiến lược](testing/strategy.md) · [Ma trận yêu cầu và test](testing/traceability-matrix.md) · [Kiểm thử xuyên hệ thống](testing/end-to-end.md)

## Chạy test

- **Frontend và admin**, từ gốc repo với Node.js 22. Chạy `npm ci --ignore-scripts`, `npm run gen:api -w @flow-cortex/api-client`, sau đó `npm run test --workspaces --if-present`. [CI frontend](../.github/workflows/frontend-ci.yml)
- **Backend**, từ `backend/` với JDK 25 và Docker cho các ca dùng Testcontainers. Chạy `./gradlew --no-daemon build` hoặc `.\gradlew.bat --no-daemon build` trên Windows. Kiểm tra diff của snapshot OpenAPI nếu bộ test sinh lại tệp này. [CI backend](../.github/workflows/backend-ci.yml)
- **Worker**, từ `worker/` với Python 3.12 và uv. Chạy `uv sync --locked --no-build --extra overlay`, sau đó `uv run --frozen --no-build --extra overlay pytest -rs`. Xem CI để biết các suite chạy trong image chuyên dụng và fixture tương ứng. [CI worker](../.github/workflows/worker-ci.yml)
- **Hợp đồng và smoke test** chạy qua [CI contracts](../.github/workflows/contracts-ci.yml) và [Compose smoke](../.github/workflows/compose-smoke.yml). Xem [thiết lập cục bộ](../LOCAL_SETUP.md) khi cần dịch vụ thật.
- **Bộ E2E / API / tải cục bộ (local-only, không chạy trong CI):** nằm tại [local-e2e](../local-e2e/README.md) (Playwright UI/E2E, Postman/Newman, Grafana k6); yêu cầu cấu hình thông tin đăng nhập qua biến môi trường.

## Quản lý ca kiểm thử

Unit test kiểm tra quy tắc riêng lẻ. Component test kiểm tra biểu mẫu và phản hồi giao diện. Integration test kiểm tra các thành phần phối hợp như API, DB và RabbitMQ. End-to-end kiểm tra hành trình hoàn chỉnh trong môi trường phù hợp. Test thực thi nằm cùng thành phần triển khai. Dùng fixture trong suite tương ứng và dữ liệu giả lập cho thông tin cá nhân.

Ghi ca tiêu biểu trong `features/<slug>/testing.md` và dẫn từ mục **Kiểm thử** của trang tính năng. Mỗi ca có mã, yêu cầu liên quan, mức test, điều kiện và thao tác, kết quả mong đợi và liên kết đến đúng hàm test. Ghi **Chưa tự động hóa** khi chưa xác định được test chứng minh. Nếu QA cần kịch bản thủ công độc lập, đặt trong `acceptance.md` và dẫn từ danh mục theo mã ca.

## Bằng chứng cho báo cáo

Với mỗi đợt chạy, ghi commit, ngày, suite/lệnh, môi trường và phiên bản, số ca đạt/thất bại/bỏ qua, cùng liên kết CI hoặc log còn truy cập được. Dùng kết quả quan sát ở lần chạy này để báo cáo. Assertion trong mã cho biết điều test kiểm tra, còn log cho biết kết quả thực tế.

Chương kiểm thử lấy phương pháp từ trang này, ca tiêu biểu từ trang tính năng và kết quả từ đợt chạy đã chọn. Chỉ số mô hình Check CV nằm trong [đánh giá NLP](features/check-cv/ml/evaluation.md).

## Kiểm tra tài liệu

Chạy từ gốc checkout với Python 3.12, không cần cài thư viện ngoài.

```sh
python -B -m unittest discover -s scripts -p 'test_check_docs.py'
python scripts/check_docs.py
```

Job docs trong [CI](../.github/workflows/ci.yml) chạy cả hai lệnh trên mọi PR để phát hiện cả thay đổi đường dẫn mã nguồn. Bộ kiểm tra yêu cầu README và testing.md cho từng tính năng, kiểm tra các trường của use case, mã trùng, tham chiếu giữa ca kiểm thử và use case, ba loại UML bắt buộc cùng ranh giới tài liệu công khai. Công cụ đọc liên kết Markdown nội tuyến tương đối, tiêu đề và số dòng, kiểm tra mục lục tính năng, đường dẫn từ trang đến nguồn PlantUML và SVG cùng tên, cùng cú pháp XML. Khi di chuyển test, vẫn phải đọc lại nội dung assertion ở dòng đích. Bộ kiểm tra không chạy test nghiệp vụ, không xác nhận nội dung ảnh khớp nguồn và không truy cập URL ngoài.

Để cập nhật hình, dùng PlantUML với `java -jar plantuml.jar -charset UTF-8 -tsvg -o ../images đường-dẫn/diagrams/source/tên.puml`. Mở SVG, kiểm tra nhãn, nhánh lỗi và điểm chờ trước khi cập nhật liên kết.
