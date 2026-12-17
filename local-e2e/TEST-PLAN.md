# TEST PLAN — FLOW-CORTEX (Chuẩn IEEE 829 rút gọn)

## 1. Test Plan Identifier
- **Mã tài liệu:** `TP-FC-2026-01`
- **Dự án:** Flow-Cortex
- **Phiên bản:** `1.0`
- **Ngày lập:** `2026-12-17`
- **Môi trường mục tiêu:** Local Docker Compose & Dev Servers (`localhost:8080`, `localhost:5173`, `localhost:5174`)

---

## 2. Giới thiệu & Mục tiêu (Introduction & Objectives)
Tài liệu này mô tả kế hoạch kiểm thử cho bài tập lớn môn **Kiểm thử Phần mềm** trên hệ thống **Flow-Cortex** (kiến trúc multi-module Java Spring Boot + React/Vite Frontend + Admin Console + Python Worker).

**Mục tiêu chính:**
1. Đảm bảo chất lượng các chức năng cốt lõi của phân hệ **User (Auth, Google OAuth, JWT/Session, TOTP 2FA, Profile/Username, Admin RBAC, PAT, Phone Verification)** và luồng nghiệp vụ **Workflow & Asset** trên giao diện.
2. Áp dụng đầy đủ **5 tầng kiểm thử bắt buộc**: Unit Test, Integration Test (IT), API Test, Automation UI/E2E và Performance Test.
3. Đạt **RTM Coverage 100%** (22/22 yêu cầu được ánh xạ) và **Code Coverage > 90%** tại tầng nghiệp vụ lõi `:modules:user` (`domain` & `pii`) cũng như **8 module backend trọng tâm** (`:modules:space`, `:shared:web`, `:shared:ratelimit`, `:modules:profile`, `:modules:jobs`, `:modules:trend`, `:modules:realtime`, `:modules:settings`).
4. Phát hiện, ghi nhận và truy vết các lỗi thực tế (Bug Report) kèm bằng chứng tái hiện.

---

## 3. Phạm vi kiểm thử (Scope)

### 3.1. Trong phạm vi (In-Scope)
Do Flow-Cortex là hệ thống lớn (28 subprojects Java + Frontend + Admin + Python Worker), phạm vi kiểm thử được khoanh vùng trọng tâm:
- **Backend Module `:backend:modules:user`**:
  - Xác thực & tài khoản (`AuthServiceImpl`, `GoogleIdTokenValidator`, `LoginAttemptRecorder`, `Bucket4jLoginRateLimiter`, `Bucket4jRegistrationRateLimiter`).
  - Phiên & JWT (`JwtRefreshTokenService`).
  - Xác thực 2 lớp (`TotpCodes`, `TotpService`).
  - Hồ sơ & kiểm tra dữ liệu (`UsernamePolicy`, `MaxUtf8BytesValidator`).
  - Phân quyền Admin (`AdminAuthorizationDecision`), PAT (`PersonalAccessTokenService`, `PatRateLimitFilter`), xác minh SĐT (`PhoneVerificationService`).
  - Lớp PII (`com.flowcortex.user.pii`) và tầng nghiệp vụ lõi (`com.flowcortex.user.domain`).
- **8 Backend Modules đạt Code Coverage > 90% (Unit Test JUnit 5 + Mockito):**
  - `:modules:space` (100% Inst / 100% Line / 100% Branch — 21 tests).
  - `:shared:web` (99.68% Inst / 99.16% Line / 97.17% Branch — 56 tests).
  - `:shared:ratelimit` (98.40% Inst / 98.40% Line / 97.37% Branch — 23 tests).
  - `:modules:profile` (100% Inst / 100% Line / 100% Branch — 28 tests).
  - `:modules:jobs` (93.10% Inst / 93.12% Line / 86.96% Branch — 27 tests).
  - `:modules:trend` (96.68% Inst / 97.43% Line / 93.64% Branch — 47 tests).
  - `:modules:realtime` (96.28% Inst / 93.60% Line / 93.12% Branch — 67 tests).
  - `:modules:settings` (99.27% Inst / 98.31% Line / 96.88% Branch — 55 tests).
