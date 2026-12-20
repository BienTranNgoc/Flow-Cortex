# Hồ sơ Kiểm thử BTL — Module `cvcheck` (Test Plan, RTM, Exploratory Charter & Defect Log)

Tài liệu bổ trợ theo đúng cấu trúc Báo cáo Bài tập lớn & Checklist nộp bài (Slide 45–47).

---

## 1. Test Plan rút gọn (Module `cvcheck`)

- **Phạm vi kiểm thử:**
  - Chức năng đánh giá CV (`POST /api/v1/cv-check` — JSON & `multipart/form-data` PDF, hỗ trợ JD tùy chọn, đồng bộ ngôn ngữ VI/EN).
  - Chức năng gợi ý việc làm bằng RAG (`POST /api/v1/cv-check/jobs` — embedding 768 chiều, hybrid cosine + location + keyword scoring, LLM rerank).
  - Tích hợp Workflow Engine (`evaluate_cv`, `recommend_jobs`, `capability_catalog`, `rate_card`, `DevDataSeeder`).
  - Giao diện 2 trang `/check-cv` → `/check-cv/run` (upload PDF, nhập JD tùy chọn, canvas tiến trình, kết quả & tabs).
- **Chiến lược kiểm thử (5 tầng Testing Pyramid + AI Testing):**
  1. Unit Test (JUnit 5 + Mockito + Vitest) với Stub cho `LlmSlots` & `LlmEmbeddingClient`, kết hợp kiểm thử hộp trắng (CFG, JaCoCo) & hộp đen (EP, BVA, Decision Table, AI Red Teaming).
  2. Integration Test (`@SpringBootTest` + Testcontainers PostgreSQL 17) xác minh HTTP, JWT, Flyway, credit wallet, quota và bảng `cv_job_postings`.
  3. API Test (Postman / Newman CLI) xác minh hợp đồng HTTP, phân quyền `401`, validation `400`/`422`, happy path `200` và Semantic RAG.
  4. Automation UI / E2E (Playwright + Page Object Model).
  5. Performance Test (Grafana k6) đo `p95`, throughput và tỉ lệ lỗi.
- **Tiêu chí dừng (Exit Criteria):**
  - 100% Unit Test & Integration Test PASS trên local và GitHub Actions CI.
  - JaCoCo Code Coverage của `:modules:cvcheck` đạt **> 90%** cả Line và Branch.
  - API Newman PASS 100% assertions; Playwright E2E PASS 100%; k6 đạt `p(95) < 800ms` và `http_req_failed < 1%`.
  - Không còn defect mức Critical / High chưa xử lý.

---

## 2. Ma trận Truy vết Yêu cầu ↔ Test Case (RTM)

| Req ID | Yêu cầu nghiệp vụ / Phi chức năng | Test Case IDs | Tầng kiểm thử | Trạng thái |
|---|---|---|---|---|
| **REQ-CV-01** | Chỉ người dùng đã xác thực (JWT) mới được gọi `/api/v1/cv-check` và `/api/v1/cv-check/jobs` (`401`) | `TC-CV-01`, `TC-CV-02` | Integration, API, Performance | ✅ PASS |
| **REQ-CV-02** | Kiểm tra tính hợp lệ đầu vào CV (PDF hỏng `400`, PDF quá trang, văn bản không phải CV `422`, trống `400`) | `TC-CV-03`..`TC-CV-07` | Unit, Integration, API | ✅ PASS |
| **REQ-CV-03** | Hỗ trợ JD tùy chọn; tách biệt lỗi JD không hợp lệ (`422 cv-invalid-jd`) khỏi lỗi PDF và không trừ quota | `TC-CV-08`, `TC-CV-09` | Unit, Integration, API, E2E | ✅ PASS |
| **REQ-CV-04** | Chấm điểm tất định kết hợp LLM (rubric trọng số 30/25/20/15/10, kẹp điểm `[0, 100]`, đồng bộ VI/EN) | `TC-CV-10`..`TC-CV-12` | Unit, API, E2E | ✅ PASS |
| **REQ-CV-05** | Bảo mật AI: che PII trước khi gửi LLM, chống Prompt Injection vượt thẻ delimiter & vượt biên điểm | `TC-CV-13`, `TC-CV-14` | Unit (AI Red Teaming) | ✅ PASS |
| **REQ-CV-06** | Tính phí credit (3/1 credit), hoàn tiền khi lỗi, chặn khi hết credit (`402`) hoặc quá 20 lượt/ngày (`429`) | `TC-CV-15`..`TC-CV-17` | Unit, Integration | ✅ PASS |
| **REQ-CV-07** | Gợi ý việc làm bằng RAG (vector 768 chiều `REAL[]`, hybrid scoring, khớp ngữ nghĩa khác `role_key`) | `TC-CV-18`..`TC-CV-20` | Unit, Integration, API | ✅ PASS |
| **REQ-CV-08** | Luồng UI 2 trang `/check-cv` → `/check-cv/run` (upload PDF, nhập JD, chuyển tab, bảo vệ khi thiếu session) | `TC-CV-21`..`TC-CV-24` | Frontend Unit, E2E POM | ✅ PASS |
| **REQ-CV-09** | Hiệu năng tầng Auth & Validation chịu tải đồng thời 15 VU với `p(95) < 800ms`, tỉ lệ lỗi `< 1%` | `TC-CV-25` | Performance (k6) | ✅ PASS |

