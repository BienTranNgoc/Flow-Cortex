# Hướng dẫn Triển khai Kho Việc làm & Gợi ý Việc làm cho Chức năng Check CV

> Hướng dẫn kỹ thuật dành cho kho việc làm. Xem [luồng Check CV hiện hành](features/check-cv/README.md) và [cấu hình mặc định](../backend/boot/app/src/main/resources/application.yml#L932) trước khi áp dụng các giả định trong tài liệu này.

Tài liệu này mô tả cách module `cvcheck` lấy tin tuyển dụng từ hai nguồn có API key (**SerpAPI** — Google Jobs Việt Nam và **JSearch** trên RapidAPI), lưu vào PostgreSQL theo từng vị trí (`role_key`), **làm mới mỗi 7 ngày** bằng `ClusterJob`, và **gợi ý việc làm theo CV** bằng mô hình AI (mặc định là Ollama cục bộ, không cần khóa).

---

## 1. Tổng quan kiến trúc

Hệ thống tách làm **2 luồng**:

1. **Luồng đồng bộ (theo vị trí):** tin tuyển dụng được nạp vào bảng `cv_job_postings` theo `role_key` (tên vị trí đã chuẩn hóa). Có hai đường nạp: (a) theo yêu cầu, khi một vị trí chưa có tin còn mới trong 7 ngày thì request đầu tiên gọi nhà cung cấp rồi lưu lại; (b) `ClusterJob` mỗi 7 ngày làm mới tối đa 12 vị trí được dùng gần đây nhất rồi dọn tin cũ.
2. **Luồng gợi ý (theo từng CV):** `POST /api/v1/cv-check/jobs` đọc danh sách tin của vị trí, chấm điểm sơ bộ trong Java chọn Top 15, gửi cho mô hình AI (slot `cv-rank`) chọn Top 5–6 kèm `% phù hợp` và tóm tắt. **Mọi phần cá nhân hóa (điểm, kỹ năng khớp, tóm tắt, link tìm nhanh) được tính lại cho từng request**; chỉ danh sách tin của vị trí là dữ liệu dùng chung.

```mermaid
flowchart LR
    subgraph Sync["1. Đồng bộ"]
        CJ["CvJobFeedSyncJob\n(interval = P7D)"] --> FC["JobFeedClient"]
        OD["Yêu cầu đầu tiên của một vị trí"] --> FC
        FC --> EP["Egress Proxy\n(acl.yaml)"]
        EP --> S["SerpAPI (Google Jobs VN)"]
        EP --> J["JSearch (RapidAPI)"]
        FC --> REPO["CvJobPostingRepository"]
        REPO --> DB[("PostgreSQL\ncv_job_postings")]
    end

    subgraph Runtime["2. Gợi ý việc làm khi Check CV"]
        FE["CvCheckPage\n(Tab Việc làm phù hợp)"] --> CTRL["POST /api/v1/cv-check/jobs"]
        CTRL --> SVC["CvJobRecommendationService"]
        SVC --> DB
        SVC -- "Top 15 ứng viên\n(pre-ranking, mỗi request)" --> LLM["LLM slot cv-rank\n(1 lần gọi, timeout 25s)"]
        LLM -- "Top 5-6 tin + % khớp + tóm tắt" --> FE
        SVC -- "Link tìm nhanh\nITviec / TopCV / LinkedIn / TopDev" --> FE
    end
```

---

## 2. Nguồn tin tuyển dụng

`JobFeedClient` gọi lần lượt, và chỉ nguồn nào có API key trong `.env` mới được dùng:

- **SerpAPI (`SERPAPI_API_KEY`):** `GET https://serpapi.com/search.json?engine=google_jobs&gl=vn&hl=vi&q=...&location=...` (nguồn chính). Gói miễn phí 250 lượt tìm/tháng.
- **JSearch RapidAPI (`JSEARCH_API_KEY`):** `GET https://jsearch.p.rapidapi.com/search?query=...&country=vn&date_posted=month` (dự phòng khi SerpAPI không trả tin hoặc lỗi). Gói miễn phí 200 request/tháng.

Cả hai nguồn dùng chung **một ngân sách thời gian 30 giây cho mỗi lần tìm** (kết nối tối đa 5 giây, mỗi request tối đa 15 giây hoặc phần ngân sách còn lại), nên một nhà cung cấp chậm không thể giữ request của thành viên lâu hơn mức đó. Mô tả tin được bỏ thẻ HTML và cắt còn 500 ký tự; chỉ nhận URL `http`/`https`. Khi chưa có key nào, endpoint trả `configured: false` cùng các link tìm nhanh.

---

## 3. Các thành phần

### 3.1. Egress Proxy
File `infra/egress-proxy/acl.yaml` cho phép backend gọi ra `serpapi.com` và `jsearch.p.rapidapi.com`.

### 3.2. Bảng PostgreSQL (Flyway)
Các migration trong `backend/boot/app/src/main/resources/db/migration/`:

| File | Nội dung |
| :--- | :--- |
| `V2026.12.03.470__cv_job_postings.sql` | Bảng `cv_job_postings` (bản đầu có `UNIQUE (source, external_id)`, được thay ở migration kế tiếp). |
| `V2026.12.03.471__cv_job_postings_role_key.sql` | Cột `role_key`, ràng buộc `UNIQUE (source, external_id, role_key)` cho phép upsert an toàn mỗi lần đồng bộ mà hai vai trò không ghi đè nhau, và chỉ mục `(role_key, synced_at DESC)`. |
| `V2026.12.03.472__cv_check_quota_usage.sql` | Bộ đếm hạn mức theo ngày cho từng thành viên. |
| `V2026.12.03.473__cv_check_pricing.sql` | Giá `evaluate_cv` (3 credit) và `recommend_jobs` (1 credit). |

### 3.3. Cấu hình

```yaml
flowcortex:
  cvcheck:
    enabled: ${FLOWCORTEX_CV_CHECK_ENABLED:true}
    member-per-minute: ${FLOWCORTEX_CV_CHECK_PER_MINUTE:6}
    check-per-day: ${FLOWCORTEX_CV_CHECK_DAILY_QUOTA:20}
    jobs-per-day: ${FLOWCORTEX_CV_CHECK_JOBS_DAILY_QUOTA:40}
    job-sync-interval: ${FLOWCORTEX_CV_CHECK_JOB_SYNC_INTERVAL:P7D}
    serpapi-api-key: ${SERPAPI_API_KEY:}
    jsearch-api-key: ${JSEARCH_API_KEY:}
```

`P7D` theo chuẩn ISO-8601 Duration (= 7 ngày) và cũng là cửa sổ "còn mới" của một tin.

### 3.4. Mã nguồn (`backend/modules/cvcheck/src/main/java/com/flowcortex/cvcheck/`)

| Thành phần | Trách nhiệm |
| :--- | :--- |
| `infrastructure/JobFeedClient` | JDK `HttpClient` (đi qua proxy hệ thống), fetch từng nguồn độc lập, chia sẻ ngân sách thời gian. |
| `infrastructure/CvJobPostingRepository` | `NamedParameterJdbcTemplate`: `upsertForRole`, `deleteStale`, `findFreshByRoleKey`, `lastSyncedAtForRole`, `findDistinctRoleKeys`. |
| `application/CvJobFeedSyncJob` | `ClusterJob` `cvcheck.job-feed-sync`; khóa theo vị trí là một mảng 64 khóa cố định. |
| `application/CvJobRecommendationService` | Pre-ranking, gọi mô hình AI, fallback. |
| `application/CvCheckMetering` | Công tắc, giới hạn theo phút/ngày, thu và hoàn credit. |

---

## 4. Làm mới định kỳ bằng `ClusterJob`

`CvJobFeedSyncJob`: `name()` = `cvcheck.job-feed-sync`, `interval()` = `P7D`, `lease()` = 13 phút (12 vị trí × (chờ khóa tối đa 30 giây + ngân sách tìm tin 30 giây) + 1 phút, để instance khác không nhận lại job khi một lượt chạy chậm). `run()`:

1. Đọc tối đa **12 `role_key`** gần đây nhất **trước khi dọn dẹp**.
2. Với mỗi vị trí, **luôn gọi nhà cung cấp** (bỏ qua bước "tin còn mới thì không gọi") rồi upsert kết quả với `synced_at = now`.
3. Sau cùng xóa các tin có `synced_at` cũ hơn 7 ngày (`deleteStale(now - interval)`).

Khi không có API key nào, job chỉ dọn dẹp. Lịch chạy được lưu trong bảng `scheduled_job`, nên khởi động lại container giữa tuần không gọi lại nhà cung cấp.

---

## 5. Gợi ý việc làm

`CvJobRecommendationService.recommend` cho mỗi request:

1. **Danh sách tin của vị trí:** đọc từ cache bộ nhớ theo `role_key` (hết hạn lúc `lastSyncedAt + 7 ngày`) hoặc từ `cv_job_postings`; nếu vị trí chưa có tin còn mới, gọi `CvJobFeedSyncJob.fetchAndStoreForRole` một lần (có khóa theo vị trí nên các request cùng lúc chỉ gọi nhà cung cấp một lần trong một instance). **Cache chỉ giữ danh sách tin dùng chung, không giữ kết quả đã cá nhân hóa**, vì vậy hai thành viên cùng vị trí không bao giờ thấy dữ liệu suy ra từ CV của nhau.
2. **Pre-ranking trong Java:** chấm điểm trùng khớp giữa `(primaryRole, seniority, topSkills, location)` với `(title, tags, description, location)` của tin, chọn **Top 15**.
3. **Xếp hạng bằng AI:** gửi Top 15 cùng hồ sơ (đã che email, số điện thoại, link) vào slot `cv-rank` (model đặt ở `FLOWCORTEX_CV_RANK_MODEL`, mặc định là Ollama cục bộ, **1 lần gọi, timeout 25 giây**). Mô hình chọn Top 5–6 theo `index`, chấm `matchScore`, lọc `matchedSkills`, viết `summary`.
4. **Fallback:** nếu mô hình lỗi hoặc quá giờ, trả Top 6 theo pre-ranking kèm 4 link tìm nhanh (ITviec, TopCV, LinkedIn, TopDev).

Chờ khóa bị chặn trên: nếu khóa đang do một lần tìm tin khác giữ quá 30 giây, request bỏ chờ và trả các tin đã lưu (có thể rỗng) mà không gọi nhà cung cấp.

**Ngân sách thời gian của `/jobs`:** embedding hồ sơ tối đa 10 giây (`FLOWCORTEX_EMBEDDING_TIMEOUT`) + chờ khóa tối đa 30 giây + tìm tin tối đa 30 giây + embedding tin mới tối đa 10 giây (`FLOWCORTEX_CVCHECK_EMBED_BUDGET`) cộng một lô bắt đầu sát hạn 10 giây + xếp hạng tối đa 25 giây, tức tối đa khoảng 115 giây, dưới 2 phút của bước `recommend_jobs` và `proxy_read_timeout 150s` của nginx.

---

## 6. Giới hạn sử dụng & tính phí

Mỗi lời gọi `/api/v1/cv-check` và `/api/v1/cv-check/jobs`: kiểm tra công tắc `FLOWCORTEX_CV_CHECK_ENABLED` → giới hạn theo phút của thành viên → kiểm tra nội dung → hạn mức theo ngày → trừ credit. Lời gọi bị từ chối vì nội dung không tốn gì; lời gọi không trả được kết quả được hoàn credit.

---

## 7. Kiểm thử & Vận hành

```bash
cd backend
./gradlew :modules:cvcheck:test
```

Xem số tin theo nguồn và lịch chạy:

```sql
SELECT source, COUNT(*) FROM cv_job_postings GROUP BY source;
SELECT name, interval_ms, last_outcome, next_run_at FROM scheduled_job WHERE name = 'cvcheck.job-feed-sync';
```

Ép đồng bộ lại ngay (không phải đợi 7 ngày):

```sql
UPDATE scheduled_job SET next_run_at = now() WHERE name = 'cvcheck.job-feed-sync';
```
