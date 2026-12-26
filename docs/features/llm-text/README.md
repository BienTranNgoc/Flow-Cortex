# Bước sinh văn bản `llm.text` và định tuyến ghim

Bước `llm.text` gọi cổng LLM để sinh văn bản thuần (`text`) hoặc JSON có cấu trúc (`json`), định tuyến model xác định qua `ModelCatalog` theo ghim `model`/`tier` của bước và trừ credit theo số token thực tế trong giao dịch hoàn tất bước.

Trạng thái: đã có mã backend (`:modules:llm`, `:modules:workflow`, `:boot:app`), migration seed `V2026.12.16.100__llm_text_catalog_and_rates.sql` và `V2026.12.23.720__ollama_default_text_model.sql`, test đơn vị và test tích hợp (`LlmTextPinRoutingIT`, `OllamaLlmTextIT`). Giao diện soạn workflow cho `llm.text` là đợt tiếp theo.

## UC-LLMTEXT-01 — Cấu hình bước `llm.text` và ghim model hoặc tier

- **Tác nhân** — Thành viên (người soạn quy trình) và Quản trị viên (quản trị danh mục model và bảng giá `TextPrices`).
- **Điều kiện trước** — Thành viên chỉnh sửa bước `llm.text` trong định nghĩa workflow (hoặc đọc lược đồ qua `GET /api/v1/step-types`).
- **Luồng chính** — Thành viên cấu hình các khóa đóng (`prompt`, `systemInstruction`, `outputFormat` là `text` hoặc `json`, `responseSchema` khi ở chế độ `json`, `temperature`, `maxOutputTokens`) cùng khóa ghim tùy chọn `model` hoặc `tier`. Khi lưu, `StepParamSchemas` và `StepPins` kiểm tra biên giá trị, ràng buộc chéo `responseSchema` và khả năng chạy của model/tier được ghim.
- **Luồng thay thế** — Chuỗi ghim `null`, rỗng hoặc toàn khoảng trắng được chuẩn hóa thành không ghim. Nếu bỏ trống `prompt`, bước sẽ dùng `input` đã giải từ bước trước lúc chạy.
- **Ngoại lệ** — Gửi khóa lạ (ngoài `model`/`tier`), giá trị vượt biên (`prompt > 32000`, `systemInstruction > 8000`, `temperature` ngoài `0..2`, `maxOutputTokens` ngoài `1..8192`), đặt `responseSchema` khi `outputFormat = "text"` hoặc không phải JSON object, hoặc ghim `tier` không có dòng chạy được (`TIER_NOT_OFFERED`) đều bị từ chối khi lưu.
- **Kết quả** — Cấu hình bước `llm.text` hợp lệ được lưu vào `workflow_step` sẵn sàng cho lượt chạy.
- **Kiểm thử liên quan** — [LT-UT-03](testing.md#lt-ut-03), [LT-UT-01](testing.md#lt-ut-01).

## UC-LLMTEXT-02 — Kiểm tra định tuyến và ước lượng tín dụng trước khi chạy

- **Tác nhân** — Thành viên (khi khởi chạy workflow có bước `llm.text`).
- **Điều kiện trước** — Workflow chứa ít nhất một bước `llm.text` (kể cả bước con trong `iterate`).
- **Luồng chính** — Trước khi tạo lượt chạy, `CatalogRunStartGuard` giải model đích qua `ModelCatalog.resolve(ModelResolveRequest)` trên ảnh chụp in-memory (`CatalogSnapshotHolder`) theo thứ tự ưu tiên `model` → `tier` → `flowcortex.llm.text.default-model` → tier `standard` → dòng chạy được duy nhất. Khi credit bật, `CreditRunStartGuard` dùng `TextCall.lines(resolvedModel, estimateInputTokens, estimateOutputTokens)` và `CreditAccounts.estimateLines` để ước lượng chi phí theo bảng giá `text` hiện hành và kiểm tra số dư ví.
- **Luồng thay thế** — Khi bước ghim `cheap` mà không có dòng `cheap` nào chạy được (ví dụ chưa cấu hình khóa Gemini), hệ thống tự chạy trên model mặc định cục bộ nếu model đó là Ollama miễn phí (tuyệt đối không tự chuyển sang model có phí). Khi thiếu số dư nhưng số dư còn dương và thành viên đã xác nhận chi phí (`acknowledgeCost`), bước kiểm tra cho phép chạy tiếp.
- **Ngoại lệ** — Ảnh chụp catalog chưa nạp trả `503` (`CATALOG_UNAVAILABLE`); model ghim tắt/lạ/không phải văn bản, tier rỗng/lạ hoặc thiếu `OLLAMA_BASE_URL` cho model `ollama/` trả `422` (`MODEL_UNRESOLVED`); model đã giải chưa có dòng giá `text` đang hiệu lực trả `422` (`MODEL_UNPRICED`); số dư không đủ trả `402` (`INSUFFICIENT_CREDITS`). Mọi trường hợp bị từ chối đều không tạo lượt chạy, không gọi nhà cung cấp và không trừ credit.
- **Kết quả** — Lượt chạy chỉ được khởi tạo khi mọi bước `llm.text` đã giải được model hợp lệ, có giá và đủ điều kiện số dư.
- **Kiểm thử liên quan** — [LT-UT-01](testing.md#lt-ut-01), [LT-UT-05](testing.md#lt-ut-05), [LT-IT-01](testing.md#lt-it-01), [LT-IT-02](testing.md#lt-it-02).

## UC-LLMTEXT-03 — Thực thi sinh văn bản hoặc JSON và trừ phí theo token thực tế

- **Tác nhân** — Thành viên (chủ lượt chạy) và Nhà cung cấp LLM (Ollama cục bộ hoặc Gemini).
- **Điều kiện trước** — Lượt chạy đã đến bước `llm.text` và được nhận chạy inline trên `Pool.PROVIDER`.
- **Luồng chính** — `LlmTextStepExecutor` giải lại model từ `ModelCatalog`, chọn prompt (ưu tiên `config.prompt`, rồi `input` của bước), bỏ qua trừ phí lúc nhận bước (`chargesOnCompletion() = true`), gọi `LlmClient.generateText` (chế độ `text`) hoặc `LlmClient.generateJson` (chế độ `json`). Khi có kết quả, executor ghi `TextCall.lines(resolvedModel, inputTokens, outputTokens)` vào `StepContext.completionRateLines` và trả JSON đầu ra chứa nội dung, `model`, `provider` và `usage`. Trong giao dịch hoàn tất `REQUIRES_NEW` giữ khóa `workflowRunRepository.lockById(runId)`, `RunStepTransactions.complete` trừ credit theo đúng token thực tế rồi hoàn tất CAS.
- **Luồng thay thế** — Với model `ollama/<tag>`, yêu cầu đi tới `OLLAMA_BASE_URL/chat/completions` kèm `reasoning_effort: "none"`, chi phí `0` credit, chờ tối đa `OLLAMA_TEXT_TIMEOUT` (110 giây). Với bản ghi cũ trong DB có cả `model` và `tier`, ghim `model` luôn thắng cho cả định tuyến lẫn tính phí.
- **Ngoại lệ** — Cả `config.prompt` và `input` rỗng lỗi `EMPTY_PROMPT` (0 lần gọi nhà cung cấp, 0 credit). Model bị tắt giữa chừng lỗi `MODEL_UNRESOLVED` (0 credit). Prompt cộng `maxOutputTokens` vượt `OLLAMA_CONTEXT_LENGTH` (16384) lỗi `provider_request_failed` trước khi gửi. Mọi lỗi nhà cung cấp (`provider_timeout`, `provider_quota_exceeded`, `provider_unavailable`, `provider_request_failed`, `provider_response_invalid`) ghi 0 credit và không log nội dung prompt/câu trả lời/thân lỗi gốc. Nếu số dư tụt dưới chi phí thực tế lúc hoàn tất, bước chuyển `ERROR` với `INSUFFICIENT_CREDITS` (không đánh dấu `COMPLETED`, không làm âm ví); nếu CAS thất bại sau khi trừ, giao dịch hoàn tác nguyên tử.
- **Kết quả** — Đầu ra văn bản/JSON cùng thống kê `usage` được lưu cho bước kế tiếp và ví chỉ bị trừ đúng chi phí token thực tế khi bước hoàn tất thành công.
- **Kiểm thử liên quan** — [LT-UT-02](testing.md#lt-ut-02), [LT-UT-04](testing.md#lt-ut-04), [LT-UT-06](testing.md#lt-ut-06), [LT-IT-01](testing.md#lt-it-01), [LT-IT-02](testing.md#lt-it-02), [LT-IT-03](testing.md#lt-it-03).

## Tham số và lược đồ đóng

`llm.text` khai báo lược đồ đóng trong `StepParamSchemas` (công bố qua `GET /api/v1/step-types` với `declared: true`, `closed: true`). Khóa ghim `model` và `tier` ở cấp trên cùng luôn được miễn `UNKNOWN_KEY` và kiểm tra bởi `StepPins` khi lưu.

| Khóa | Kiểu | Bắt buộc | Giới hạn / Mặc định | Ghi chú |
|---|---|---|---|---|
| `prompt` | `text` | Không | Tối đa `32000` code point | Nếu vắng hoặc toàn khoảng trắng, bước dùng `input` đã giải của bước trước; cả hai rỗng sẽ lỗi `EMPTY_PROMPT`. |
| `systemInstruction` | `text` | Không | Tối đa `8000` code point | Bỏ qua trong yêu cầu gửi nhà cung cấp khi `null`. |
| `outputFormat` | `choice` | Không | `text`, `json` · mặc định `"text"` | `text` gọi `LlmClient.generateText`; `json` gọi `LlmClient.generateJson`. |
| `responseSchema` | `json` | Không | Đối tượng JSON hợp lệ | Chỉ hợp lệ khi `outputFormat = "json"` và phải là JSON object; vi phạm bị từ chối khi lưu. |
| `temperature` | `number` | Không | `0..2` · mặc định `0.7` | Truyền trực tiếp cho yêu cầu sinh văn bản/JSON. |
| `maxOutputTokens` | `integer` | Không | `1..8192` · mặc định `1024` | Ngân sách token đầu ra tối đa. |

Đầu ra của bước là chuỗi JSON chứa nội dung cùng thông tin model và token đã dùng:

- Chế độ `text`: `{"text":"...","model":"<modelKey>","provider":"<providerKey>","usage":{"inputTokens":N,"outputTokens":M}}`
- Chế độ `json`: `{"json":{...},"model":"<modelKey>","provider":"<providerKey>","usage":{"inputTokens":N,"outputTokens":M}}`

## Cấu hình ứng dụng (`flowcortex.llm.text.*`)

Khai báo qua `LlmTextProperties` và `application.yml`:

| Khóa cấu hình | Biến môi trường | Mặc định | Mục đích |
|---|---|---|---|
| `flowcortex.llm.text.default-model` | `FLOWCORTEX_LLM_TEXT_DEFAULT_MODEL` | `ollama/qwen3.5:4b` (từ `flowcortex.llm.local-model`) | Model ưu tiên đầu tiên khi bước `llm.text` không ghim `model` và không ghim `tier`. |
| `flowcortex.llm.text.estimate-input-tokens` | `FLOWCORTEX_LLM_TEXT_ESTIMATE_INPUT_TOKENS` | `1000` | Số token đầu vào ước lượng dùng cho lớp chặn số dư trước khi chạy. |
| `flowcortex.llm.text.estimate-output-tokens` | `FLOWCORTEX_LLM_TEXT_ESTIMATE_OUTPUT_TOKENS` | `500` | Số token đầu ra ước lượng dùng cho lớp chặn số dư trước khi chạy. |
| `flowcortex.llm.text.max-runtime` | — | `2m` | Thời gian chạy tối đa cho mỗi lần gọi inline trên `Pool.PROVIDER`. |

## Thứ tự định tuyến ghim (`ModelCatalog`)

`LlmTextStepExecutor` ghi đè `routesModel() = true` (các bước cũ như `translate` giữ `routesModel() = false`). Cả `CatalogRunStartGuard`, `CreditRunStartGuard` và `LlmTextStepExecutor` đều giải model qua `ModelCatalog.resolve(ModelResolveRequest)` trên ảnh chụp in-memory (`CatalogSnapshotHolder`), không truy vấn DB trong đường nóng:

1. **Kiểm tra capability**: ảnh chụp chưa nạp → `CATALOG_UNAVAILABLE` (HTTP `503`); capability không tồn tại → `UNKNOWN_CAPABILITY`; capability đang tắt → `CAPABILITY_DISABLED`.
2. **Chuẩn hóa ghim**: chuỗi `null`, rỗng hoặc chỉ gồm khoảng trắng được coi như không ghim.
3. **Ưu tiên `model` trên `tier`**: nếu có `model`, tra đúng dòng đó trong capability (kể cả khi bản ghi cũ trong DB có cả `model` và `tier`). Không tự chuyển dự phòng khi model bị tắt, chưa triển khai, nhà cung cấp chưa sẵn sàng hoặc không tồn tại.
4. **Ghim `tier`**: khi không có `model` và có `tier`, chọn dòng chạy được (`enabled && !notImplemented && READY`) có `modelKey` nhỏ nhất theo thứ tự từ điển trong tier đó; không có dòng nào → `NO_MODEL_IN_TIER`. Riêng `llm.text` ghim `cheap` mà không có dòng `cheap` nào chạy được (chưa có khóa Gemini) thì dùng model mặc định nếu nó chạy trên Ollama miễn phí; không bao giờ chuyển sang model mặc định có phí. Khi soạn hoặc nhập workflow, ghim `cheap` vẫn chỉ lưu được nếu có dòng `cheap` chạy được (`TIER_NOT_OFFERED`).
5. **Không ghim (`llm.text`)**: ưu tiên `flowcortex.llm.text.default-model` nếu đang chạy được → dòng nhỏ nhất theo `modelKey` thuộc tier `standard` → dòng chạy được duy nhất → ngược lại từ chối `AMBIGUOUS`. Các lời gọi `ModelCatalog.resolve(capability, null)` của capability khác giữ nguyên hợp đồng `AMBIGUOUS`.

Migration `V2026.12.16.100__llm_text_catalog_and_rates.sql` seed capability `llm.text` (`generate/generate`), hai model Gemini (`gemini-3.5-flash-lite` tier `cheap`, `gemini-3.8-flash` tier `standard`), bảng giá token `rate_card_ref = 'text'` theo từng model (`per_1m_tokens_in` / `per_1m_tokens_out`, thỏa `ck_rate_card_text_shape`) và dòng giá danh mục `rate_card_ref = 'llm.text'`. Migration `V2026.12.23.720__ollama_default_text_model.sql` thêm model mặc định `ollama/qwen3.5:4b` (tier `standard`, bật sẵn, 0 credit).

## Tính phí kết hợp và mã lỗi chính

| Mã lỗi | Tầng / Trạng thái | Khi nào xảy ra | Tác động ví |
|---|---|---|---|
| `MODEL_UNRESOLVED` | HTTP `422` (lúc bắt đầu) hoặc `run_step.error_code` (lúc chạy) | Model ghim tắt/lạ/không phải văn bản, tier rỗng/lạ, hoặc model bị tắt giữa lúc bắt đầu và lúc chạy bước. Thông báo song ngữ `vi`/`en` không lộ tên provider hay cấu hình. | 0 credit |
| `MODEL_UNPRICED` | HTTP `422` (lúc bắt đầu, khi credit bật) | Model `llm.text` đã giải thiếu dòng `rate_card` `ref='text'` đang hiệu lực cho đầu vào hoặc đầu ra. | 0 credit |
| `INSUFFICIENT_CREDITS` | HTTP `402` (lúc bắt đầu) hoặc `run_step.error_code` (lúc hoàn tất) | Số dư không đủ mức ước lượng ban đầu hoặc tụt dưới chi phí token thực tế lúc hoàn tất bước. | 0 credit (không âm ví) |
| `EMPTY_PROMPT` | `run_step.error_code` | Cả `config.prompt` lẫn `input` của bước đều thiếu, rỗng hoặc chỉ có khoảng trắng. | 0 credit, 0 lần gọi nhà cung cấp |
| `provider_timeout`, `provider_quota_exceeded`, `provider_unavailable`, `provider_request_failed`, `provider_response_invalid` | `run_step.error_code` | Nhà cung cấp quá giờ, hết hạn mức, lỗi kết nối/upstream, chặn an toàn hoặc trả JSON sai định dạng. | 0 credit |

## Chạy trên Ollama (`ollama/<tag>`)

Mặc định mọi lời gọi văn bản chạy trên Ollama cục bộ, miễn phí và không cần khóa: `ollama/qwen3.5:4b` cho văn bản, `ollama/bge-m3` cho embedding. `.env.example` đặt sẵn `COMPOSE_PROFILES=local-llm` và `OLLAMA_BASE_URL`. Model bắt đầu bằng `ollama/` đi tới `OLLAMA_BASE_URL/chat/completions` (bỏ tiền tố, không cần khóa) kèm `reasoning_effort: "none"`. Backend ước lượng trước độ dài prompt cộng `maxOutputTokens` theo `OLLAMA_CONTEXT_LENGTH` (mặc định 16384) để tránh Ollama tự cắt âm thầm. Danh mục có thêm `ollama/qwen2.5:3b` (không tier, tắt sẵn, 0 credit) để quản trị viên bật sau khi `ollama pull qwen2.5:3b`. Khi `OLLAMA_BASE_URL` trống, model `ollama/` bị từ chối lúc bắt đầu với `422 MODEL_UNRESOLVED` (`PROVIDER_UNAVAILABLE`). Thời gian chờ mỗi lần gọi là `OLLAMA_TEXT_TIMEOUT` (mặc định `110s`); `finish_reason` khác `stop` trả `provider_response_invalid`.

## Sơ đồ use case

![Use case bước sinh văn bản llm.text](diagrams/images/use-case.svg)

[Nguồn PlantUML](diagrams/source/use-case.puml)

## Sơ đồ hoạt động

![Hoạt động định tuyến ghim, sinh văn bản và tính phí llm.text](diagrams/images/activity.svg)

[Nguồn PlantUML](diagrams/source/activity.puml)

## Sơ đồ tuần tự

![Tuần tự kiểm tra đầu lượt, thực thi llm.text và trừ phí lúc hoàn tất](diagrams/images/sequence.svg)

[Nguồn PlantUML](diagrams/source/sequence.puml)

## Sơ đồ lớp miền

![Các lớp miền của bước llm.text và định tuyến ghim](diagrams/images/domain-class.svg)

Sơ đồ mô tả cấu hình bước (`LlmTextConfig`), yêu cầu giải model (`ModelResolveRequest`), danh mục in-memory (`ModelCatalog`), bộ thực thi bước (`LlmTextStepExecutor`), cổng gọi nhà cung cấp (`LlmClient`) và bảng dòng giá token (`TextCall`). [Nguồn PlantUML](diagrams/source/domain-class.puml)

## Kiểm thử

Danh mục chi tiết từng ca kiểm thử Unit, Integration và Thủ công nằm tại [testing.md](testing.md):

- **Unit test (backend):** [LT-UT-01](testing.md#lt-ut-01) đến [LT-UT-06](testing.md#lt-ut-06).
- **Integration test (backend):** [LT-IT-01](testing.md#lt-it-01) đến [LT-IT-03](testing.md#lt-it-03) (tiêu biểu: [Bước không ghim dùng mô hình mặc định và trừ chi phí token thực](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/LlmTextPinRoutingIT.java#L135)).
- **Nghiệm thu thủ công:** [LT-AC-01](testing.md#lt-ac-01).