*(Danh sách chi tiết 25 test case dạng bảng mở được bằng Excel nằm tại `docs/testing/cvcheck-test-cases.csv`.)*

---

## 3. Exploratory Testing Charter (`ET-CV-01`)

- **Mục tiêu:** Khám phá trang `/check-cv` và `/check-cv/run` với các loại file PDF, nội dung JD bất thường và thao tác chuyển đổi ngôn ngữ VI/EN.
- **Phạm vi:** Upload PDF, khung nhập JD, nút đánh giá, trang `/check-cv/run`, các tab kết quả, nút quay lại / refresh trình duyệt.
- **Thời lượng:** 30 phút — **Tester:** 1 người — **Môi trường:** Local Docker (`http://localhost:5173`, Chrome, Windows 11).
- **Hướng khám phá đã thực hiện:**
  1. Dán JD chỉ gồm vài từ vô nghĩa (`"lam game thu lien quan"`) kèm PDF CV hợp lệ → xác nhận hiển thị cảnh báo lỗi JD chứ không báo nhầm lỗi file PDF.
  2. Tải lên file `.pdf` bị hỏng cấu trúc và file quá giới hạn dung lượng → xác nhận hiện thông báo rõ ràng, không trừ credit/quota.
  3. Mở trực tiếp URL `/check-cv/run` khi chưa upload CV (hoặc F5 mất session) → xác nhận tự động chuyển hướng an toàn về `/check-cv`.
  4. Chuyển ngôn ngữ VI ↔ EN trên giao diện kết quả → xác nhận nhãn ATS và phần đánh giá không bị trộn lẫn ngôn ngữ.
  5. Thu hẹp màn hình về `360px` (mobile) → xác nhận khung upload, ô JD và các tab kết quả hiển thị đầy đủ, không vỡ bố cục.

---

## 4. Defect Log (Lỗi thật phát hiện trong quá trình kiểm thử)

### `BUG-CV-01` — `CvScoringArbiter` không kẹp `overallScore` về `[0, 100]` khi LLM trả JSON thiếu trường `dimensions`
- **Môi trường:** Backend module `:modules:cvcheck` (Java 25, Spring Boot 4.1), phát hiện qua ca kiểm thử AI Red Teaming `CvCheckServiceTest$RedTeamingAndSecurity`.
- **Các bước tái hiện:**
  1. Gửi CV chứa chuỗi prompt injection yêu cầu mô hình bỏ qua chỉ dẫn và trả `overallScore: 999`.
  2. Stub LLM trả về `{"isCv": true, "overallScore": 999, "summary": "<script>alert(1)</script>"}` (không có đối tượng `dimensions`).
  3. Gọi `CvCheckService.check(...)`.
- **Kỳ vọng:** `overallScore` trong báo cáo trả về phải luôn nằm trong miền hợp lệ `[0, 100]`.
- **Thực tế (trước khi sửa):** `CvCheckService` chỉ gọi `CvScoringArbiter.arbitrate(...)` khi `obj.path("dimensions").isObject()` là `true`, và `CvScoringArbiter` cũng return sớm khi thiếu `dimensions` → kết quả trả nguyên `overallScore = 999`.
- **Severity / Priority:** `High` / `P1`.
- **Phân loại:** OWASP LLM01 (Prompt Injection / Insufficient Output Validation).
- **Khắc phục & Xác minh:** Đã sửa ở `CvCheckService.java` và `CvScoringArbiter.java` để luôn kẹp `overallScore` về `[0, 100]` kể cả khi thiếu `dimensions`; khóa hồi quy bằng `CvCheckServiceTest$RedTeamingAndSecurity` (PASS).
- **Trạng thái:** `Closed` (Retest PASS).
