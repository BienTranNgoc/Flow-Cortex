# Khám phá quy trình

## UC-MKT-01 — Duyệt, tìm kiếm và lọc quy trình công khai

- **Tác nhân** — Thành viên.
- **Điều kiện trước** — Thành viên đã đăng nhập và mở [`/explore`](../../../frontend/src/App.tsx#L302).
- **Luồng chính** — Giao diện tải năng lực hệ thống (`GET /api/v1/capabilities`), bộ lọc loại bước (`GET /api/v1/marketplace/facets`) và danh sách quy trình công khai (`GET /api/v1/marketplace/workflows`) với các tham số tìm kiếm `q` (gấp dấu tiếng Việt bằng `workflow_search_fold`), lọc theo loại bước `stepType`, phân trang (`page`, `size` tối đa 50) và 5 thứ tự sắp xếp (`trending`, `popular`, `newest`, `topRated`, `name`). Thành viên chọn thẻ để mở trang chi tiết quy trình nhằm lưu hoặc sao chép.
- **Luồng thay thế** — Khi `adVideoEnabled` là `false`, giao diện áp dụng cùng quy tắc ẩn `adVideoWorkflowId` và quy trình mẫu MC trên cả danh sách khám phá, gợi ý, tương tự và danh sách đã lưu. Tên tác giả trên thẻ tuân theo quy tắc `app_user_public_name`, không lộ phần đầu email.
- **Ngoại lệ** — Mọi đường dẫn `/api/v1/marketplace/**` trả `401` khi chưa có token. Tham số vượt giới hạn (`size` ngoài `1..50`, `sort` không hợp lệ, quá 10 `stepType` hoặc loại bước lạ, `q` quá 100 ký tự hoặc 8 từ) bị từ chối `400` kèm tên tham số theo ngôn ngữ người gọi. Quy trình bị xóa mềm hoặc bị kiểm duyệt (`moderation_status !== 'visible'`) không xuất hiện.
- **Kết quả** — Thành viên tìm thấy quy trình phù hợp để xem chi tiết, lưu hoặc sao chép.
- **Kiểm thử** — [MKT-CT-01](testing.md#mkt-ct-01) · [MKT-IT-01](testing.md#mkt-it-01) · [MKT-IT-02](testing.md#mkt-it-02) · [MKT-AC-01](testing.md#mkt-ac-01)

## UC-MKT-02 — Xem quy trình gợi ý và quy trình tương tự

- **Tác nhân** — Thành viên.
- **Điều kiện trước** — Thành viên đã đăng nhập, đang xem `/explore` (gợi ý) hoặc trang chi tiết một quy trình (tương tự).
- **Luồng chính** — Giao diện gọi `GET /api/v1/marketplace/recommended` hoặc `GET /api/v1/marketplace/workflows/{id}/similar` với `limit` dự phòng (lấy dư so với số thẻ cần hiển thị, ví dụ `limit=6` cho 4 thẻ), sau đó lọc bỏ các mục bị ẩn theo cấu hình năng lực (`AD_VIDEO_MC_WORKFLOW_ID` và `adVideoWorkflowId` nếu `adVideoEnabled = false`) và cắt về đúng giới hạn hiển thị.
- **Luồng thay thế** — Nếu tổng số quy trình hợp lệ sau khi lọc ít hơn số thẻ tối đa, giao diện hiển thị toàn bộ các mục hợp lệ còn lại.
- **Ngoại lệ** — `limit` ngoài khoảng `1..20` bị backend từ chối `400`; yêu cầu không có token trả `401`.
- **Kết quả** — Khối gợi ý và khối tương tự giữ đủ số thẻ hợp lệ cho thành viên mà không để hụt ô vì các mục bị lọc phía giao diện.
- **Kiểm thử** — [MKT-CT-01](testing.md#mkt-ct-01) · [MKT-CT-02](testing.md#mkt-ct-02) · [MKT-IT-01](testing.md#mkt-it-01)

## Quy tắc nghiệp vụ và API liên quan

- Route thành viên: [`/explore`](../../../frontend/src/App.tsx#L302).
- Quy tắc ẩn theo `adVideoEnabled` áp dụng đồng nhất trên cả danh sách khám phá, gợi ý, tương tự và đã lưu.
- API chính:
  - [`/api/v1/marketplace/workflows`](../../openapi.yaml#L13625)
  - [`/api/v1/marketplace/recommended`](../../openapi.yaml#L13713)
  - [`/api/v1/marketplace/workflows/{id}/similar`](../../openapi.yaml#L13673)
  - [`/api/v1/marketplace/facets`](../../openapi.yaml#L13735)

## Sơ đồ use case

![Use case khám phá quy trình](diagrams/images/use-case.svg)

Luồng duyệt, lọc, xem gợi ý/tương tự có áp dụng bộ lọc năng lực hệ thống trước khi mở chi tiết quy trình. [Nguồn PlantUML](diagrams/source/use-case.puml)

## Sơ đồ hoạt động

![Activity khám phá quy trình](diagrams/images/activity.svg)

Luồng kiểm tra tham số, lọc năng lực `adVideoEnabled` và lấy dư rồi cắt theo giới hạn cho danh sách gợi ý/tương tự. [Nguồn PlantUML](diagrams/source/activity.puml)

## Sơ đồ tuần tự

![Sequence khám phá quy trình](diagrams/images/sequence.svg)

Tương tác giữa giao diện thành viên, backend và PostgreSQL khi tải năng lực, bộ lọc, danh mục công khai và danh sách gợi ý/tương tự. [Nguồn PlantUML](diagrams/source/sequence.puml)

## Sơ đồ lớp miền

Không áp dụng sơ đồ lớp miền riêng: nhóm Khám phá là lớp truy vấn đọc và xếp hạng dựa trên thực thể `workflow` của nhóm trình soạn quy trình cùng hai bảng tổng hợp chỉ đọc (`workflow_discovery_stats` và `workflow_rating_total` trong [ERD](../../ERD.md)), không sở hữu đồ thị lớp miền nghiệp vụ riêng biệt.

## Kiểm thử

Danh mục ca kiểm thử chi tiết nằm tại [testing.md](testing.md):

- [MKT-CT-01](testing.md#mkt-ct-01) — Ẩn đồng nhất `adVideoWorkflowId` trên bốn danh sách ([useMarketplace.test.ts](../../../frontend/src/features/marketplace/useMarketplace.test.ts#L55)).
- [MKT-CT-02](testing.md#mkt-ct-02) — Lấy dư và cắt đúng giới hạn cho gợi ý và tương tự ([Giữ số lượng gợi ý](../../../frontend/src/features/marketplace/useMarketplace.test.ts#L105), [Giới hạn mục tương tự](../../../frontend/src/features/marketplace/useMarketplace.test.ts#L139)).
- [MKT-IT-01](testing.md#mkt-it-01) — Phân trang, yêu cầu xác thực `401` và từ chối tham số sai `400` song ngữ ([MarketplaceEndpointsIT.java](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/MarketplaceEndpointsIT.java#L57)).
- [MKT-IT-02](testing.md#mkt-it-02) — Loại bỏ quy trình bị kiểm duyệt và bảo vệ tên công khai tác giả.
