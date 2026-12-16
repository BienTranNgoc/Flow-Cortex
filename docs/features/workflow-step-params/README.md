# Lược đồ tham số của bước workflow

Thành viên và trình dựng workflow đọc từ `GET /api/v1/step-types` danh sách mọi loại bước, kèm các tham số mỗi loại nhận, các model và tier có thể ghim, và bảng giá. Khi sửa bước, backend kiểm tra cấu hình theo lược đồ, kiểm tra model hoặc tier được ghim, và khóa loại của bước đã lưu. Admin gắn tier cho dòng model trong catalog.

Trạng thái: đã có mã backend, admin và test. Các test tích hợp (`StepTypesIT`, `StepEditLockIT`, `ModelCatalogAdminIT`) chỉ chạy trong CI. Lược đồ chưa có trong giao diện thành viên: trình dựng workflow (`workflow-builder`) là bên đọc.

## Đọc danh sách loại bước

`GET /api/v1/step-types` (`operationId: getStepTypes`) cần đăng nhập, không có token trả `401`. Thân là mảng JSON thường (không phân trang), gồm mọi loại bước đã đăng ký cộng hai loại bước của người (39 mục), sắp theo thứ tự chuỗi tự nhiên (chữ hoa trước chữ thường, nên `APPROVAL_CHECKPOINT` đứng đầu). Không khóa nào bị bỏ: trường không áp dụng là `null`, danh sách không áp dụng là `[]`.

Mỗi mục `StepTypeResponse`:

| Khóa | Nội dung |
|---|---|
| `type` | Loại bước. |
| `schema` | `declared`, `closed`, `fields`. `fields` rỗng khi loại bước chưa khai báo. |
| `schema.fields[]` | `key`, `kind` (`text`, `integer`, `number`, `boolean`, `choice`, `list`, `map`, `object`, `json`), `required`, `choices`, `min`, `max`, `maxLength`, `maxItems`, `default`, `closed`, `fields` (lồng khi `kind` là `object`). |
| `pin` | `models[]` (`modelKey`, `providerKey`, `vendorLabel`, `makerLabel`, `tier`, sắp theo `modelKey`) và `tiers[]` (theo thứ tự `cheap`, `standard`, `premium`, `vn_native`, chỉ những tier mà một model đang chạy được mang). |
| `prices` | `null` khi credit tắt. Ngược lại: `estimatorKind` (`rate_card`, `free`, `mc`, `none`), `creditsPerRun` (số nguyên hoặc `null`) và `rows[]` (`unit`, `providerKey`, `modelKey`, `dimensions`, `creditsPerUnit` đã cộng markup, `charged`). |

- `default` là giá trị vô hướng JSON hoặc `null` (kiểu sinh ra là `unknown`). Giá trị mặc định chỉ để hiển thị; việc kiểm tra không tự điền.
- Bảy loại có lược đồ khai báo: `workflow.call`, `connector.call`, `drive.read`, `iterate`, `fetch_video`, `qa.review`, `llm.text`. Các loại còn lại `declared: false`. Lược đồ của bảy loại này không từ chối thêm gì so với quy tắc của loại đó; giá trị của nó là hợp đồng công khai.
- `iterate` công bố `child.type` đã thu hẹp về tập loại con mà bộ thực thi đang chấp nhận.
- Bảng giá liệt kê mọi dòng đang hiệu lực kể cả biến thể model và chiều (`dimensions`). Dòng `charged` là dòng mà đường tính phí dùng hôm nay (đơn vị và nhà cung cấp của ánh xạ giá, không model, không chiều); `creditsPerRun` là số credit cả lượt theo số lượng mặc định của đơn vị, làm tròn lên, tối thiểu 1 (`0` với `free`, `null` với `mc`, `none` hoặc khi không có dòng `charged`). Dòng có `modelKey` rỗng là giá mặc định của loại bước; model ghim tìm giá bằng cặp `providerKey` và `modelKey`.
- Một dòng model chỉ vào `pin.models` khi đã bật và không ở trạng thái `not_implemented`. Khi `model-registry-descriptors-part2` vào nhánh gốc, bộ đọc `CapabilityModelsReader` được siết theo hàm "chạy được" của nó mà không đổi chữ ký.

## Kiểm tra tham số khi lưu bước

Thứ tự khi tạo, thêm, sửa hoặc nhập bước: quy tắc riêng của loại bước chạy trước, sau đó `ParamContract` chạy theo lược đồ. Lỗi đầu tiên thành thông báo `steps[i].config` của phản hồi `400`, có dạng `<đường dẫn>: <MÃ> <chi tiết>` hoặc đúng câu của quy tắc loại bước. Giá trị gửi lên không bao giờ được lặp lại trong thông báo.

