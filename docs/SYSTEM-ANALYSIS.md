# Phân tích hệ thống

Flow-Cortex giúp người dùng xây dựng và thực thi các quy trình AI/media nhiều bước, theo dõi tiến độ, phê duyệt thủ công và nhận kết quả. Nền tảng bao phủ các nhóm năng lực chính: soạn và điều phối quy trình (chạy đơn, chạy hàng loạt, đặt lịch, gửi kết quả), tạo và dịch video AI, đánh giá và chỉnh sửa CV, quản lý không gian tài sản và thực thể, trò chuyện AI cùng tác tử đồng hành, gói tháng/credit, cộng đồng, hỗ trợ và quản trị vận hành.

## Tác nhân và use case tổng quát

Hệ thống phân tách ba tác nhân người dùng độc lập khớp với mô hình xác thực (`app_user.role` và trạng thái chưa đăng nhập):

- **Khách** — người dùng chưa đăng nhập: đăng ký/đăng nhập/khôi phục tài khoản, xem liên kết chia sẻ quy trình công khai (`/w/{khóa}`), hồ sơ cộng đồng công khai (`/u/{tên}`), bài hướng dẫn và giao diện đăng nhập theo mùa.
- **Thành viên** — tài khoản `MEMBER` đã đăng nhập: sử dụng toàn bộ năng lực sáng tạo và vận hành cá nhân (soạn/chia sẻ/khám phá quy trình, chạy đơn/lô/lịch/phê duyệt, tạo và dịch video AI, đánh giá và chỉnh sửa CV, quản lý không gian/tài sản/thực thể/thùng rác, trò chuyện AI và tác tử, quản lý gói/credit, cộng đồng/thông báo/hồ sơ/2FA/MCP/PAT, gửi yêu cầu hỗ trợ).
- **Quản trị viên** — tài khoản quản trị theo vai trò và quyền RBAC: đăng nhập/quản lý phiên, tiếp nhận và xử lý yêu cầu hỗ trợ, quản lý người dùng/vai trò/quyền/kiểm toán, vận hành lượt chạy/tác vụ media/kiểm duyệt/cấu hình nền tảng/danh mục AI, quản lý thanh toán/điều chỉnh credit/đối soát/nội dung CMS/xu hướng.

### Sơ đồ UML Use Case tổng quát

![Use case tổng quát Flow-Cortex](diagrams/images/use-case.svg)

[Nguồn PlantUML](diagrams/source/use-case.puml)

### Sơ đồ tóm tắt (Mermaid)

```mermaid
flowchart LR
    Guest["Khách"] --> Auth(["Đăng ký, đăng nhập và quản lý phiên"])
    Guest --> Public(["Xem nội dung công khai"])

    Member["Thành viên"] --> Auth
    Member --> WfDesign(["Soạn, phiên bản hóa, chia sẻ và khám phá quy trình"])
    Member --> WfRun(["Thực thi, chạy lô, đặt lịch, phê duyệt và gửi kết quả"])
    Member --> Video(["Tạo và dịch video AI"])
    Member --> CV(["Đánh giá và chỉnh sửa CV"])
    Member --> Asset(["Quản lý không gian, tài sản, thực thể và thùng rác"])
    Member --> Chat(["Trò chuyện AI và tác tử đồng hành"])
    Member --> Credit(["Quản lý gói, nạp và theo dõi credit"])
    Member --> Social(["Cộng đồng, thông báo, hồ sơ và MCP/PAT"])
    Member --> Support(["Gửi, tiếp nhận và xử lý yêu cầu hỗ trợ"])

    Admin["Quản trị viên"] --> Auth
    Admin --> Support
    Admin --> Rbac(["Quản lý người dùng, vai trò, quyền và kiểm toán"])
    Admin --> Ops(["Vận hành lượt chạy, media, kiểm duyệt, cấu hình và danh mục AI"])
    Admin --> FinanceCms(["Quản lý thanh toán, credit, đối soát, nội dung và xu hướng"])
```

> **Lưu ý về cờ tính năng (feature flag):** Sơ đồ biểu diễn đồng nhất mọi năng lực đã triển khai trong mã nguồn. Một số năng lực được kiểm soát qua cờ bật/tắt theo môi trường (như `FLOWCORTEX_CV_CHECK_ENABLED`, `FLOWCORTEX_CV_STUDIO_ENABLED`, `FLOWCORTEX_WORKFLOW_SCHEDULES_ENABLED`, cờ `community`, `trash`, kênh gửi kết quả Telegram/email/Slack, tạo video theo kịch bản cảnh, nạp credit VietQR mô phỏng ở profile `dev`). Xem điều kiện bật chi tiết tại [mục lục đặc tả](README.md) và [Công tắc tính năng](features/platform-settings/README.md).

