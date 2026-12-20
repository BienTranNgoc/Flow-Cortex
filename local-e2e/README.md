# Hướng dẫn chạy kiểm thử Flow-Cortex từ máy sạch (5 tầng)

Tài liệu này mô tả các bước cài đặt và lệnh chạy cho đủ 5 tầng kiểm thử của dự án **Flow-Cortex** theo Checklist Bài tập lớn.

## Yêu cầu môi trường
- **JDK 25** (hoặc JDK được cấu hình trong `backend/gradle/wrapper`)
- **Docker Desktop / Docker Engine** (cho Integration Test Testcontainers, Docker Compose và Grafana k6)
- **Node.js >= 20** & **npm** (cho Postman/Newman và Playwright)

---

## 1. Unit Test & Báo cáo JaCoCo Coverage (> 90%)

Chạy độc lập, không cần Docker. Từ thư mục `backend/`:

```bash
# Chạy Unit Test + xuất báo cáo JaCoCo cho 8 module đạt > 90% coverage
./gradlew \
  :modules:space:test :modules:space:jacocoTestReport \
  :shared:web:test :shared:web:jacocoTestReport \
  :shared:ratelimit:test :shared:ratelimit:jacocoTestReport \
  :modules:profile:test :modules:profile:jacocoTestReport \
  :modules:jobs:test :modules:jobs:jacocoTestReport \
  :modules:trend:test :modules:trend:jacocoTestReport \
  :modules:realtime:test :modules:realtime:jacocoTestReport \
  :modules:settings:test :modules:settings:jacocoTestReport
```

Trên Windows PowerShell, thay `./gradlew` bằng `.\gradlew.bat`.

Xem báo cáo JaCoCo HTML/XML tại:
- `backend/modules/<module>/build/reports/jacoco/test/html/index.html`
- `backend/shared/<module>/build/reports/jacoco/test/html/index.html`

Chạy riêng module `:modules:user`:
```bash
./gradlew :modules:user:test :modules:user:jacocoTestReport
```

---

## 2. Integration Test (`:boot:app`)

Cần Docker đang chạy (Testcontainers tự khởi tạo PostgreSQL). Từ thư mục `backend/`:

```bash
./gradlew :boot:app:integrationTest
```

---

## 3. Khởi động hệ thống phục vụ API / E2E / Performance Test

Đảm bảo Backend (`http://localhost:8080`), Member Frontend (`http://localhost:5173`) và Admin Console (`http://localhost:5174`) đang chạy và `/readyz` trả về HTTP `200`.

---

## 4. API Test (Postman / Newman)

Từ thư mục `local-e2e/`:

```bash
npx newman run api/flow-cortex.postman_collection.json \
  -e api/local.postman_environment.json \
  --reporters cli,html \
  --reporter-html-export api/newman-report.html
```

> Lưu ý: `api/local.postman_environment.json` để trống `accessToken` và chỉ dùng tài khoản seed dev local (`member1@flowcortex.dev`).

---

## 5. Automation UI / E2E Test (Playwright)

Từ thư mục `local-e2e/`:

```bash
# Cài dependency và trình duyệt Chromium (chỉ cần chạy 1 lần trên máy sạch)
npm ci
npx playwright install chromium

# Khai báo biến môi trường đăng nhập trước khi chạy (không hardcode mật khẩu trong code)
export E2E_MEMBER_PASSWORD="<member-password>"
export E2E_ADMIN_PASSWORD="<admin-password>"
export E2E_ADMIN_TOTP_SECRET="<totp-base32-secret>"

# Chạy toàn bộ bộ test Playwright (headless)
npm test

# Hoặc chạy riêng luồng nghiệp vụ chính / smoke / full UI audit
npx playwright test tests/business-flows.spec.ts
npx playwright test tests/ui-smoke.spec.ts
npx playwright test tests/full-ui-audit.spec.ts

# Mở báo cáo HTML sau khi chạy
npm run report
```

---

## 6. Performance Test (Grafana k6)

Từ thư mục `local-e2e/` (dùng Docker image `grafana/k6`):

```bash
# Linux / macOS / Git Bash
docker run --rm -i --network host \
  -e MEMBER_PASSWORD="<member-password>" \
  -v "$PWD/perf:/scripts" \
  grafana/k6 run /scripts/load-test.js \
  --summary-export=/scripts/k6-summary.json
```

Trên Windows PowerShell, thay `"$PWD/perf:/scripts"` bằng `"${PWD}/perf:/scripts"`. Kết quả tóm tắt được lưu tại `local-e2e/perf/k6-summary.json` và log tại `local-e2e/perf/k6-output.txt`.

---

## 7. Bộ lệnh chạy đủ 5 tầng riêng cho module `cvcheck`

1. **Unit Test + JaCoCo Coverage (> 90%)** (từ `backend/`):
   ```powershell
   .\gradlew.bat --no-daemon :modules:cvcheck:test :modules:cvcheck:jacocoTestReport
   # Xem báo cáo HTML: backend/modules/cvcheck/build/reports/jacoco/test/html/index.html
   ```
2. **Integration Test với PostgreSQL (Testcontainers)** (từ `backend/`):
   ```powershell
   .\gradlew.bat --no-daemon :boot:app:test --tests "com.flowcortex.app.cvcheck.*"
   ```
3. **API Test (Postman / Newman)** (từ `local-e2e/`):
   ```powershell
   npx newman run api/cv-check.postman_collection.json `
     -e api/local.postman_environment.json `
     --env-var "memberPassword=<member-password>"
   ```
4. **Automation UI / E2E Test (Playwright + Page Object Model)** (từ `local-e2e/`):
   ```powershell
   $env:E2E_MEMBER_PASSWORD="<member-password>"
   npx playwright test tests/cv-check-e2e.spec.ts
   ```
5. **Performance Test (Grafana k6)** (từ `local-e2e/`):
   ```powershell
   docker run --rm -i --add-host=host.docker.internal:host-gateway `
     -e BASE_URL="http://host.docker.internal:8080" `
     -e MEMBER_PASSWORD="<member-password>" `
     -v "${PWD}/perf:/scripts" `
     grafana/k6 run /scripts/cv-check-load.js
   ```