Mã quy tắc, theo thứ tự trên mỗi trường (khớp đầu tiên thắng): `UNKNOWN_KEY` (chỉ với đối tượng đóng), `REQUIRED`, `WRONG_TYPE` (chi tiết: `integer`, `text`, `number`, `boolean`, `list`, `map` hoặc `object`), `NOT_IN_LIST` (kèm danh sách lựa chọn), `OUT_OF_RANGE` (`1..5`, `at least n` hoặc `at most n`), `TOO_LONG` (`max n`, đếm theo code point), `TOO_MANY` (`max n`). Khóa `model` và `tier` ở cấp trên cùng không bao giờ là `UNKNOWN_KEY`. Khi khởi động, `StepParamSchemas` từ chối lược đồ khai báo `model` hoặc `tier`, trường `choice` không có lựa chọn, `min` lớn hơn `max` hoặc giá trị mặc định nằm ngoài giới hạn.

## Ghim model hoặc tier

Cấu hình bước có thể mang khóa `model` hoặc `tier` ở cấp trên cùng, không mang cả hai. `StepPins` chỉ phán xét khi một lần ghi **đổi** ghim: ghim đã lưu mà gửi lại nguyên vẹn vẫn lưu được, kể cả khi model đã bị tắt. Mã lỗi, ở khóa `steps[i].config`:

- `model: MODEL_NOT_RUNNABLE (k1, k2)` — model không có trong các dòng đang chạy được; chi tiết liệt kê các khóa chạy được.
- `model: NO_RUNNABLE_MODELS` — loại bước không có dòng model nào chạy được.
- `tier: TIER_NOT_OFFERED (t1, t2|none)` — không dòng chạy được nào mang tier đó.
- `model, tier: BOTH_PINS (...)` — gửi cả hai khóa.
- `<khóa>: NOT_TEXT` — giá trị ghim không phải chuỗi.

Giá trị `null` của khóa ghim được coi là không ghim. Ghim bên trong cấu hình con của `iterate` chưa được phán xét.

**Định tuyến ghim khi chạy.** Bước [`llm.text`](../llm-text/README.md) ghi đè `routesModel() = true` và tôn trọng cả `model` lẫn `tier` qua `ModelCatalog.resolve(ModelResolveRequest)` ở cả lớp chặn đầu lượt chạy (`CatalogRunStartGuard`, `CreditRunStartGuard`) lẫn lúc thực thi (`LlmTextStepExecutor`). Các loại bước văn bản cũ (`translate`, v.v.) vẫn giữ `routesModel() = false` (chưa định tuyến theo ghim).

## Khóa loại của bước đã lưu

`updateStep` nhận thêm `type` tùy chọn. Gửi loại khác với loại đã lưu trả `422` `CAPABILITY_LOCKED` với `errors.type`; đổi `child.type` của bước `iterate` trả `422` `CAPABILITY_LOCKED` với `errors.config`. Gửi lại đúng loại đã lưu kèm đổi tên vẫn lưu được. Muốn đổi loại thì xóa bước và thêm bước mới. Khóa chạy sau kiểm tra quyền sửa (người không được sửa không biết loại của bước) và trước mọi kiểm tra khác của thân yêu cầu, nên thân bị từ chối không đổi gì. Câu thông báo có hai ngôn ngữ (`workflow.capabilityLocked`, `workflow.capabilityLocked.child`); lỗi tham số và ghim là tiếng Anh dẫn đầu bằng mã quy tắc để trình dựng ánh xạ sang chữ cho thành viên.

## Tier của dòng model (admin)

Cột `model_catalog.tier` (`cheap`, `standard`, `premium`, `vn_native` hoặc null; migration `V2026.12.06.650`) được đặt qua các tuyến dòng model hiện có (`ModelCreateRequest`, `ModelReplaceRequest`), và `CatalogModel` trả lại. Tier lạ trả `400` `errors.tier` với câu `Pattern` chung; cơ sở dữ liệu có ràng buộc `CHECK` làm lớp chặn cuối. Thay dòng mà không gửi `tier` thì xóa tier. Giao diện admin có ô chọn tier trong hộp thoại dòng model; vai trò chỉ xem thấy cột nhưng không có điều khiển sửa.

## Sơ đồ

- Use Case: [source/use-case.puml](diagrams/source/use-case.puml)
- Activity (đường ghi khi sửa bước): [source/activity.puml](diagrams/source/activity.puml)