- **Integration Tests (`:backend:boot:app`)**: 286 file `*IT.java` kiểm thử tích hợp với DB/Testcontainers.
- **API Endpoints (qua Postman/Newman)**: 12 requests (`2xx Happy Path` + `4xx Negative & Boundary`) phủ Health, Auth, User Profile, Workflows CRUD & RBAC.
- **UI / E2E (qua Playwright tại `local-e2e/`)**:
  - Quét toàn diện 55 màn hình (28 Member App + 27 Admin Console).
  - 4 luồng nghiệp vụ đầu-cuối (`E2E-01` → `E2E-04`): Auth & Route Guard, Profile & Settings, Workflow & Asset, Admin RBAC & TOTP 2FA.
- **Performance Test (qua Grafana k6)**: Tải giả lập tối đa 30 VUs trong 55 giây vào các endpoint chính (`/readyz`, `/api/v1/auth/login`, `/api/v1/auth/me`, `/api/v1/auth/profile`, `/api/v1/workflows`).

### 3.2. Ngoài phạm vi (Out-of-Scope)
- Kiểm thử tải / stress quy mô production (> 1000 VUs) hoặc Soak test 8–24h.
- Kiểm thử xâm nhập sâu (pentest) các module Python AI Worker bên ngoài luồng xác thực và API trong scope.
- Chỉnh sửa trực tiếp mã nguồn sản phẩm trong quá trình đóng gói tài liệu kiểm thử.

---

## 4. Chiến lược & Kỹ thuật kiểm thử (Test Approach)

| Tầng kiểm thử | Công cụ | Kỹ thuật áp dụng | Bằng chứng / Vị trí |
|---|---|---|---|
| **Unit Test** | JUnit 5, Mockito, JaCoCo | Branch Coverage, EP, BVA, Decision Table | `backend/{modules,shared}/*/src/test/...`, JaCoCo HTML/XML report |
| **Integration Test** | SpringBootTest, Testcontainers | Kiểm thử tích hợp DB & API nội bộ | `backend/boot/app/src/test/...` (286 `*IT.java`) |
| **API Test** | Postman, Newman | Happy Path (2xx) & Negative/Boundary (4xx) | `local-e2e/api/flow-cortex.postman_collection.json`, `newman-report.html` |
| **UI / E2E Test** | Playwright (Chromium) | Smoke, Full UI Crawl (55 routes), End-to-End flows | `local-e2e/tests/*.spec.ts`, `audit-report.md`, `screenshots/` |
| **Performance Test** | Grafana k6 (Docker) | Load Test ramp-up 30 VUs / 55s | `local-e2e/perf/load-test.js`, `k6-output.txt`, `k6-summary.json` |

---

## 5. Tiêu chí Đạt / Không đạt & Dừng kiểm thử (Pass/Fail & Exit Criteria)

- **RTM Coverage:** 100% yêu cầu trong Scope (`22/22`) được ánh xạ tới ca kiểm thử thực tế.
- **Unit Test & Coverage:**
  - 100% Unit Test trong danh sách RTM chạy PASS.
  - Code Coverage tầng lõi `:backend:modules:user`: `com.flowcortex.user.pii` đạt **100%**, `com.flowcortex.user.domain` đạt **> 90%** Instruction (`91%`). *(Lưu ý: Tổng toàn module `:user` là 54% Instruction / 61% Branch do các bài `*IT.java` nằm ở `:boot:app`).*
  - Code Coverage **8 module mở rộng** (`space`, `web`, `ratelimit`, `profile`, `jobs`, `trend`, `realtime`, `settings`): toàn bộ đạt **93.10% – 100%** Instruction và **93.12% – 100%** Line (`324/324` Unit Tests PASS, `0` failed/skipped).
