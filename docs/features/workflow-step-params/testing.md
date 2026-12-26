# Kiểm thử lược đồ tham số của bước workflow

Danh mục ca kiểm thử tiêu biểu cho [UC-WSP-01](README.md#uc-wsp-01--đọc-danh-sách-loại-bước-và-lược-đồ-tham-số), [UC-WSP-02](README.md#uc-wsp-02--sửa-tham-số-và-ghim-model-cho-bước) và [UC-WSP-03](README.md#uc-wsp-03--đặt-tier-cho-dòng-model-trong-catalog). Ghi kết quả thực tế từ lần chạy cụ thể theo [hướng dẫn kiểm thử](../../TESTING.md).

## Unit test

### WSP-UT-01

- **UC** — UC-WSP-02
- **Mục tiêu** — Xác minh `ParamContract` kiểm đúng thứ tự mã lỗi (`UNKNOWN_KEY`, `REQUIRED`, `WRONG_TYPE`, `NOT_IN_LIST`, `OUT_OF_RANGE`, `TOO_LONG`, `TOO_MANY`), không lặp lại giá trị người gửi và không báo lạ cho khóa ghim `model`/`tier`.
- **Điều kiện & Dữ liệu** — `StepParamSchema` đóng/mở với trường `choice`, `integer`, `text`, `list`, `map`, `object`, `json`; cấu hình chứa giá trị hợp lệ, ngoài khoảng, sai kiểu, khóa lạ, ký tự surrogate pair (`😀😀`) và khóa `model`/`tier`.
- **Bước** — Gọi `ParamContract.violations(schema, config)` cho từng mẫu cấu hình.
- **Kết quả mong đợi** — Trả đúng đường dẫn + mã quy tắc ưu tiên đầu tiên, `model`/`tier` ở cấp trên cùng luôn được bỏ qua, `null`/chuỗi rỗng trên trường không bắt buộc coi như vắng mặt, và `ParamField`/`StepParamSchema` từ chối cấu hình mâu thuẫn khi khởi tạo.
- **Bằng chứng** — [aValueOutsideTheChoicesIsNotInList](../../../backend/modules/workflow/src/test/java/com/flowcortex/workflow/application/ParamContractTest.java#L37) · [anIntegerIsInRangeAtItsBoundsAndOutOfRangeBeyondThem](../../../backend/modules/workflow/src/test/java/com/flowcortex/workflow/application/ParamContractTest.java#L43) · [aClosedSchemaRefusesAnUnknownKeyAndAnOpenOneAllowsIt](../../../backend/modules/workflow/src/test/java/com/flowcortex/workflow/application/ParamContractTest.java#L121) · [theModelAndTierPinKeysAreNeverUnknown](../../../backend/modules/workflow/src/test/java/com/flowcortex/workflow/application/ParamContractTest.java#L136) · [textLengthCountsCodePoints](../../../backend/modules/workflow/src/test/java/com/flowcortex/workflow/application/ParamContractTest.java#L155) · [theFirstFailingRuleOfAFieldWinsAndTheValueIsNeverEchoed](../../../backend/modules/workflow/src/test/java/com/flowcortex/workflow/application/ParamContractTest.java#L211) · [aSchemaDeclaringAPinKeyIsRefusedNamingTheKey](../../../backend/modules/workflow/src/test/java/com/flowcortex/workflow/application/ParamContractTest.java#L232)

### WSP-UT-02

- **UC** — UC-WSP-02
- **Mục tiêu** — Xác minh danh sách có `fields` (phần tử là đối tượng như `outputInputs`, `customRegions`, `words`) kiểm tra đúng cấu trúc, chỉ số phần tử và `maxItems`.
- **Điều kiện & Dữ liệu** — Lược đồ danh sách có `fields` (đóng/mở) và `maxItems`.
- **Bước** — Truyền phần tử không phải đối tượng, thiếu khóa bắt buộc, giá trị ngoài khoảng, khóa lạ và vượt `maxItems`.
- **Kết quả mong đợi** — Đường dẫn lỗi mang chỉ số `key[i].field`; `maxItems` được kiểm trước phần tử; danh sách không khai báo `fields` vẫn nhận mọi phần tử.
- **Bằng chứng** — [ParamContractTest](../../../backend/modules/workflow/src/test/java/com/flowcortex/workflow/application/ParamContractTest.java#L75) · [MediaStepParamSchemasTest](../../../backend/modules/workflow/src/test/java/com/flowcortex/workflow/application/MediaStepParamSchemasTest.java)

### WSP-UT-03

- **UC** — UC-WSP-01, UC-WSP-02
- **Mục tiêu** — Xác minh `StepParamSchemas` khai báo nhất quán với quy tắc Java, `ImageGenConfig` và bản chụp hợp đồng `contracts/step-param-schemas.json` dùng chung với worker.
- **Điều kiện & Dữ liệu** — Bảng `StepParamSchemas`, `StepTypesView`, các handler media Python và bản chụp hợp đồng.
- **Bước** — Chạy test đối chiếu lược đồ backend, test `ImageGenParamSchemaTest`, `StepParamSchemasContractTest` và `worker/tests/test_step_param_schemas.py`.
- **Kết quả mong đợi** — Mọi loại bước đều khai báo đúng một lần, `image.gen` đóng và không có `model`, bản chụp khớp tuyệt đối giữa backend và worker.
- **Bằng chứng** — [StepParamSchemasTest](../../../backend/modules/workflow/src/test/java/com/flowcortex/workflow/application/StepParamSchemasTest.java) · [ImageGenParamSchemaTest](../../../backend/modules/workflow/src/test/java/com/flowcortex/workflow/application/ImageGenParamSchemaTest.java) · [StepParamSchemasContractTest](../../../backend/modules/workflow/src/test/java/com/flowcortex/workflow/application/StepParamSchemasContractTest.java) · [test_step_param_schemas.py](../../../worker/tests/test_step_param_schemas.py)

### WSP-UT-04

- **UC** — UC-WSP-01
- **Mục tiêu** — Xác minh cổng tệp (`files`: `inputs`, `outputs`, `source`, `remoteSourcesOnly`) nhất quán giữa `StepTypesView`, bản chụp `contracts/step-file-ports.json` và worker.
- **Điều kiện & Dữ liệu** — `StepFileInputs`, `StepFileOutputs`, `StepTypesView` và các handler media.
- **Bước** — Đối chiếu danh sách khe vào, tên/kiểu tệp ra, cờ `source`/`remoteSourcesOnly` và hợp đồng worker.
- **Kết quả mong đợi** — Bước remote/ingest là `source: true`, đúng 11 phép đọc tệp có `remoteSourcesOnly: true`, worker nhận đủ khe công bố và từ chối thiếu khe bắt buộc hoặc khóa lạ.
- **Bằng chứng** — [StepFileOutputsTest](../../../backend/modules/workflow/src/test/java/com/flowcortex/workflow/application/StepFileOutputsTest.java) · [StepFileInputsTest](../../../backend/modules/workflow/src/test/java/com/flowcortex/workflow/application/StepFileInputsTest.java) · [StepFilePortsContractTest](../../../backend/modules/workflow/src/test/java/com/flowcortex/workflow/application/StepFilePortsContractTest.java) · [test_step_file_ports.py](../../../worker/tests/test_step_file_ports.py) · [test_step_file_outputs.py](../../../worker/tests/test_step_file_outputs.py)

### WSP-UT-05

- **UC** — UC-WSP-02
- **Mục tiêu** — Xác minh `StepPins` chỉ phán xét khi ghim thay đổi, và trả đúng mã lỗi khi ghim model/tier không chạy được, gửi cả hai khóa hoặc sai kiểu.
- **Điều kiện & Dữ liệu** — Danh sách `ModelOption` khả dụng, cấu hình cũ và cấu hình gửi lên.
- **Bước** — Gọi `StepPins.fault(...)` và `StepPins.judges(...)` cho các trường hợp giữ nguyên ghim, đổi ghim hợp lệ/lỗi, không có dòng chạy được, gửi cả `model` và `tier`, giá trị không phải chuỗi.
- **Kết quả mong đợi** — Ghim giữ nguyên (kể cả model đã tắt) trả `null`; ghim sai trả `MODEL_NOT_RUNNABLE`, `NO_RUNNABLE_MODELS`, `TIER_NOT_OFFERED`, `BOTH_PINS` hoặc `NOT_TEXT`.
- **Bằng chứng** — [aRunnableModelPasses](../../../backend/modules/workflow/src/test/java/com/flowcortex/workflow/application/StepPinsTest.java#L19) · [aDisabledOrUnknownModelListsTheRunnableKeys](../../../backend/modules/workflow/src/test/java/com/flowcortex/workflow/application/StepPinsTest.java#L24) · [aTierMustBeCarriedByARunnableRow](../../../backend/modules/workflow/src/test/java/com/flowcortex/workflow/application/StepPinsTest.java#L41) · [bothKeysAreRefused](../../../backend/modules/workflow/src/test/java/com/flowcortex/workflow/application/StepPinsTest.java#L57) · [aKeptPinOfAModelSwitchedOffLaterSaves](../../../backend/modules/workflow/src/test/java/com/flowcortex/workflow/application/StepPinsTest.java#L71)

### WSP-UT-06

- **UC** — UC-WSP-02
- **Mục tiêu** — Xác minh `CapabilityLock` khóa loại của bước đã lưu và khóa `child.type` của bước `iterate`.
- **Điều kiện & Dữ liệu** — `storedType`, `sentType`, `storedConfig`, `sentConfig`.
- **Bước** — Gọi `CapabilityLock.violation(...)` khi giữ nguyên loại, đổi loại, đổi `child.type` của `iterate` hoặc cấu hình `iterate` sai JSON.
- **Kết quả mong đợi** — Trả `Kind.TYPE` khi đổi loại bước (ưu tiên hơn đổi con), `Kind.CHILD` khi đổi `child.type`, `null` khi không đổi hoặc cấu hình thiếu `child.type` dạng chuỗi.
- **Bằng chứng** — [anotherTypeIsALockViolation](../../../backend/modules/workflow/src/test/java/com/flowcortex/workflow/application/CapabilityLockTest.java#L25) · [anotherIterateChildIsALockViolation](../../../backend/modules/workflow/src/test/java/com/flowcortex/workflow/application/CapabilityLockTest.java#L41) · [theStoredTypeSentAgainIsNotALockViolation](../../../backend/modules/workflow/src/test/java/com/flowcortex/workflow/application/CapabilityLockTest.java#L20)

### WSP-UT-07

- **UC** — UC-WSP-01
- **Mục tiêu** — Xác minh `StepTypesView`, `StepTypeResponse` và `CreditAccountsImpl` tổng hợp danh sách loại bước, thu hẹp `iterate.child.type`, tuần tự hóa cổng tệp/ghim và bảng giá.
- **Điều kiện & Dữ liệu** — `StepExecutorRegistry`, `CapabilityModels`, `CreditAccounts` ở hai trạng thái credit bật/tắt.
- **Bước** — Gọi `StepTypesView.list()`, kiểm tra chuyển đổi `StepTypeResponse` và `CreditAccountsImpl.priceTables`.
- **Kết quả mong đợi** — Sắp xếp tự nhiên, `prices` là `null` khi credit tắt, đánh dấu dòng `charged` và phân biệt `estimatorKind` (`rate_card`, `free`, `mc`, `none`).
- **Bằng chứng** — [StepTypesViewTest](../../../backend/modules/workflow/src/test/java/com/flowcortex/workflow/application/StepTypesViewTest.java) · [StepTypeResponseTest](../../../backend/modules/workflow/src/test/java/com/flowcortex/workflow/web/StepTypeResponseTest.java) · [CreditAccountsImplTest](../../../backend/modules/credit/src/test/java/com/flowcortex/credit/application/CreditAccountsImplTest.java)

## Integration test

### WSP-IT-01

- **UC** — UC-WSP-01
- **Mục tiêu** — Xác minh `GET /api/v1/step-types` qua HTTP trả đủ 57 loại bước theo thứ tự tự nhiên, đủ khóa, lược đồ khai báo, cổng tệp, giá `probe`, tùy chọn ghim theo trạng thái bật/tắt và từ chối 401 khi chưa đăng nhập.
- **Điều kiện & Dữ liệu** — Ứng dụng Spring Boot đầy đủ với credit bật và dữ liệu catalog seed.
- **Bước** — Gọi `GET /api/v1/step-types` với JWT hợp lệ và không có token.
- **Kết quả mong đợi** — `200 OK` gồm 57 mục bắt đầu từ `APPROVAL_CHECKPOINT`, `pin.required` chỉ `true` ở `image.gen`, `probe` tính 10 credit có 1 dòng `charged`, ẩn model tắt; không token trả `401`.
- **Bằng chứng** — [listsEveryTypeInNaturalStringOrder](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/StepTypesIT.java#L66) · [everyTypeIsDeclaredAndAMediaTypePublishesItsChoice](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/StepTypesIT.java#L74) · [onlyImageGenRequiresAModelPinAndItsSchemaNamesNoModel](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/StepTypesIT.java#L93) · [probeIsPricedByTheRateCardAtItsSeededTenCreditsWithTheChargedRowMarked](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/StepTypesIT.java#L125) · [stillPublishesItsImageSlotAndFetchVideoItsFilesAsASource](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/StepTypesIT.java#L168) · [anAnonymousCallerIsRefused](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/StepTypesIT.java#L194)

### WSP-IT-02

- **UC** — UC-WSP-01
- **Mục tiêu** — Xác minh khi credit tắt, mọi mục trong `GET /api/v1/step-types` trả `prices: null`.
- **Điều kiện & Dữ liệu** — Ứng dụng cấu hình tắt credit.
- **Bước** — Gọi `GET /api/v1/step-types`.
- **Kết quả mong đợi** — Mọi phần tử trả `prices = null`.
- **Bằng chứng** — [StepTypesSwitchedOffIT](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/StepTypesSwitchedOffIT.java)

### WSP-IT-03

- **UC** — UC-WSP-02
- **Mục tiêu** — Xác minh khóa loại bước trên cả tuyến thành viên và admin, ưu tiên kiểm tra quyền trước khóa loại, và từ chối ghim model không chạy được khi thêm bước.
- **Điều kiện & Dữ liệu** — Workflow nháp có bước `echo`, `iterate`, `drive.read`; người dùng thành viên và quản trị viên; tiêu đề `Accept-Language` `vi`/`en`.
- **Bước** — Gửi `PATCH` đổi `type`, giữ nguyên `type` kèm đổi tên, đổi `child.type`, gọi tuyến admin không có quyền sửa, và `POST` thêm bước với model không chạy được.
- **Kết quả mong đợi** — Đổi loại/loại con trả `422 CAPABILITY_LOCKED` đúng ngôn ngữ và không đổi DB; thiếu quyền trả `403` trước khi lộ khóa loại; thêm bước sai ghim trả `400` ở `steps[0].config`.
- **Bằng chứng** — [aMemberCannotChangeTheTypeOfAStepAndNothingIsSaved](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/StepEditLockIT.java#L75) · [theStoredTypeSentAgainWithANewNameSaves](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/StepEditLockIT.java#L96) · [anIterateStepKeepsItsChildType](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/StepEditLockIT.java#L108) · [theAdminRouteAppliesTheSameLock](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/StepEditLockIT.java#L126) · [theAuthorCheckComesBeforeTheLock](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/StepEditLockIT.java#L140) · [aPinnedAppendNamingNoRunnableModelIsRefusedAtItsStep](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/StepEditLockIT.java#L154)

### WSP-IT-04

- **UC** — UC-WSP-03
- **Mục tiêu** — Xác minh admin tạo/thay/xóa `tier` trên dòng `model_catalog`, kiểm tra ràng buộc 400 và `CHECK` của DB, cùng phân quyền chỉ xem.
- **Điều kiện & Dữ liệu** — Ứng dụng Spring Boot + PostgreSQL; tài khoản admin và vai trò chỉ có `AI_MODEL_VIEW`.
- **Bước** — Tạo dòng có tier, thay dòng bỏ tier, gửi tier không hợp lệ, ghi trực tiếp DB tier lạ, gọi API với vai trò chỉ xem.
- **Kết quả mong đợi** — Lưu và đọc lại đúng `tier`; thay không gửi `tier` thì xóa thành `null`; tier lạ trả `400 errors.tier` và DB từ chối; vai trò chỉ xem đọc `200` nhưng ghi `403`.
- **Bằng chứng** — [ModelCatalogAdminIT](../../../backend/boot/app/src/test/java/com/flowcortex/app/llm/ModelCatalogAdminIT.java#L846)

## Nghiệm thu thủ công

### WSP-AC-01

- **UC** — UC-WSP-03
- **Trạng thái** — Chưa tự động hóa (nghiệm thu thủ công trên trình duyệt).
- **Mục tiêu** — Kiểm tra hiển thị cột `tier` và ô chọn tier trong hộp thoại dòng model của trang admin trên khung hình desktop (1440 px) và di động (390 px).
- **Điều kiện** — Môi trường chạy có trang admin AI Catalog; một tài khoản có quyền sửa và một tài khoản chỉ xem.
- **Bước** — Mở danh sách model của một capability ở 1440 px và 390 px; kiểm tra hộp thoại tạo/sửa model với tài khoản sửa và kiểm tra ẩn điều khiển sửa với tài khoản chỉ xem.
- **Kết quả mong đợi** — Cột tier hiển thị rõ không tràn khung; tài khoản sửa chọn/xóa được tier; tài khoản chỉ xem chỉ đọc được giá trị tier.