Chưa có SVG cùng tên trong `diagrams/images/`: môi trường làm việc không có PlantUML. Cần sinh `use-case.svg` và `activity.svg` từ hai nguồn trên (bố cục `smetana`, như các tính năng khác) rồi thêm liên kết ảnh vào đây.

## Bảng ca kiểm thử

Test tích hợp chỉ chạy trong CI; tick của chúng chờ `app-it` xanh.

| Ca | Phương thức kiểm thử |
|---|---|
| Giá trị ngoài danh sách là `NOT_IN_LIST` | [aValueOutsideTheChoicesIsNotInList](../../../backend/modules/workflow/src/test/java/com/flowcortex/workflow/application/ParamContractTest.java) |
| Ranh giới của số nguyên là `OUT_OF_RANGE` | [anIntegerIsInRangeAtItsBoundsAndOutOfRangeBeyondThem](../../../backend/modules/workflow/src/test/java/com/flowcortex/workflow/application/ParamContractTest.java) |
| Chuỗi và số thập phân sai kiểu số nguyên | [aStringAndFractionsAreWrongTypeForAnInteger](../../../backend/modules/workflow/src/test/java/com/flowcortex/workflow/application/ParamContractTest.java) |
| Đối tượng đóng từ chối khóa lạ, `model` và `tier` không bao giờ lạ | [aClosedSchemaRefusesAnUnknownKeyAndAnOpenOneAllowsIt](../../../backend/modules/workflow/src/test/java/com/flowcortex/workflow/application/ParamContractTest.java) · [theModelAndTierPinKeysAreNeverUnknown](../../../backend/modules/workflow/src/test/java/com/flowcortex/workflow/application/ParamContractTest.java) |
| Trường bắt buộc thiếu là `REQUIRED` | [aRequiredFieldThatIsAbsentFailsAndAnEmptyConfigIsAnEmptyObject](../../../backend/modules/workflow/src/test/java/com/flowcortex/workflow/application/ParamContractTest.java) |
| `TOO_LONG` đếm code point; `TOO_MANY` của danh sách và map | [textLengthCountsCodePoints](../../../backend/modules/workflow/src/test/java/com/flowcortex/workflow/application/ParamContractTest.java) · [textListAndMapLimitsAreCheckedTogether](../../../backend/modules/workflow/src/test/java/com/flowcortex/workflow/application/ParamContractTest.java) |
| Khớp đầu tiên thắng, giá trị không bị lặp lại | [theFirstFailingRuleOfAFieldWinsAndTheValueIsNeverEchoed](../../../backend/modules/workflow/src/test/java/com/flowcortex/workflow/application/ParamContractTest.java) |
| Lược đồ khai báo khóa ghim, lựa chọn rỗng, min lớn hơn max bị từ chối khi khởi động | [aSchemaDeclaringAPinKeyIsRefusedNamingTheKey](../../../backend/modules/workflow/src/test/java/com/flowcortex/workflow/application/ParamContractTest.java) · [aChoiceWithoutChoicesIsRefused](../../../backend/modules/workflow/src/test/java/com/flowcortex/workflow/application/ParamContractTest.java) · [aMinAboveItsMaxIsRefused](../../../backend/modules/workflow/src/test/java/com/flowcortex/workflow/application/ParamContractTest.java) |
| Lược đồ và quy tắc cùng chấp nhận hoặc từ chối | [everyConfigTheRulesAcceptPassesTheSchema](../../../backend/modules/workflow/src/test/java/com/flowcortex/workflow/application/StepParamSchemasTest.java) · [connectorCallBoundsAreAcceptedOrRefusedAlike](../../../backend/modules/workflow/src/test/java/com/flowcortex/workflow/application/StepParamSchemasTest.java) · [driveReadMaxFilesBoundsAreAcceptedOrRefusedAlike](../../../backend/modules/workflow/src/test/java/com/flowcortex/workflow/application/StepParamSchemasTest.java) · [iterateBoundsAndChoicesAreAcceptedOrRefusedAlike](../../../backend/modules/workflow/src/test/java/com/flowcortex/workflow/application/StepParamSchemasTest.java) · [fetchVideoChoicesAndBoundsAreAcceptedOrRefusedAlike](../../../backend/modules/workflow/src/test/java/com/flowcortex/workflow/application/StepParamSchemasTest.java) · [llmTextDeclaresItsSixKeysDefaultsAndBounds](../../../backend/modules/workflow/src/test/java/com/flowcortex/workflow/application/StepParamSchemasTest.java) · [llmTextBoundsAndCrossFieldRulesAreChecked](../../../backend/modules/workflow/src/test/java/com/flowcortex/workflow/application/StepParamSchemasTest.java) |
| Bảy loại khai báo, các loại khác không | [everyHoldableTypeHasExactlyOneSchemaAndOnlyTheSixAreDeclared](../../../backend/modules/workflow/src/test/java/com/flowcortex/workflow/application/StepParamSchemasTest.java) · [everyOtherTypeReadsUndeclared](../../../backend/modules/workflow/src/test/java/com/flowcortex/workflow/application/StepParamSchemasTest.java) |
| Lựa chọn `child.type` tĩnh bằng danh sách loại con đóng | [theStaticIterateChildTypeChoicesAreTheClosedChildTypeList](../../../backend/modules/workflow/src/test/java/com/flowcortex/workflow/application/StepParamSchemasTest.java) |
| Model chạy được qua; model tắt hoặc lạ liệt kê khóa chạy được | [aRunnableModelPasses](../../../backend/modules/workflow/src/test/java/com/flowcortex/workflow/application/StepPinsTest.java) · [aDisabledOrUnknownModelListsTheRunnableKeys](../../../backend/modules/workflow/src/test/java/com/flowcortex/workflow/application/StepPinsTest.java) |
| Loại không có dòng model không nhận ghim | [aTypeWithNoRowsTakesNoPin](../../../backend/modules/workflow/src/test/java/com/flowcortex/workflow/application/StepPinsTest.java) |
| Tier phải do một dòng chạy được mang; không dòng nào mang tier thì `none` | [aTierMustBeCarriedByARunnableRow](../../../backend/modules/workflow/src/test/java/com/flowcortex/workflow/application/StepPinsTest.java) · [rowsThatCarryNoTierOfferNone](../../../backend/modules/workflow/src/test/java/com/flowcortex/workflow/application/StepPinsTest.java) |
| Cả hai khóa, ghim không phải chuỗi | [bothKeysAreRefused](../../../backend/modules/workflow/src/test/java/com/flowcortex/workflow/application/StepPinsTest.java) · [aNonTextPinIsRefused](../../../backend/modules/workflow/src/test/java/com/flowcortex/workflow/application/StepPinsTest.java) |
| Ghim giữ nguyên vẫn lưu; ghim đổi bị phán xét | [aKeptPinOfAModelSwitchedOffLaterSaves](../../../backend/modules/workflow/src/test/java/com/flowcortex/workflow/application/StepPinsTest.java) · [aChangedPinIsJudged](../../../backend/modules/workflow/src/test/java/com/flowcortex/workflow/application/StepPinsTest.java) |
| Đổi loại và đổi loại con bị khóa | [anotherTypeIsALockViolation](../../../backend/modules/workflow/src/test/java/com/flowcortex/workflow/application/CapabilityLockTest.java) · [anotherIterateChildIsALockViolation](../../../backend/modules/workflow/src/test/java/com/flowcortex/workflow/application/CapabilityLockTest.java) |
| Gửi lại loại đã lưu, cấu hình `iterate` không đổi thì không bị khóa | [theStoredTypeSentAgainIsNotALockViolation](../../../backend/modules/workflow/src/test/java/com/flowcortex/workflow/application/CapabilityLockTest.java) · [anUnchangedIterateConfigIsNotALockViolation](../../../backend/modules/workflow/src/test/java/com/flowcortex/workflow/application/CapabilityLockTest.java) |
| Danh sách loại bước ở tầng dịch vụ: sắp xếp, thu hẹp `child.type`, bảng giá khi credit bật và tắt | [listsRegisteredAndHumanTypesInNaturalStringOrder](../../../backend/modules/workflow/src/test/java/com/flowcortex/workflow/application/StepTypesViewTest.java) · [narrowsTheIterateChildTypesToTheRegisteredOnes](../../../backend/modules/workflow/src/test/java/com/flowcortex/workflow/application/StepTypesViewTest.java) · [withCreditsOffPricesAreNullAndNothingIsPriced](../../../backend/modules/workflow/src/test/java/com/flowcortex/workflow/application/StepTypesViewTest.java) |
| 39 loại, loại khai báo có trường, `llm.text` công bố lược đồ đóng và ghim seed, loại chưa khai báo không có trường | [listsTheThirtyNineTypesInNaturalStringOrder](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/StepTypesIT.java) · [aDeclaredTypePublishesItsFieldsAndAnUndeclaredOneNone](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/StepTypesIT.java) · [llmTextPublishesItsClosedSchemaAndSeededPinOptions](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/StepTypesIT.java) |
| `probe` tính theo rate card 10 credit, dòng `charged` được đánh dấu | [probeIsPricedByTheRateCardAtItsSeededTenCreditsWithTheChargedRowMarked](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/StepTypesIT.java) |
| Model bật hiện trong `pin`, model tắt thì không | [anEnabledModelRowShowsInThePinOptionsAndADisabledOneDoesNot](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/StepTypesIT.java) |
| Mọi khóa có mặt trên mọi mục; chưa đăng nhập bị 401 | [everyKeyIsPresentOnEveryEntryWithNullsForWhatDoesNotApply](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/StepTypesIT.java) · [anAnonymousCallerIsRefused](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/StepTypesIT.java) |
| Credit tắt: mọi `prices` là `null` | [everyEntryIsServedWithNullPrices](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/StepTypesSwitchedOffIT.java) |
| Bảng giá: dòng đang hiệu lực kèm markup, dòng `charged`, chiều, model văn bản, đọc một lần | [priceTablesListTheRowsActiveNowWithMarkup](../../../backend/modules/credit/src/test/java/com/flowcortex/credit/application/CreditAccountsImplTest.java) · [priceTablesMarkTheChargedRowAndTheRunPrice](../../../backend/modules/credit/src/test/java/com/flowcortex/credit/application/CreditAccountsImplTest.java) · [priceTablesListEveryDimensionVariant](../../../backend/modules/credit/src/test/java/com/flowcortex/credit/application/CreditAccountsImplTest.java) · [priceTablesListPerModelTextRows](../../../backend/modules/credit/src/test/java/com/flowcortex/credit/application/CreditAccountsImplTest.java) · [priceTablesReadOnceForManyCapabilities](../../../backend/modules/credit/src/test/java/com/flowcortex/credit/application/CreditAccountsImplTest.java) |
| Loại `free`, `mc` và loại chưa ánh xạ có `estimatorKind` riêng | [priceTablesNameTheKindOfFreeSampledAndUnmappedCapabilities](../../../backend/modules/credit/src/test/java/com/flowcortex/credit/application/CreditAccountsImplTest.java) |
| Thành viên không đổi được loại của bước, không lưu gì | [aMemberCannotChangeTheTypeOfAStepAndNothingIsSaved](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/StepEditLockIT.java) |
| Gửi lại loại đã lưu kèm tên mới thì lưu | [theStoredTypeSentAgainWithANewNameSaves](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/StepEditLockIT.java) |
| `iterate` giữ loại con; tuyến admin áp cùng khóa; kiểm tra quyền đứng trước khóa | [anIterateStepKeepsItsChildType](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/StepEditLockIT.java) · [theAdminRouteAppliesTheSameLock](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/StepEditLockIT.java) · [theAuthorCheckComesBeforeTheLock](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/StepEditLockIT.java) |
| Thêm bước có ghim model không chạy được bị từ chối ở `steps[0].config` | [aPinnedAppendNamingNoRunnableModelIsRefusedAtItsStep](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/StepEditLockIT.java) |
| Tier của dòng model: tạo rồi đọc lại, thay không tier thì xóa | [createWithATierRoundTrips](../../../backend/boot/app/src/test/java/com/flowcortex/app/llm/ModelCatalogAdminIT.java) · [replaceWithoutATierClears](../../../backend/boot/app/src/test/java/com/flowcortex/app/llm/ModelCatalogAdminIT.java) |
| Tier lạ bị `400` `errors.tier` theo ngôn ngữ; cơ sở dữ liệu từ chối tier lạ | [anUnknownTierIsRefusedOnTierForATextAndAVideoRow](../../../backend/boot/app/src/test/java/com/flowcortex/app/llm/ModelCatalogAdminIT.java) · [theDatabaseRefusesAnUnknownTier](../../../backend/boot/app/src/test/java/com/flowcortex/app/llm/ModelCatalogAdminIT.java) |
| Dòng đã tắt giữ tier khi thay; dòng không có cột tier đọc là null; danh sách và chi tiết mang tier | [aDisabledRowKeepsItsTierOnReplace](../../../backend/boot/app/src/test/java/com/flowcortex/app/llm/ModelCatalogAdminIT.java) · [aRowInsertedWithoutTierReadsNull](../../../backend/boot/app/src/test/java/com/flowcortex/app/llm/ModelCatalogAdminIT.java) · [listAndGetCarryTheTier](../../../backend/boot/app/src/test/java/com/flowcortex/app/llm/ModelCatalogAdminIT.java) |

Ca chưa tự động hóa: kiểm tra trình duyệt của cột tier trong trang admin ở 1440 px và 390 px (tác vụ 6.4 của change).