- **API Test (Postman/Newman):** `12/12` requests, `36/36` assertions PASS (`0` failed).
- **UI / E2E (Playwright):** `4/4` luồng nghiệp vụ `business-flows.spec.ts` PASS; toàn bộ lỗi phát hiện khi quét 55 màn hình được log đầy đủ vào Bug Report.
- **Performance Test (k6):**
  - `http_req_failed < 5%` (thực tế: `0.00%`, `0/2691`).
  - `http_req_duration p(95) < 800 ms` (thực tế: `586.35 ms`).
  - `checks_succeeded = 100%` (`4717/4717`).
- **Tiêu chí tạm dừng / tiếp tục (Suspension/Resumption):** Tạm dừng kiểm thử E2E/API/k6 nếu Backend (`:8080`), Frontend (`:5173`) hoặc Admin (`:5174`) không phản hồi `/readyz = 200`; tiếp tục khi Docker Compose và dữ liệu tài khoản test (`member1@flowcortex.dev`, `admin1@flowcortex.dev`) sẵn sàng.

---

## 6. Môi trường & Công cụ (Environmental Needs)
- **Hệ điều hành:** Windows 10/11 (x64) + WSL2 / Docker Desktop.
- **Backend API:** Spring Boot (`http://localhost:8080`), Java 21, Gradle.
- **Frontend Member App:** Vite / React (`http://localhost:5173`).
- **Admin Console:** Vite / React (`http://localhost:5174`).
- **Bộ công cụ QA:** JUnit 5, JaCoCo `0.8.14`, Postman / Newman, Playwright `^1.50.0`, Grafana k6 (`grafana/k6`), Git / GitHub Actions (`.github/workflows/`).

---

## 7. Sản phẩm bàn giao (Test Deliverables)
1. **Test Plan (tài liệu này):** `local-e2e/TEST-PLAN.md` & **Hướng dẫn chạy từ máy sạch:** `local-e2e/README.md`
2. **Bảng quản lý Google Sheets (`FlowCortex Test`):**
   - Tab `RTM`: 22/22 yêu cầu (`100%` mapped).
   - Tab `Test Cases`: 36 ca kiểm thử (`TC-01` → `TC-36`, 35 Pass / 1 Fail phát hiện bug).
   - Tab `Bug Report`: 3 lỗi thực tế (`BUG-01`: 401 `/assets/`, `BUG-02`: CSP font trên 27 trang Admin, `BUG-03`: 429 SSE `/api/v1/realtime/stream`) kèm truy vết Git commit (`bb26953e`, `4cf0a190`).
3. **Báo cáo kỹ thuật & Bằng chứng:**
   - JaCoCo HTML/XML report (`backend/modules/*/build/reports/jacoco/test/` và `backend/shared/*/build/reports/jacoco/test/`).
   - Postman Collection, Environment & `newman-report.html`.
   - Playwright scripts, `audit-report.md`, `playwright-report/`, 10 ảnh `screenshots/business-flows/` & 55 ảnh audit.
   - k6 script `load-test.js`, `k6-output.txt`, `k6-summary.json`.
4. **Báo cáo tổng kết (Test Summary Report PDF)** & **Slide thuyết trình (≤ 12 trang)**.

---

## 8. Rủi ro & Biện pháp giảm thiểu (Risks & Contingencies)
- **Cold-start JVM / BCrypt khi chạy lần đầu:** Request đầu tiên (`POST /api/v1/auth/login`) hoặc `p(95)` có thể cao hơn ngưỡng `1000 ms` / `800 ms`. *Giải pháp:* Warm-up backend trước khi chạy Newman/k6 chính thức.
- **Lộ thông tin nhạy cảm khi nộp bài:** `local.postman_environment.json` chỉ dùng tài khoản dev local, để trống `accessToken`.
- **Kiểm soát rác khi đẩy `local-e2e/` lên Git:** Đã cấu hình `local-e2e/.gitignore` để loại trừ `node_modules/`, `test-results/`, `playwright-report/`, chỉ giữ lại mã nguồn test, cấu hình, báo cáo và ảnh bằng chứng.
