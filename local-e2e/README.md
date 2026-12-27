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
# Chạy Unit Test + xuất báo cáo JaCoCo cho 15 module đạt > 90% cả 3 chỉ số (Instruction, Line, Branch)
./gradlew \
  :modules:user:test :modules:user:jacocoTestReport \
  :modules:space:test :modules:space:jacocoTestReport \
  :modules:profile:test :modules:profile:jacocoTestReport \
  :modules:notification:test :modules:notification:jacocoTestReport \
  :modules:credit:test :modules:credit:jacocoTestReport \
  :shared:web:test :shared:web:jacocoTestReport \
  :modules:trash:test :modules:trash:jacocoTestReport \
  :modules:settings:test :modules:settings:jacocoTestReport \
  :modules:mail:test :modules:mail:jacocoTestReport \
  :shared:ratelimit:test :shared:ratelimit:jacocoTestReport \
  :modules:trend:test :modules:trend:jacocoTestReport \
  :modules:cvcheck:test :modules:cvcheck:jacocoTestReport \
  :modules:media:test :modules:media:jacocoTestReport \
  :modules:realtime:test :modules:realtime:jacocoTestReport \
  :modules:jobs:test :modules:jobs:jacocoTestReport
```

Trên Windows PowerShell, thay `./gradlew` bằng `.\gradlew.bat`.

Xem báo cáo JaCoCo HTML/XML tại:
- `backend/modules/<module>/build/reports/jacoco/test/html/index.html`
- `backend/shared/<module>/build/reports/jacoco/test/html/index.html`

Chạy riêng module trọng tâm `:modules:user` (97,51% Instruction / 97,79% Line / 92,41% Branch):
```bash
./gradlew :modules:user:test :modules:user:jacocoTestReport
```

---

## 2. Integration Test (`:boot:app` — 289 `*IT.java`)

Cần Docker Desktop / Docker Engine đang chạy (Testcontainers tự khởi tạo PostgreSQL 17, RabbitMQ và MinIO/Silo cùng Flyway migrations). Từ thư mục `backend/`:

```bash
# Chạy đại diện 1 Integration Test tiêu biểu (6/6 tests)
./gradlew :boot:app:test --tests com.flowcortex.app.user.AccountPreferencesIT

# Hoặc chạy toàn bộ bộ Integration Test của :boot:app
./gradlew :boot:app:test
```

---

## 3. Khởi động hệ thống phục vụ API / E2E / Performance Test

Đảm bảo Backend (`http://localhost:8080`), Member Frontend (`http://localhost:5173`) và Admin Console (`http://localhost:5174`) đang chạy và `/readyz` trả về HTTP `200`.

---

## 4. API Test (Postman / Newman)

Bộ test gồm **24 requests** (`13` ca `2xx Happy Path`, `8` ca `4xx Negative & Boundary`, `3` ca `5xx Resilience / Server Error Guard` — tổng `74` assertions). Từ thư mục `local-e2e/`:

```bash
npx newman run api/flow-cortex.postman_collection.json \
  -e api/local.postman_environment.json \
  --env-var "memberPassword=<member-password>" \
  --reporters cli,html \
  --reporter-html-export api/newman-report.html
```

> Lưu ý: `api/local.postman_environment.json` để trống `memberPassword` và `accessToken` để không lộ bí mật trong Git; khi chạy từ máy sạch truyền mật khẩu tài khoản dev local (`member1@flowcortex.dev`) qua `--env-var "memberPassword=..."`.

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

# Hoặc chạy riêng luồng nghiệp vụ chính (--headed khi demo) / smoke / full UI audit / cv-check / auth password policy & a11y
npx playwright test tests/business-flows.spec.ts --headed
npx playwright test tests/ui-smoke.spec.ts
npx playwright test tests/full-ui-audit.spec.ts
npx playwright test tests/cv-check-jd-pdf.spec.ts
npx playwright test tests/auth-password-policy-e2e.spec.ts

# Smoke test Production: bị bỏ qua nếu không khai báo PROD_BASE_URL
PROD_BASE_URL="https://<production-host>" PROD_PASSWORD="<member-password>" npx playwright test tests/prod-smoke.spec.ts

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

---

## 8. Chụp màn hình trước / sau trên CI (`capture/`)

Workflow `ui-capture` chụp mọi màn hình member và admin ở 3 độ rộng (1440, 768, 390), giao diện sáng và tối, hai lần trên cùng một backend và cùng dữ liệu mẫu: giao diện của commit gốc (`before`) và của nhánh được chọn (`after`). Không cần chạy ứng dụng trên máy cá nhân.

```bash
# Bắt đầu một lượt chụp; commit gốc là điểm tách nhánh (merge base) với nhánh `base`
gh workflow run ui-capture.yml --ref <branch> -f base=development

# Lấy mã lượt chạy rồi tải hai bộ ảnh về (được giữ 14 ngày)
gh run list --workflow ui-capture.yml --branch <branch>
gh run download <run-id> -n ui-capture-before -D ui-capture/before
gh run download <run-id> -n ui-capture-after -D ui-capture/after
```

Bảng so sánh (tràn ngang, nhãn bị cắt, tương phản thấp, lỗi trang) nằm ở phần tóm tắt của lượt chạy; chi tiết từng màn hình ở `results.json` trong mỗi bộ ảnh. Repository công khai nên ảnh cũng công khai: chỉ dùng dữ liệu mẫu.
