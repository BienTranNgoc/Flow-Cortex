# Kiểm thử bảng giá gói tháng

Danh mục ca tiêu biểu cho [UC-PLAN-01](README.md#uc-plan-01--xem-bảng-giá-gói-tháng-và-khuyến-mãi), [UC-PLAN-02](README.md#uc-plan-02--mua-gói-tháng-hoặc-nâng-cấp-gói) và [UC-PLAN-03](README.md#uc-plan-03--kích-hoạt-kỳ-gói-và-cấp-bù-credit-khi-thanh-toán-hoàn-tất). Ghi kết quả theo [hướng dẫn kiểm thử](../../TESTING.md). Liên kết chỉ ra hàm kiểm thử đối chiếu hành vi, không phải kết quả của một lần chạy cụ thể.

## Unit test

### PLAN-UT-01

- **Use case:** UC-PLAN-01
- **Mục tiêu:** Ánh xạ đúng danh sách gói, chu kỳ, chiến dịch khuyến mãi đang chạy và làm tròn phần trăm giảm nửa lên (`HALF_UP`).
- **Điều kiện & dữ liệu:** Dữ liệu đọc từ `CatalogueReader` và phản hồi web slice của `CatalogueController`.
- **Bước:** Gọi đọc bảng giá khi có và không có chiến dịch khuyến mãi đang hiệu lực.
- **Kết quả mong đợi:** Trả đúng danh sách gói, chu kỳ, đối tượng `sale` kèm chiến dịch và phần trăm giảm làm tròn nửa lên.
- **Bằng chứng:** [readPlansMapsTiersAndCycles](../../../backend/modules/billing/src/test/java/com/flowcortex/billing/catalog/CatalogueReaderTest.java#L39) · [aRunningSaleCarriesItsCampaignAndThePercentRoundedHalfUp](../../../backend/modules/billing/src/test/java/com/flowcortex/billing/catalog/CatalogueControllerWebTest.java#L56).

### PLAN-UT-02

- **Use case:** UC-PLAN-03
- **Mục tiêu:** Tính chính xác thời điểm kết thúc kỳ gói sau đúng 1 tháng lịch theo giờ Việt Nam (`Asia/Ho_Chi_Minh`), bao gồm trường hợp tháng ngắn ngày.
- **Điều kiện & dữ liệu:** Các mốc thời điểm bắt đầu ở tháng đủ ngày, ngày cuối tháng dài sang tháng 2/tháng 30 ngày, và mốc sát nửa đêm UTC/Việt Nam.
- **Bước:** Gọi `PlanMonth.after(start)` với từng mốc thời gian.
- **Kết quả mong đợi:** Trả cùng ngày/giờ tháng sau hoặc ngày cuối của tháng ngắn hơn theo múi giờ `Asia/Ho_Chi_Minh`.
- **Bằng chứng:** [theEndIsTheSameDayAndTimeOneMonthLater](../../../backend/modules/billing/src/test/java/com/flowcortex/billing/plan/PlanMonthTest.java#L11) · [aShorterMonthEndsOnItsLastDay](../../../backend/modules/billing/src/test/java/com/flowcortex/billing/plan/PlanMonthTest.java#L16) · [theDayIsTheOneInVietnam](../../../backend/modules/billing/src/test/java/com/flowcortex/billing/plan/PlanMonthTest.java#L22).

## Component test

### PLAN-CT-01

- **Use case:** UC-PLAN-01
- **Mục tiêu:** Hiển thị trang gói theo đúng thứ tự tab đầu tiên, giá niêm yết, giá khuyến mãi, nhãn gói nổi bật, dòng rẻ hơn mỗi credit và đầy đủ hai ngôn ngữ Việt/Anh.
- **Điều kiện & dữ liệu:** Dữ liệu 4 gói có và không có chiến dịch khuyến mãi trên `PlansPage`.
- **Bước:** Render `PlansPage` với từng kịch bản giá và ngôn ngữ.
- **Kết quả mong đợi:** Hiển thị đúng thứ tự gói, giá gạch ngang khi khuyến mãi, nhãn nổi bật và bản dịch tiếng Việt/Anh chính xác.
- **Bằng chứng:** [Thứ tự](../../../frontend/src/features/billing/PlansPage.test.tsx#L61) · [Giá khuyến mãi](../../../frontend/src/features/billing/PlansPage.test.tsx#L78) · [Gói nổi bật](../../../frontend/src/features/billing/PlansPage.test.tsx#L95) · [Không khuyến mãi](../../../frontend/src/features/billing/PlansPage.test.tsx#L106) · [Tiếng Việt](../../../frontend/src/features/billing/PlansPage.test.tsx#L215).

### PLAN-CT-02

- **Use case:** UC-PLAN-01
- **Mục tiêu:** Xử lý đúng các trạng thái tải, tải lỗi có thử lại, đọc lại lỗi vẫn giữ dữ liệu gói cũ, danh sách rỗng và trạng thái thanh toán tắt.
- **Điều kiện & dữ liệu:** Các phản hồi API đang chờ, 500, rỗng và `simulatedTopups: false`.
- **Bước:** Render `PlansPage` cho từng trạng thái phản hồi.
- **Kết quả mong đợi:** Hiện trạng thái tương ứng; khi thanh toán tắt vẫn hiển thị bảng giá và vô hiệu hóa nút mua («Sắp mở bán»).
- **Bằng chứng:** [Đang tải](../../../frontend/src/features/billing/PlansPage.test.tsx#L229) · [Đọc lại lỗi vẫn giữ gói](../../../frontend/src/features/billing/PlansPage.test.tsx#L243) · [Tải lỗi](../../../frontend/src/features/billing/PlansPage.test.tsx#L257) · [Rỗng](../../../frontend/src/features/billing/PlansPage.test.tsx#L268) · [Thanh toán tắt](../../../frontend/src/features/billing/PlansPage.test.tsx#L274).

### PLAN-CT-03

- **Use case:** UC-PLAN-01
- **Mục tiêu:** Hiển thị nút «Nâng cấp» đúng vị trí (header trên màn rộng, ngăn điều hướng trên màn hẹp), đúng phần trăm giảm và ẩn khi ở gói cao nhất hoặc tính năng tắt.
- **Điều kiện & dữ liệu:** Trạng thái gói hiện tại, dữ liệu khuyến mãi, kích thước màn hình và cờ tính năng.
- **Bước:** Render thành phần điều hướng cho các tổ hợp gói, khuyến mãi và kích thước màn hình.
- **Kết quả mong đợi:** Ẩn nút ở gói cao nhất hoặc khi cờ tắt; hiện nút không có phần trăm nếu đọc danh sách lỗi; bố trí đúng theo bề rộng màn hình.
- **Bằng chứng:** [Header](../../../frontend/src/features/billing/planEntryPoints.test.tsx#L64) · [Gói cao nhất](../../../frontend/src/features/billing/planEntryPoints.test.tsx#L76) · [Không có phần trăm](../../../frontend/src/features/billing/planEntryPoints.test.tsx#L98) · [Tính năng tắt](../../../frontend/src/features/billing/planEntryPoints.test.tsx#L111) · [Màn rộng](../../../frontend/src/features/billing/planEntryPoints.test.tsx#L132) · [Màn hẹp](../../../frontend/src/features/billing/planEntryPoints.test.tsx#L141).

### PLAN-CT-04

- **Use case:** UC-PLAN-01
- **Mục tiêu:** Hiển thị dải khuyến mãi theo giờ Việt Nam, lưu trạng thái đóng theo chiến dịch (kể cả khi `localStorage` bị chặn) và ẩn ở trình dựng workflow, chat hoặc khi cờ tắt.
- **Điều kiện & dữ liệu:** Chiến dịch khuyến mãi đang chạy, trạng thái `localStorage` bình thường hoặc ném lỗi, và các tuyến khác nhau.
- **Bước:** Render dải khuyến mãi, bấm đóng, mở lại ở chiến dịch đó và kiểm tra trên các màn hình đặc biệt.
- **Kết quả mong đợi:** Hiện đúng tên chiến dịch, mức giảm và ngày cuối theo giờ Việt Nam; nhớ trạng thái đóng theo chiến dịch; ẩn ở trình dựng workflow, chat và khi thanh toán tắt.
- **Bằng chứng:** [Nội dung](../../../frontend/src/features/billing/planEntryPoints.test.tsx#L170) · [Giờ Việt Nam](../../../frontend/src/features/billing/planEntryPoints.test.tsx#L184) · [Đóng](../../../frontend/src/features/billing/planEntryPoints.test.tsx#L191) · [Chặn lưu trữ](../../../frontend/src/features/billing/planEntryPoints.test.tsx#L215) · [Trình dựng và chat](../../../frontend/src/features/billing/planEntryPoints.test.tsx#L231) · [Không hiện khi tắt](../../../frontend/src/features/billing/planEntryPoints.test.tsx#L245).

### PLAN-CT-05

- **Use case:** UC-PLAN-01
- **Mục tiêu:** Điều hướng đúng lối vào từ lời từ chối thiếu credit và tab thanh toán tùy theo thành viên đang có gói, chưa có gói hay thiếu cờ tính năng.
- **Điều kiện & dữ liệu:** Trạng thái có gói/chưa có gói và cờ `credits`/`simulatedTopups`.
- **Bước:** Kiểm tra các điểm vào thanh toán trong `topupEntryPoints.test.tsx`.
- **Kết quả mong đợi:** Chưa có gói dẫn tới trang gói, đang có gói dẫn tới trang nạp, thiếu một trong hai cờ thì ẩn lối vào mua.
- **Bằng chứng:** [Đang có gói](../../../frontend/src/features/billing/topupEntryPoints.test.tsx#L30) · [Chưa có gói](../../../frontend/src/features/billing/topupEntryPoints.test.tsx#L52) · [Thiếu một cờ](../../../frontend/src/features/billing/topupEntryPoints.test.tsx#L61).

### PLAN-CT-06

- **Use case:** UC-PLAN-01
- **Mục tiêu:** Bảo đảm hai bộ chuỗi giao diện tiếng Việt và tiếng Anh có cùng đầy đủ khóa dịch.
- **Điều kiện & dữ liệu:** Bộ tệp ngôn ngữ frontend `vi` và `en`.
- **Bước:** Chạy kiểm tra đối xứng khóa chuỗi.
- **Kết quả mong đợi:** Không thiếu hoặc thừa khóa giữa hai ngôn ngữ.
- **Bằng chứng:** [Bộ chuỗi](../../../frontend/src/locales/parity.test.ts).

### PLAN-CT-07

- **Use case:** UC-PLAN-02
- **Mục tiêu:** Kiểm tra toàn bộ hành trình mua gói mới, mở đơn ngay từ gói Miễn phí, xử lý khi đã có đơn mở khác, xem thẻ «Gói hiện tại», sang trang xác nhận nâng cấp `/billing/plans/upgrade/{planId}`, mở hộp thoại giải thích khi chọn gói thấp hơn và chặn mua khi không đọc được gói hiện tại.
- **Điều kiện & dữ liệu:** Thành viên ở gói Miễn phí hoặc đang có gói trả phí trên `PlansPage` và `UpgradePlanPage`.
- **Bước:** Thao tác mua gói, xử lý xung đột đơn mở, điều hướng sang trang xác nhận nâng cấp và thử các trường hợp không áp dụng.
- **Kết quả mong đợi:** Trang xác nhận chỉ mở đơn khi bấm nút thanh toán và chuyển về trang gói với trường hợp không hợp lệ; gói thấp hơn chỉ giải thích không tính tiền.
- **Bằng chứng:** [Gói Miễn phí](../../../frontend/src/features/billing/PlansPage.test.tsx#L117) · [Mở đơn ngay](../../../frontend/src/features/billing/PlansPage.test.tsx#L129) · [Đang có đơn khác](../../../frontend/src/features/billing/PlansPage.test.tsx#L140) · [Thẻ gói hiện tại](../../../frontend/src/features/billing/PlansPage.test.tsx#L163) · [Sang trang xác nhận](../../../frontend/src/features/billing/PlansPage.test.tsx#L177) · [Gói thấp hơn](../../../frontend/src/features/billing/PlansPage.test.tsx#L187) · [Không đọc được gói](../../../frontend/src/features/billing/PlansPage.test.tsx#L203) · [Trang xác nhận](../../../frontend/src/features/billing/UpgradePlanPage.test.tsx#L46) · [Chuyển về trang gói](../../../frontend/src/features/billing/UpgradePlanPage.test.tsx#L61).

### PLAN-CT-08

- **Use case:** UC-PLAN-03
- **Mục tiêu:** Màn hình thanh toán và lịch sử hiển thị chính xác các trạng thái đơn gói: chờ tiền, đã nhận tiền đang xử lý, đã kích hoạt khi credit vào ví, kỳ đã kết thúc, khoản chờ kiểm tra và tạo đơn mới khi đang có gói.
- **Điều kiện & dữ liệu:** Phản hồi trạng thái đơn gói và lịch sử giao dịch trên `planPayment.test.tsx` và `topupHistory.test.tsx`.
- **Bước:** Render màn hình chi tiết đơn thanh toán và lịch sử với từng trạng thái của kỳ gói và credit.
- **Kết quả mong đợi:** Chỉ báo «Đã kích hoạt» khi kỳ đang chạy và đã cấp credit; hiển thị đúng trạng thái chờ kiểm tra cho khoản `plan_not_applicable`.
- **Bằng chứng:** [Chờ tiền](../../../frontend/src/features/billing/planPayment.test.tsx#L50) · [Đang xử lý](../../../frontend/src/features/billing/planPayment.test.tsx#L60) · [Đã kích hoạt](../../../frontend/src/features/billing/planPayment.test.tsx#L73) · [Kỳ đã kết thúc](../../../frontend/src/features/billing/planPayment.test.tsx#L90) · [Chờ kiểm tra](../../../frontend/src/features/billing/planPayment.test.tsx#L126) · [Tạo đơn mới khi đang có gói](../../../frontend/src/features/billing/planPayment.test.tsx#L97) · [Chi tiết khoản chờ kiểm tra](../../../frontend/src/features/billing/topupHistory.test.tsx#L97).

## Integration test

### PLAN-IT-01

- **Use case:** UC-PLAN-01
- **Mục tiêu:** Dữ liệu khởi tạo trong DB và tuyến công khai `GET /api/v1/billing/plans` trả đúng 4 gói theo thứ tự, giá, credit, bản chữ hai ngôn ngữ và chỉ gói Nâng cao được đánh dấu nổi bật.
- **Điều kiện & dữ liệu:** PostgreSQL đã chạy đủ migration catalogue.
- **Bước:** Đọc qua `CatalogueReader` và gọi HTTP ẩn danh `GET /api/v1/billing/plans`.
- **Kết quả mong đợi:** Khớp chính xác 4 gói, giá, credit, mô tả Việt/Anh và `popular = true` chỉ ở `advanced`.
- **Bằng chứng:** [theSeededTiersCarryXoodPricesCreditsAndCopy](../../../backend/boot/app/src/test/java/com/flowcortex/app/billing/PlanCatalogueIT.java#L120) · [anAnonymousCallerReadsTheSeededPlans](../../../backend/boot/app/src/test/java/com/flowcortex/app/billing/CatalogueEndpointIT.java#L43).

### PLAN-IT-02

- **Use case:** UC-PLAN-01
- **Mục tiêu:** Quy tắc khuyến mãi tính đúng cả hai đầu thời điểm `starts_at` và `ends_at`, bỏ qua giá khuyến mãi lớn hơn hoặc bằng giá niêm yết, và chọn giá thấp nhất rồi đến `slug` khi nhiều chiến dịch trùng nhau.
- **Điều kiện & dữ liệu:** Chiến dịch `hs2026` và chiến dịch bổ sung trong giao dịch hoàn tác.
- **Bước:** Đọc bảng giá tại các mốc biên thời gian và khi thêm chiến dịch trùng khung giờ.
- **Kết quả mong đợi:** Chiến dịch hiệu lực chính xác trong đoạn đóng `[starts_at, ends_at]` và tuân thủ đúng quy tắc chọn giá.
- **Bằng chứng:** [theHolidaySaleRunsFromItsFirstToItsLastInstant](../../../backend/boot/app/src/test/java/com/flowcortex/app/billing/PlanCatalogueIT.java#L164) · [aSaleAtOrAboveItsListPriceIsIgnored](../../../backend/boot/app/src/test/java/com/flowcortex/app/billing/PlanCatalogueIT.java#L179) · [ofTwoRunningCampaignsTheLowestPriceWinsThenTheSlug](../../../backend/boot/app/src/test/java/com/flowcortex/app/billing/PlanCatalogueIT.java#L193).

### PLAN-IT-03

- **Use case:** UC-PLAN-01
- **Mục tiêu:** Cơ sở dữ liệu từ chối mọi dòng catalogue không hợp lệ (chu kỳ sai, giá âm, trùng gói nổi bật, thời gian khuyến mãi rỗng hoặc khóa ngoại không tồn tại).
- **Điều kiện & dữ liệu:** 16 câu lệnh chèn/cập nhật vi phạm ràng buộc trên bảng catalogue.
- **Bước:** Thực thi từng câu lệnh trong giao dịch hoàn tác.
- **Kết quả mong đợi:** Mọi câu lệnh đều bị từ chối với `DataIntegrityViolationException`.
- **Bằng chứng:** [theDatabaseRefusesAnInvalidRow](../../../backend/boot/app/src/test/java/com/flowcortex/app/billing/PlanCatalogueIT.java#L266).

### PLAN-IT-04

- **Use case:** UC-PLAN-02
- **Mục tiêu:** Mở đơn gói lấy đúng giá khuyến mãi/niêm yết và credit từ catalogue, giữ nguyên giá khi khuyến mãi kết thúc, từ chối gói Miễn phí/lạ (`404`), từ chối gói đang chạy hoặc thấp hơn (`409`), và dùng chung quy tắc một đơn mở với nạp credit.
- **Điều kiện & dữ liệu:** Thành viên ở gói Miễn phí hoặc đang chạy gói, chiến dịch khuyến mãi đang chạy sau đó kết thúc.
- **Bước:** Gọi `POST /api/v1/billing/plan-orders` cho từng tình huống.
- **Kết quả mong đợi:** Đơn lưu đúng giá/credit, không đổi khi khuyến mãi hết, trả đúng mã lỗi `404`/`409` và chặn mở đồng thời hai đơn.
- **Bằng chứng:** [aPlanOrderTakesTheSalePriceAndCreditsFromTheCatalogue](../../../backend/boot/app/src/test/java/com/flowcortex/app/billing/PlanPurchaseIT.java#L61) · [anOpenOrderKeepsItsPriceWhenTheSaleEnds](../../../backend/boot/app/src/test/java/com/flowcortex/app/billing/PlanPurchaseIT.java#L82) · [freeAndUnknownPlansAreNotFoundAndStoreNothing](../../../backend/boot/app/src/test/java/com/flowcortex/app/billing/PlanPurchaseIT.java#L94) · [theRunningPlanAndLowerOnesAreRefusedUntilThePeriodEnds](../../../backend/boot/app/src/test/java/com/flowcortex/app/billing/PlanPurchaseIT.java#L107) · [onlyOneOrderIsOpenAcrossPlansAndTopUps](../../../backend/boot/app/src/test/java/com/flowcortex/app/billing/PlanPurchaseIT.java#L129).

### PLAN-IT-05

- **Use case:** UC-PLAN-03
- **Mục tiêu:** Đơn gói đã trả khởi tạo đúng 1 kỳ 1 tháng và cộng credit đúng 1 lần; nâng cấp kết thúc sớm kỳ cũ và chuyển tiếp credit chưa dùng; khoản không còn áp dụng được đưa vào `payment_review` (`plan_not_applicable`); trả muộn và hai khoản đồng thời vẫn giữ đúng 1 kỳ chạy; bảo toàn quyền riêng tư và điều kiện có gói khi nạp thêm credit.
- **Điều kiện & dữ liệu:** Các đơn gói đã tạo, giả lập thông báo thanh toán VietQR theo từng kịch bản biên và đồng thời.
- **Bước:** Gửi xác nhận thanh toán cho đơn gói mới, nâng cấp, đơn hết hạn trả muộn, hai đơn cùng lúc và kiểm tra truy cập từ thành viên khác.
- **Kết quả mong đợi:** Kỳ gói, số dư ví, bản ghi `payment_review` và quyền riêng tư đều khớp đặc tả.
- **Bằng chứng:** [aPaidOrderStartsOnePlanForOneMonthAndAddsItsCreditsOnce](../../../backend/boot/app/src/test/java/com/flowcortex/app/billing/PlanPurchaseIT.java#L146) · [anUpgradeEndsTheRunningPeriodAndCarriesUnspentPlanCredit](../../../backend/boot/app/src/test/java/com/flowcortex/app/billing/PlanPurchaseIT.java#L168) · [moneyForAPlanThatNoLongerFitsIsKeptForAPersonAndChangesNothing](../../../backend/boot/app/src/test/java/com/flowcortex/app/billing/PlanPurchaseIT.java#L187) · [anExpiredOrderPaidLateStartsThePlanWhenNoneRuns](../../../backend/boot/app/src/test/java/com/flowcortex/app/billing/PlanPurchaseIT.java#L220) · [twoPlanPaymentsAtOnceLeaveOneRunningPlan](../../../backend/boot/app/src/test/java/com/flowcortex/app/billing/PlanPurchaseIT.java#L236) · [anotherMemberSeesNeitherThePlanOrderNorThePlan](../../../backend/boot/app/src/test/java/com/flowcortex/app/billing/PlanPurchaseIT.java#L364) · [aTopUpNeedsARunningPlanButAnOrderOpenedDuringOneIsStillCredited](../../../backend/boot/app/src/test/java/com/flowcortex/app/billing/PlanPurchaseIT.java#L377).

## Nghiệm thu thủ công

### PLAN-MT-01

- **Use case:** UC-PLAN-01, UC-PLAN-02
- **Trạng thái:** Chưa tự động hóa (nghiệm thu giao diện đáp ứng và trợ năng).
- **Mục tiêu:** Xác nhận hiển thị bảng giá, dải khuyến mãi và nút «Nâng cấp» chuẩn xác ở bề rộng 375 px và màn rộng, hai giao diện sáng/tối, hai ngôn ngữ Việt/Anh và thao tác bàn phím/trình đọc màn hình.
- **Điều kiện & dữ liệu:** Môi trường bật `credits` và `simulatedTopups` cùng chiến dịch khuyến mãi đang chạy.
- **Bước:** Mở `/billing/plans` và các trang có header/dải khuyến mãi trên mobile (375 px) và desktop, chuyển theme sáng/tối, chuyển ngôn ngữ và duyệt bằng bàn phím.
- **Kết quả mong đợi:** Không cuộn ngang, header vẫn dính khi có dải khuyến mãi, trình đọc màn hình đọc đầy đủ tên chiến dịch và mức giảm.
