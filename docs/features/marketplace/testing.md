# Kiểm thử khám phá quy trình

Danh mục ca kiểm thử tiêu biểu cho [Khám phá quy trình](README.md). Liên kết trỏ trực tiếp tới các assertion trong bộ test tự động của ứng dụng thành viên (`frontend`) và kiểm thử tích hợp backend.

## Component test

### MKT-CT-01

- **UC liên quan** — [UC-MKT-01](README.md#uc-mkt-01--duyệt-tìm-kiếm-và-lọc-quy-trình-công-khai), [UC-MKT-02](README.md#uc-mkt-02--xem-quy-trình-gợi-ý-và-quy-trình-tương-tự).
- **Mục tiêu** — Xác nhận khi `adVideoEnabled` là `false`, quy trình `adVideoWorkflowId` và `AD_VIDEO_MC_WORKFLOW_ID` bị ẩn đồng nhất trên cả bốn danh sách: khám phá (`/marketplace/workflows`), gợi ý (`/marketplace/recommended`), tương tự (`/marketplace/workflows/{id}/similar`) và đã lưu (`/workflows/bookmarked`), kèm cập nhật lại `total`.
- **Điều kiện** — `GET /api/v1/capabilities` trả `adVideoEnabled: false` và `adVideoWorkflowId`.
- **Dữ liệu** — 4 mục gồm `AD_VIDEO_ID`, `AD_VIDEO_MC_WORKFLOW_ID`, `w1`, `w2`.
- **Các bước** — Gọi đồng thời `useMarketplaceBrowse`, `useRecommended(4)`, `useSimilar('w1', 4)` và `useSavedWorkflows()`.
- **Kết quả mong đợi** — Cả bốn danh sách chỉ còn `['w1', 'w2']`, tổng số `total` ở danh sách khám phá và đã lưu giảm còn `2`.
- **Liên kết kiểm thử** — [Ẩn đồng nhất trên bốn danh sách](../../../frontend/src/features/marketplace/useMarketplace.test.ts#L55)

### MKT-CT-02

- **UC liên quan** — [UC-MKT-02](README.md#uc-mkt-02--xem-quy-trình-gợi-ý-và-quy-trình-tương-tự).
- **Mục tiêu** — Xác nhận `useRecommended(4)` và `useSimilar('w1', 4)` chủ động yêu cầu dư (`limit=6`) để sau khi lọc bỏ quy trình MC nội bộ vẫn giữ đủ 4 thẻ hiển thị.
- **Điều kiện** — `adVideoEnabled: true`, máy chủ trả danh sách 6 mục có chứa `AD_VIDEO_MC_WORKFLOW_ID`.
- **Dữ liệu** — 6 mục chứa `AD_VIDEO_MC_WORKFLOW_ID` và 5 quy trình thường.
- **Các bước** — Gọi `useRecommended(4)` và `useSimilar('w1', 4)`.
- **Kết quả mong đợi** — Yêu cầu HTTP gửi `limit=6`; kết quả trả về đúng 4 quy trình thường hợp lệ.
- **Liên kết kiểm thử** — [Giữ số lượng gợi ý](../../../frontend/src/features/marketplace/useMarketplace.test.ts#L105) · [Giới hạn mục tương tự](../../../frontend/src/features/marketplace/useMarketplace.test.ts#L139)

## Integration test

### MKT-IT-01

- **UC liên quan** — [UC-MKT-01](README.md#uc-mkt-01--duyệt-tìm-kiếm-và-lọc-quy-trình-công-khai).
- **Mục tiêu** — Xác nhận phân trang danh mục công khai (20 mục/trang kèm `meta.total`), thống kê `/marketplace/stats` khớp số lượng, mọi route marketplace yêu cầu xác thực (`401`) và tham số sai (`size`, `sort`, `stepType`, `q`, `limit`) bị từ chối `400` nêu đúng tên tham số ở cả tiếng Anh và tiếng Việt.
- **Điều kiện** — Backend tích hợp với PostgreSQL, tạo 23 quy trình công khai.
- **Dữ liệu** — `size=51`, `size=0`, `sort=hot`, `stepType=teleport`, `q` 9 từ hoặc 101 ký tự, `limit=21` và `limit=0`.
- **Các bước** — Gọi các route marketplace có và không có token, truyền từng tham số không hợp lệ ở hai ngôn ngữ.
- **Kết quả mong đợi** — Trang 0 có 20 mục, `meta.total` đúng; không token trả `401`; mọi tham số vượt biên trả `400` kèm thông báo đúng ngôn ngữ.
- **Liên kết kiểm thử** — [Phân trang và thống kê](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/MarketplaceEndpointsIT.java#L57) · [Mọi route yêu cầu token 401](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/MarketplaceEndpointsIT.java#L77) · [Từ chối tham số sai 400 song ngữ](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/MarketplaceEndpointsIT.java#L87)

### MKT-IT-02

- **UC liên quan** — [UC-MKT-01](README.md#uc-mkt-01--duyệt-tìm-kiếm-và-lọc-quy-trình-công-khai).
- **Mục tiêu** — Xác nhận quy trình bị ẩn bởi kiểm duyệt rời khỏi mọi danh sách của chợ và thẻ quy trình không bao giờ lộ phần trước `@` của email tác giả.
- **Điều kiện** — Quy trình công khai có trạng thái kiểm duyệt `hidden` hoặc tác giả có tên trùng tiền tố email.
- **Dữ liệu** — Quy trình bị kiểm duyệt và tác giả dùng email làm tên.
- **Các bước** — Đọc lại các endpoint khám phá, gợi ý và tương tự.
- **Kết quả mong đợi** — Quy trình bị kiểm duyệt không xuất hiện trên danh sách công khai; tên tác giả tuân theo `app_user_public_name`.
- **Liên kết kiểm thử** — [WorkflowModerationGateIT](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/WorkflowModerationGateIT.java) · [MarketplaceEndpointsIT](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/MarketplaceEndpointsIT.java)

## Nghiệm thu thủ công

### MKT-AC-01

- **UC liên quan** — [UC-MKT-01](README.md#uc-mkt-01--duyệt-tìm-kiếm-và-lọc-quy-trình-công-khai), [UC-MKT-02](README.md#uc-mkt-02--xem-quy-trình-gợi-ý-và-quy-trình-tương-tự).
- **Trạng thái** — **Chưa tự động hóa (nghiệm thu thủ công cuối-đến-cuối).**
- **Mục tiêu** — Kiểm tra tìm kiếm tiếng Việt không dấu/có dấu (`workflow_search_fold`), chuyển đổi giữa 5 thứ tự sắp xếp, lọc theo loại bước và bấm từ thẻ Khám phá sang trang chi tiết để lưu hoặc sao chép quy trình.
- **Điều kiện** — Môi trường chạy đủ frontend và backend có nhiều quy trình công khai.
- **Các bước** — Mở `/explore`, gõ từ khóa có dấu và không dấu, đổi thứ tự sắp xếp và mở chi tiết một quy trình.
- **Kết quả mong đợi** — Kết quả khớp không phân biệt dấu, thẻ hiển thị đúng tên tác giả công khai và mở đúng trang chi tiết.
