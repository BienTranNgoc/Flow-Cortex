# Kiểm thử bảng giá gói tháng

Ca tiêu biểu cho [đặc tả bảng giá](README.md). Ghi kết quả theo [hướng dẫn kiểm thử](../../TESTING.md). Liên kết chỉ ra test kiểm tra điều gì, không phải kết quả của một lần chạy.

## Integration

- **PLAN-IT-01 · Catalogue.** Bốn gói đúng thứ tự, giá, credit, bản chữ hai ngôn ngữ, chỉ Nâng cao nổi bật. [theSeededTiersCarryXoodPricesCreditsAndCopy](../../../backend/boot/app/src/test/java/com/flowcortex/app/billing/PlanCatalogueIT.java#L120) · [anAnonymousCallerReadsTheSeededPlans](../../../backend/boot/app/src/test/java/com/flowcortex/app/billing/CatalogueEndpointIT.java#L43)
- **PLAN-IT-02 · Khuyến mãi.** Đúng từ thời điểm đầu đến thời điểm cuối; giá không thấp hơn niêm yết bị bỏ; hai chiến dịch lấy giá thấp nhất rồi đến `slug`. [theHolidaySaleRunsFromItsFirstToItsLastInstant](../../../backend/boot/app/src/test/java/com/flowcortex/app/billing/PlanCatalogueIT.java#L164) · [aSaleAtOrAboveItsListPriceIsIgnored](../../../backend/boot/app/src/test/java/com/flowcortex/app/billing/PlanCatalogueIT.java#L179) · [ofTwoRunningCampaignsTheLowestPriceWinsThenTheSlug](../../../backend/boot/app/src/test/java/com/flowcortex/app/billing/PlanCatalogueIT.java#L193)
- **PLAN-IT-03 · Ràng buộc DB.** Dòng không hợp lệ bị từ chối. [theDatabaseRefusesAnInvalidRow](../../../backend/boot/app/src/test/java/com/flowcortex/app/billing/PlanCatalogueIT.java#L266)

## Unit

- **PLAN-UT-01 · Đọc và trả lời.** Gói, chu kỳ, khuyến mãi và phần trăm làm tròn nửa lên. [readPlansMapsTiersAndCycles](../../../backend/modules/billing/src/test/java/com/flowcortex/billing/catalog/CatalogueReaderTest.java#L39) · [aRunningSaleCarriesItsCampaignAndThePercentRoundedHalfUp](../../../backend/modules/billing/src/test/java/com/flowcortex/billing/catalog/CatalogueControllerWebTest.java#L56)

## Component (màn hình)

Các ca này thuộc bộ test frontend trong `frontend/`.

- **PLAN-CT-01 · Trang gói.** Tab đầu và liên kết nạp, giá khuyến mãi, nhãn nổi bật, dòng rẻ hơn mỗi credit, nút bị khóa, hai ngôn ngữ. [Thứ tự và liên kết](../../../frontend/src/features/billing/PlansPage.test.tsx#L29) · [Giá khuyến mãi](../../../frontend/src/features/billing/PlansPage.test.tsx#L49) · [Gói nổi bật](../../../frontend/src/features/billing/PlansPage.test.tsx#L64) · [Không khuyến mãi](../../../frontend/src/features/billing/PlansPage.test.tsx#L75) · [Nút](../../../frontend/src/features/billing/PlansPage.test.tsx#L86) · [Tiếng Việt](../../../frontend/src/features/billing/PlansPage.test.tsx#L98)
- **PLAN-CT-02 · Trạng thái trang.** Đang tải, tải lỗi và thử lại, danh sách rỗng, thanh toán tắt. [Đang tải](../../../frontend/src/features/billing/PlansPage.test.tsx#L112) · [Đọc lại lỗi vẫn giữ gói](../../../frontend/src/features/billing/PlansPage.test.tsx#L126) · [Tải lỗi](../../../frontend/src/features/billing/PlansPage.test.tsx#L140) · [Rỗng](../../../frontend/src/features/billing/PlansPage.test.tsx#L151) · [Thanh toán tắt](../../../frontend/src/features/billing/PlansPage.test.tsx#L157)
- **PLAN-CT-03 · Nút «Nâng cấp».** Header và ngăn điều hướng, có và không có phần trăm, đọc lỗi, tính năng tắt. [Header](../../../frontend/src/features/billing/planEntryPoints.test.tsx#L64) · [Không có phần trăm](../../../frontend/src/features/billing/planEntryPoints.test.tsx#L86) · [Tính năng tắt](../../../frontend/src/features/billing/planEntryPoints.test.tsx#L99) · [Màn rộng](../../../frontend/src/features/billing/planEntryPoints.test.tsx#L120) · [Màn hẹp](../../../frontend/src/features/billing/planEntryPoints.test.tsx#L129)
- **PLAN-CT-04 · Dải khuyến mãi.** Nội dung, giờ Việt Nam, đóng theo chiến dịch, trình duyệt chặn lưu trữ, màn không hiện. [Nội dung](../../../frontend/src/features/billing/planEntryPoints.test.tsx#L158) · [Giờ Việt Nam](../../../frontend/src/features/billing/planEntryPoints.test.tsx#L172) · [Đóng](../../../frontend/src/features/billing/planEntryPoints.test.tsx#L179) · [Chặn lưu trữ](../../../frontend/src/features/billing/planEntryPoints.test.tsx#L201) · [Trình dựng và chat](../../../frontend/src/features/billing/planEntryPoints.test.tsx#L217) · [Không hiện khi tắt](../../../frontend/src/features/billing/planEntryPoints.test.tsx#L231)
- **PLAN-CT-05 · Tab và lời từ chối.** [Đủ hai cờ](../../../frontend/src/features/billing/topupEntryPoints.test.tsx#L29) · [Thiếu một cờ](../../../frontend/src/features/billing/topupEntryPoints.test.tsx#L73)
- **PLAN-CT-06 · Chuỗi.** Hai ngôn ngữ có cùng bộ chuỗi. [Bộ chuỗi](../../../frontend/src/locales/parity.test.ts)

## Thủ công

- **PLAN-MT-01.** Thử ở 375 px và màn rộng, hai giao diện sáng tối, hai ngôn ngữ, không cuộn ngang; header vẫn dính khi có dải; thử bằng bàn phím và trình đọc màn hình. Chưa thực hiện.
