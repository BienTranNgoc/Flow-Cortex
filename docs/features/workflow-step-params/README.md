# Lược đồ tham số của bước workflow

Thành viên và trình dựng workflow đọc từ `GET /api/v1/step-types` danh sách mọi loại bước, kèm các tham số mỗi loại nhận, các model và tier có thể ghim, cổng tệp và bảng giá. Khi lưu hoặc sửa bước, backend kiểm tra cấu hình theo lược đồ, kiểm tra model hoặc tier được ghim, và khóa loại của bước đã lưu. Quản trị viên gắn tier cho dòng model trong catalog.

Trạng thái: đã có mã backend, admin và test. Các test tích hợp (`StepTypesIT`, `StepEditLockIT`, `ModelCatalogAdminIT`) chạy trong CI. Lược đồ được công bố để trình dựng workflow (`workflow-builder`) đọc.

## UC-WSP-01 — Đọc danh sách loại bước và lược đồ tham số

- **Tác nhân** — Thành viên, Quản trị viên.
- **Điều kiện trước** — Người gọi đã đăng nhập bằng JWT hợp lệ.
- **Luồng chính** — Người gọi gửi `GET /api/v1/step-types` (`operationId: getStepTypes`). Backend tập hợp mọi loại bước đã đăng ký và các loại bước của người (57 mục theo [StepTypesIT](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/StepTypesIT.java#L70)), sắp xếp theo thứ tự chuỗi tự nhiên (chữ hoa trước chữ thường, nên `APPROVAL_CHECKPOINT` đứng đầu), nạp danh sách model khả dụng từ `CapabilityModels`, bảng giá từ `CreditAccounts` (nếu bật credit), cổng tệp từ `StepFileInputs`/`StepFileOutputs`, và trả mảng JSON `List<StepTypeResponse>`.
- **Luồng thay thế** — Khi tính năng credit tắt, trường `prices` của mọi mục là `null`. Với bước `iterate`, danh sách lựa chọn của `child.type` được thu hẹp theo tập loại con đang đăng ký trong engine.
- **Ngoại lệ** — Không có token hoặc token không hợp lệ trả `401 Unauthorized`.
- **Kết quả** — Mảng JSON không phân trang, mọi khóa của `StepTypeResponse` đều có mặt (`null` cho trường không áp dụng, `[]` cho danh sách rỗng).
- **Kiểm thử** — [WSP-UT-03](testing.md#wsp-ut-03) · [WSP-UT-04](testing.md#wsp-ut-04) · [WSP-UT-07](testing.md#wsp-ut-07) · [WSP-IT-01](testing.md#wsp-it-01) · [WSP-IT-02](testing.md#wsp-it-02)

## UC-WSP-02 — Sửa tham số và ghim model cho bước

- **Tác nhân** — Thành viên (chủ sở hữu bản nháp), Quản trị viên.
- **Điều kiện trước** — Workflow tồn tại, người gọi có quyền chỉnh sửa workflow/bước tương ứng.
- **Luồng chính** — Người gọi gửi yêu cầu thêm/sửa bước (như `PATCH /api/v1/workflows/{id}/steps/{stepId}` hoặc tuyến admin). Backend khóa workflow, kiểm tra quyền sửa, kiểm tra khóa loại (`CapabilityLock`), chạy quy tắc riêng của loại bước, chạy `ParamContract` theo `StepParamSchema`, kiểm tra ghim `model`/`tier` qua `StepPins` (nếu ghim thay đổi), kiểm tra tham chiếu cổng tệp và lưu bước.
- **Luồng thay thế** — Nếu cấu hình giữ nguyên ghim `model`/`tier` đã lưu (kể cả model đã tắt sau đó), `StepPins` bỏ qua bước đọc catalog và cho phép lưu. Gửi lại đúng `type` đã lưu kèm đổi tên bước vẫn hợp lệ.
- **Ngoại lệ** — Bước không tồn tại trả `404`; không có quyền sửa trả `403` (trước khi kiểm tra khóa loại để không lộ loại bước); đổi `type` hoặc `child.type` của `iterate` trả `422 CAPABILITY_LOCKED` (`errors.type` hoặc `errors.config`); `config` không phải đối tượng trả `422 errors.config`; vi phạm quy tắc riêng, `ParamContract` hoặc `StepPins` trả `400` với khóa `steps[i].config` mà không lặp lại giá trị người gửi.
- **Kết quả** — Bước hợp lệ được lưu vào bản nháp và trả `200 OK`; bước vi phạm bị từ chối và không thay đổi dữ liệu đã lưu.
- **Kiểm thử** — [WSP-UT-01](testing.md#wsp-ut-01) · [WSP-UT-02](testing.md#wsp-ut-02) · [WSP-UT-05](testing.md#wsp-ut-05) · [WSP-UT-06](testing.md#wsp-ut-06) · [WSP-IT-03](testing.md#wsp-it-03)

## UC-WSP-03 — Đặt tier cho dòng model trong catalog

- **Tác nhân** — Quản trị viên.
- **Điều kiện trước** — Quản trị viên có quyền chỉnh sửa AI Model Catalog.
- **Luồng chính** — Quản trị viên tạo hoặc thay thế dòng model qua các tuyến catalog (`ModelCreateRequest`, `ModelReplaceRequest`) với giá trị `tier` hợp lệ (`cheap`, `standard`, `premium`, `vn_native` hoặc `null`). Backend lưu vào cột `model_catalog.tier` và trả lại trong `CatalogModel`.
- **Luồng thay thế** — Thay dòng model mà không gửi `tier` sẽ xóa tier về `null`. Dòng đang tắt giữ nguyên tier khi thay đổi các thuộc tính khác nếu có gửi kèm. Vai trò chỉ có quyền xem đọc được giá trị tier nhưng không có điều khiển chỉnh sửa.
- **Ngoại lệ** — `tier` ngoài 4 giá trị hợp lệ trả `400 errors.tier`; ràng buộc `CHECK` ở cơ sở dữ liệu là lớp chặn cuối. Thiếu quyền ghi trả `403 Forbidden`.
- **Kết quả** — Các dòng model đang bật mang `tier` hợp lệ xuất hiện tương ứng trong `pin.tiers` của `GET /api/v1/step-types`.
- **Kiểm thử** — [WSP-IT-04](testing.md#wsp-it-04) · [WSP-AC-01](testing.md#wsp-ac-01)

## Đọc danh sách loại bước

Mỗi mục `StepTypeResponse`:

| Khóa | Nội dung |
|---|---|
| `type` | Loại bước. |
| `schema` | `declared`, `closed`, `fields`. Mọi loại bước (57 loại) đều `declared: true`; `fields` rỗng khi loại bước không đọc khóa cấu hình nào. |
| `schema.fields[]` | `key`, `kind` (`text`, `integer`, `number`, `boolean`, `choice`, `list`, `map`, `object`, `json`), `required`, `choices`, `min`, `max`, `maxLength`, `maxItems`, `default`, `closed`, `fields` (lồng khi `kind` là `object`; với `list` là các khóa của từng phần tử, xem «Danh sách phần tử là đối tượng»). |
| `pin` | `models[]` (`modelKey`, `providerKey`, `vendorLabel`, `makerLabel`, `tier`, sắp theo `modelKey`), `tiers[]` (theo thứ tự `cheap`, `standard`, `premium`, `vn_native`, chỉ những tier mà một model đang chạy được mang) và `required` (`true` chỉ với `image.gen`, vì cấu hình của nó cần `model`; `model` là khóa ghim nên không bao giờ nằm trong `schema.fields`). |
| `prices` | `null` khi credit tắt. Ngược lại: `estimatorKind` (`rate_card`, `free`, `mc`, `none`), `creditsPerRun` (số nguyên hoặc `null`) và `rows[]` (`unit`, `providerKey`, `modelKey`, `dimensions`, `creditsPerUnit` đã cộng markup, `charged`). |
| `files` | Tệp mà loại bước đọc từ các bước trước và ghi ra, xem «Cổng tệp của bước». Khóa bắt buộc: `inputs`, `outputs`, `source`, `remoteSourcesOnly`. |

- `default` là giá trị vô hướng JSON hoặc `null` (kiểu sinh ra là `unknown`). Giá trị mặc định chỉ để hiển thị; việc kiểm tra không tự điền.
- Toàn bộ 57 loại có lược đồ khai báo, mỗi lược đồ suy ra từng khóa từ mã đọc cấu hình của loại đó (quy tắc Java, hoặc handler Python với loại media). **Mở** (khóa lạ vẫn lưu được) với mọi loại mà bộ đọc cho khóa lạ đi qua; **đóng** (khóa lạ bị `UNKNOWN_KEY`) chỉ với loại mà bộ đọc từ chối khóa lạ: `workflow.call`, `connector.call`, `drive.read`, `iterate`, `fetch_video`, `qa.review`, `llm.text`, `image.gen`, `clean_overlay`, `data_store.set`, tám loại ở [Bước văn bản, đọc tài liệu và xuất tệp](../workflow-document-steps/README.md), hai loại ở [Tính toán trên bảng và vẽ biểu đồ](../workflow-table-steps/README.md) và ba loại ở [Gửi kết quả](../workflow-delivery/README.md). Một giới hạn, lựa chọn hay `required` chỉ được khai báo khi bộ đọc từ chối giá trị ngoài nó; kiểm tra phụ thuộc khóa khác (`customRegions` khi `region` là `manual`, `mode` của `render_video` với profile `draft`/`final`, `effect` của `derive`) ở lại với bộ đọc. Loại không đọc cấu hình (`echo`, `fail`, `translate`, `tts`, `ingest_video`, `ingest_image`, `load_template`, `APPROVAL_CHECKPOINT`, `evaluate_cv`, `recommend_jobs`) có lược đồ mở không trường; `extract_audio` và `flip` chỉ liệt kê `outputInputs`.
- Với loại có quy tắc Java, lược đồ không từ chối thêm gì so với quy tắc; với loại media, nó từ chối giá trị mà handler cũng sẽ từ chối khi chạy (nay lúc lưu thay vì lúc chạy). Bản đã xuất bản **không** được kiểm lại: đường chạy không gọi kiểm tra lược đồ, nên bản đã xuất bản có giá trị vi phạm giới hạn mới vẫn chạy như trước.
- `image.gen`: lược đồ đóng, liệt kê mọi khóa của `ImageGenConfig` trừ `model`. Lựa chọn phụ thuộc model (`aspectRatio`, `outputFormat`, `style`, `magicPrompt`), trần `numImages` và trần `prompt` thấp hơn 8000 chỉ công bố kiểu; quy tắc `ImageGenConfig` vẫn kiểm theo model đã ghim.
- Cách `ParamContract` đọc giá trị (chỉ nới, không bao giờ siết hơn quy tắc của loại, vốn chạy trước): `null` ở trường không bắt buộc coi như vắng mặt (ở trường bắt buộc vẫn là `REQUIRED`; `json` nhận `null` như một giá trị); trường `integer` nhận số nguyên viết dạng `30.0` (phân số vẫn `WRONG_TYPE (integer)`); chuỗi rỗng ở trường `choice`, `integer` hoặc `number` không bắt buộc coi như vắng mặt. Vài handler media chuyển kiểu hoặc bỏ qua giá trị (`words[].start/end/word/lineBreak`, `style.bold`, `shadow`, `targetIn`, `targetOut` của `grade_match`) nên các khóa đó là `json`: khóa vẫn được công bố nhưng không kiểm kiểu.
- **Mọi lần ghi bản nháp kiểm lại toàn bộ bước đã lưu.** Thêm, chèn, sửa, xóa, sắp xếp lại, rollback và chấm điểm khi nhập (`WorkflowServiceImpl.java:259/284/326/370/407`, `WorkflowVersionServiceImpl.java:148`, `WorkflowTransferService.java:307`) đều dựng lại định nghĩa từ các bước đã lưu và chạy kiểm tra lược đồ cho từng bước. Bản nháp đang giữ một bước vi phạm giới hạn mới khai báo bị từ chối cho đến khi bước đó được sửa hoặc xóa (sửa hoặc xóa chính bước đó thì thành công); rollback về một phiên bản như vậy cũng bị từ chối; các lượt chạy của bản đã xuất bản không bị kiểm lại.
- Thêm bước `render_video` hoặc `align_audio` với cấu hình rỗng nay bị từ chối (`profile: REQUIRED`; `align_audio` còn các khóa bắt buộc của nó) cho đến khi form của trình dựng gửi chúng.
- `iterate` công bố `child.type` đã thu hẹp về tập loại con mà bộ thực thi đang chấp nhận.
- Bảng giá liệt kê mọi dòng đang hiệu lực kể cả biến thể model và chiều (`dimensions`). Dòng `charged` là dòng mà đường tính phí dùng hôm nay (đơn vị và nhà cung cấp của ánh xạ giá, không model, không chiều); `creditsPerRun` là số credit cả lượt theo số lượng mặc định của đơn vị, làm tròn lên, tối thiểu 1 (`0` với `free`, `null` với `mc`, `none` hoặc khi không có dòng `charged`). Dòng có `modelKey` rỗng là giá mặc định của loại bước; model ghim tìm giá bằng cặp `providerKey` và `modelKey`.
- Một dòng model chỉ vào `pin.models` khi đã bật và không ở trạng thái `not_implemented`.

## Kiểm tra tham số khi lưu bước

Thứ tự khi tạo, thêm, sửa hoặc nhập bước: quy tắc riêng của loại bước chạy trước, sau đó `ParamContract` chạy theo lược đồ. Lỗi đầu tiên thành thông báo `steps[i].config` của phản hồi `400`, có dạng `<đường dẫn>: <MÃ> <chi tiết>` hoặc đúng câu của quy tắc loại bước. Giá trị gửi lên không bao giờ được lặp lại trong thông báo.

Mã quy tắc, theo thứ tự trên mỗi trường (khớp đầu tiên thắng): `UNKNOWN_KEY` (chỉ với đối tượng đóng), `REQUIRED`, `WRONG_TYPE` (chi tiết: `integer`, `text`, `number`, `boolean`, `list`, `map` hoặc `object`), `NOT_IN_LIST` (kèm danh sách lựa chọn), `OUT_OF_RANGE` (`1..5`, `at least n` hoặc `at most n`), `TOO_LONG` (`max n`, đếm theo code point), `TOO_MANY` (`max n`). Khóa `model` và `tier` ở cấp trên cùng không bao giờ là `UNKNOWN_KEY`. Khi khởi động, `StepParamSchemas` từ chối lược đồ khai báo `model` hoặc `tier`, trường `choice` không có lựa chọn, `min` lớn hơn `max` hoặc giá trị mặc định nằm ngoài giới hạn.

### Danh sách phần tử là đối tượng

Trường `kind: list` có thể mang `fields`: khi đó mỗi phần tử phải là đối tượng và được kiểm theo các trường đó (`closed` quyết định khóa lạ trong phần tử). Đường dẫn lỗi gọi tên phần tử: `outputInputs[0].inputKey: REQUIRED`, `customRegions[0]: WRONG_TYPE (object)`, `customRegions[1].x: OUT_OF_RANGE (0..1)`, `customRegions[0].z: UNKNOWN_KEY`. `maxItems` được kiểm trước phần tử. Danh sách không có `fields` giữ hành vi cũ (nhận mọi phần tử). Dùng cho `outputInputs` (mọi loại media và `image.gen`: `stepOrder` số nguyên bắt buộc tối thiểu 1, `outputName` và `inputKey` văn bản bắt buộc, `optional` boolean; phần tử mở), `words` của `caption_burn` và `customRegions` của `clean_overlay` (phần tử đóng, đúng `x`, `y`, `w`, `h` từ 0 đến 1). Khai báo `outputInputs` vẫn do `StoredWithOutputsResolver.declarationFault` kiểm trước, nên câu lỗi của nó không đổi.

## Cổng tệp của bước

Mục `files` (`StepFiles`) cho trình dựng biết nên mời chọn tệp nào mà không cần đọc mã handler của worker:

| Khóa | Nội dung |
|---|---|
| `inputs` | Danh sách khe đọc tệp (`StepFileSlot`), `[]` khi loại bước không đọc tệp, `null` khi chưa khai báo (tham chiếu của loại đó ở lại trong JSON nâng cao). Khe có `key` (khóa đầu vào, hoặc tiền tố khi `numbered`: `<key>_1`..`<key>_<max>` liền từ 1), `min` và `max` (số lượng), `required`, `kinds` (tập con của `video`, `audio`, `image`, `json`) và `runUpload` (tệp tải lên của lượt chạy điền khe khi không có tham chiếu; khe như vậy luôn không bắt buộc). |
| `outputs` | Tệp mà bước ghi (`StepFileOutput`: `name`, `kind`), `[]` khi bước không ghi tệp, `null` khi chưa khai báo. `kind` suy từ tên: `.mp4` hoặc `video` là `video`; `.wav`, `.m4a` hoặc `audio` là `audio`; `.jpg`, `.png`, `.webp` hoặc `image` là `image`; `.json` là `json`. |
| `source` | `true` với bước remote và bước ingest, tức bước mà tệp của nó một bước đọc-tệp được lấy. `tts` và `image.gen` chạy nội tuyến nên là `false` dù có khai báo tệp ra. |
| `remoteSourcesOnly` | `true` đúng với 11 phép đọc tệp (`caption_burn`, `clean_overlay`, `concat_video`, `contact_sheet`, `derive`, `detect_shots`, `flip`, `grade_match`, `inspect`, `reframe`, `still`): nguồn của chúng phải là bước có `source: true`. |

Khai báo tệp ra gồm cả `ingest_video` (`video`), `ingest_image` (`image`), `separate_audio` (`vocals.m4a`, `no_vocals.m4a`) và `compose_dub` (`video.mp4`), nên lưu nháp và kiểm tra sẵn sàng cũng kiểm tham chiếu tới bốn loại này. Giới hạn đã biết: `separate_audio` công bố cả hai stem; tham chiếu tới stem mà giá trị `stems` đã chọn không ghi sẽ lỗi `input_unresolved` lúc chạy (hoặc bị bỏ qua nếu tùy chọn). Khe `mc` và `background` của `render_video` là khóa phụ handler chấp nhận mà không đọc; kiểu `image` của chúng lấy từ cách AdVideo tải chúng lên.

## Bản chụp hợp đồng và worker

`contracts/step-param-schemas.json` giữ lược đồ của các loại bước đúng dạng dây của `GET /api/v1/step-types` (`declared`, `closed`, `fields`) cộng `pinRequired`. Hai bên đọc cùng một tệp:

- Backend: `StepParamSchemasContractTest` so tệp với `StepParamSchemas`; lệch thì thất bại, thông báo nêu loại bước và lệnh sinh lại. Sinh lại, từ `backend/`: `./gradlew :modules:workflow:test --tests '*StepParamSchemasContractTest*' -Dflowcortex.contracts.update=true`.
- Worker: `worker/tests/test_step_param_schemas.py` (chạy trong `contracts-ci`) gọi phần đọc tham số của từng handler media với cấu hình mặc định, giá trị ngay trên mỗi giới hạn (phải nhận), giá trị vượt giới hạn một đơn vị (phải từ chối), lựa chọn ngoài danh sách và khóa bắt buộc vắng; đồng thời so danh sách lựa chọn và khoảng với hằng số của handler.

`contracts/step-file-ports.json` giữ mục `files` đúng dạng dây (`{"version":1,"types":{<loại>:<files>}}`); `contracts/step-file-outputs.json` giữ cùng tên tệp ra. Hai bên đọc chúng:

- Backend: `StepFilePortsContractTest` so tệp với `StepTypesView`; sinh lại từ `backend/`: `./gradlew :modules:workflow:test --tests '*StepFilePortsContractTest*' -Dflowcortex.contracts.update=true`. `StepFileOutputsTest` so tên tệp ra.
- Worker: `worker/tests/test_step_file_ports.py` kiểm tra từng handler nhận đủ khe công bố và từ chối thiếu khe bắt buộc hoặc khóa `zz_unknown` với `contract_violation`; `test_step_file_outputs.py` so tên tệp ra của handler.
- Sau khi đổi `docs/openapi.yaml`: `./gradlew :boot:app:test --tests "com.flowcortex.app.openapi.OpenApiSnapshotTest"` (từ `backend/`) rồi `npm run gen:api -w @flow-cortex/api-client`.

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

## Sơ đồ use case

![Use case lược đồ tham số của bước workflow](diagrams/images/use-case.svg)

[Nguồn PlantUML](diagrams/source/use-case.puml)

## Sơ đồ hoạt động

![Activity kiểm tra tham số, ghim và khóa loại khi sửa bước](diagrams/images/activity.svg)

[Nguồn PlantUML](diagrams/source/activity.puml)

## Sơ đồ tuần tự

![Sequence đọc danh sách loại bước và sửa bước có kiểm tra lược đồ](diagrams/images/sequence.svg)

[Nguồn PlantUML](diagrams/source/sequence.puml)

## Sơ đồ lớp miền

![Các lớp hợp đồng lược đồ tham số, cổng tệp, ghim model và bảng giá](diagrams/images/domain-class.svg)

Sơ đồ mô tả cấu trúc siêu dữ liệu trả về từ `StepTypesView.Entry`, gồm lược đồ đệ quy `StepParamSchema`–`ParamField`, cổng tệp `Files`/`FileSlot`/`FileOutput`, tùy chọn ghim `ModelOption` và bảng giá `PriceTable`/`PriceRow`. [Nguồn PlantUML](diagrams/source/domain-class.puml)

## Kiểm thử

Danh mục chi tiết các ca kiểm thử nằm tại [testing.md](testing.md).

**Ca tự động tiêu biểu** — [Khai báo đầy đủ loại bước và công bố lựa chọn cho loại media](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/StepTypesIT.java#L74) · [Khóa loại bước đã lưu không thay đổi DB](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/StepEditLockIT.java#L75).