### Nhóm đặc tả đại diện

- **Tài khoản, bảo mật & hồ sơ:** [Tài khoản và xác thực](features/accounts/README.md) (`UC-AUTH-01` đến `UC-AUTH-04`), [Giao diện đăng nhập theo mùa](features/auth-seasonal-look/README.md), [Thanh toán, thông báo, tích hợp và tài liệu](features/account-system/README.md).
- **Quy trình & điều phối:** [Trình soạn quy trình](features/workflow-builder/README.md), [Phiên bản](features/workflow-versions/README.md), [Lưu và sao chép](features/workflow-bookmark-fork/README.md), [Chia sẻ và đánh giá](features/workflow-sharing-reviews/README.md), [Khám phá quy trình](features/marketplace/README.md), [Lượt chạy và phê duyệt](features/run-history/README.md), [Chạy hàng loạt](features/batch-runs/README.md), [Lịch chạy](features/workflow-schedules/README.md), [Thử lại và chạy tiếp](features/run-resume/README.md), [Gửi kết quả](features/workflow-delivery/README.md).
- **Luồng AI chuyên biệt:** [Tạo video quảng cáo](features/ad-video/README.md) (`UC-AV-01`), [Video theo kịch bản cảnh](features/composed-video/README.md), [Dịch video tiếng Trung](features/video-translation/README.md) (`UC-VT-01`), [Check CV](features/check-cv/README.md) (`UC-CV-01`, `UC-CV-02`).
- **Dữ liệu, trò chuyện, credit & cộng đồng:** [Kho, Thực thể và AI](features/data-assets-ai/README.md), [Thùng rác](features/member-trash/README.md), [Trò chuyện](features/member-chat/README.md), [Mô hình chat và sổ sử dụng](features/chat-models/README.md), [Sổ credit](features/credits/README.md), [Nạp credit](features/credit-topup/README.md), [Bảng giá gói tháng](features/plan-catalogue/README.md), [Cộng đồng](features/community/README.md), [Thông báo](features/communications/README.md), [Hỗ trợ](features/support/README.md).
- **Quản trị & vận hành:** [Quyền và kiểm toán](features/access-management/README.md), [Bảng điều khiển vận hành](features/workflow-operations/README.md), [Theo dõi tác vụ media](features/media-jobs/README.md), [Rà soát thanh toán](features/payment-management/README.md), [Quản trị nội dung](features/content-management/README.md), [Danh mục và thẻ xu hướng](features/trend/README.md), [Công tắc tính năng](features/platform-settings/README.md), [Kết nối dịch vụ ngoài](features/integrations/README.md).

Điều kiện bắt đầu, kết quả và hành vi khi lỗi nằm trong đặc tả của từng tính năng. Xem [mục lục](README.md) để tra cứu đầy đủ 43 nhóm đặc tả.

## Phạm vi và điều kiện kiểm chứng

| Nhu cầu | Điều kiện kết thúc hoặc ngoại lệ | Đặc tả |
|---|---|---|
| Thành viên tổ chức dữ liệu và trò chuyện | Phân biệt tệp trong kho, thực thể và lịch sử hội thoại. Kiểm tra quyền khi đọc lại. | [Kho](features/data-assets-ai/README.md), [chat](features/member-chat/README.md) |
| Chủ quy trình điều phối nhiều lượt | Xem kết quả từng lượt, xử lý bước chờ duyệt và kiểm tra lần tiếp tục. | [Chạy lô](features/batch-runs/README.md), [tiếp tục](features/run-resume/README.md) |
| Thành viên thanh toán, quản trị viên kiểm tra | Đối chiếu trạng thái đơn với biến động credit. Tách mô phỏng khỏi giao dịch thật. | [Nạp credit](features/credit-topup/README.md), [sổ credit](features/credits/README.md) |
| Nhân viên hỗ trợ xử lý yêu cầu | Kiểm tra quyền đọc và trạng thái yêu cầu theo vai trò. | [Hỗ trợ](features/support/README.md), [quyền](features/access-management/README.md) |

## Yêu cầu phi chức năng

- **Cách ly dữ liệu** — kiểm tra từ chối truy cập chéo thành viên ở API, kể cả khi trình duyệt đã ẩn nút. Xem [ma trận kiểm thử](testing/traceability-matrix.md).
- **Khả năng phục hồi** — theo dõi bước lỗi, hàng chờ và thư chết trước khi thử lại. Xem [cách tiếp tục lượt chạy](features/run-resume/README.md).
- **Hiệu năng và mở rộng** — đo độ trễ và thông lượng theo kịch bản [kiểm thử tải](testing/end-to-end.md), tách thời gian chờ queue khỏi xử lý. Các ngưỡng cảnh báo không đại diện cho SLA hay công suất đã đo.
