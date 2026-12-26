# Kiểm thử bước sinh văn bản `llm.text` và định tuyến ghim

Danh mục ca tiêu biểu cho [UC-LLMTEXT-01](README.md#uc-llmtext-01--cấu-hình-bước-llmtext-và-ghim-model-hoặc-tier), [UC-LLMTEXT-02](README.md#uc-llmtext-02--kiểm-tra-định-tuyến-và-ước-lượng-tín-dụng-trước-khi-chạy) và [UC-LLMTEXT-03](README.md#uc-llmtext-03--thực-thi-sinh-văn-bản-hoặc-json-và-trừ-phí-theo-token-thực-tế). Ghi kết quả theo [hướng dẫn kiểm thử](../../TESTING.md).

## Unit test

### LT-UT-01

- **Use case:** UC-LLMTEXT-01, UC-LLMTEXT-02
- **Mục tiêu:** Kiểm tra toàn bộ luật giải ghim của `ModelResolver`: ưu tiên `model` trên `tier`, chọn dòng chạy được nhỏ nhất theo từ điển trong `tier`, từ chối `NO_MODEL_IN_TIER`, chuẩn hóa ghim rỗng, chuỗi mặc định của `llm.text`, fallback `cheap` sang model cục bộ Ollama miễn phí (không bao giờ sang model có phí) và giữ hợp đồng `AMBIGUOUS` cho capability khác.
- **Điều kiện & dữ liệu:** Tập danh mục model giả lập trong `ModelResolverTest`.
- **Bước:** Chạy các hàm kiểm tra giải model theo từng tổ hợp ghim và trạng thái model.
- **Kết quả mong đợi:** Mỗi tổ hợp trả chính xác model mục tiêu hoặc mã từ chối tương ứng.
- **Bằng chứng:** [`ModelResolverTest`](../../../backend/modules/llm/src/test/java/com/flowcortex/llm/catalog/ModelResolverTest.java).

### LT-UT-02

- **Use case:** UC-LLMTEXT-03
- **Mục tiêu:** `GeminiLlmClient.generateText` gửi yêu cầu văn bản thuần không kèm `responseMimeType`/`responseSchema`, đọc số token và phiên bản model, ánh xạ chặn an toàn và các lỗi nhà cung cấp (bao gồm timeout) mà không ghi nội dung prompt, câu trả lời hay thân lỗi gốc ra log.
- **Điều kiện & dữ liệu:** Máy chủ HTTP giả lập cho Gemini API trong `GeminiLlmClientTest`.
- **Bước:** Thực thi các ca thành công, chặn an toàn, lỗi HTTP và read timeout.
- **Kết quả mong đợi:** Phân tích đúng kết quả, ánh xạ đúng mã lỗi `provider_*` và log sạch dữ liệu nhạy cảm.
- **Bằng chứng:** [`GeminiLlmClientTest`](../../../backend/modules/llm/src/test/java/com/flowcortex/llm/gemini/GeminiLlmClientTest.java).

### LT-UT-03

- **Use case:** UC-LLMTEXT-01
- **Mục tiêu:** Kiểm tra phân tích cấu hình `LlmTextConfig` và lược đồ đóng `StepParamSchemas`: mặc định khi trống, chuẩn hóa ghim rỗng, ghim kép giữ cả hai để `model` thắng ở resolver, từ chối `responseSchema` ngoài chế độ `json` hoặc không phải JSON object, và kiểm tra biên của cả 6 khóa tham số.
- **Điều kiện & dữ liệu:** Các chuỗi JSON cấu hình hợp lệ và biên lỗi trong `LlmTextConfigTest` và `StepParamSchemasTest`.
- **Bước:** Gọi `LlmTextConfig.parse` và xác thực qua `StepParamSchemas`.
- **Kết quả mong đợi:** Áp dụng đúng giá trị mặc định và từ chối chính xác mọi vi phạm biên hoặc ràng buộc chéo.
- **Bằng chứng:** [`LlmTextConfigTest`](../../../backend/modules/workflow/src/test/java/com/flowcortex/workflow/application/LlmTextConfigTest.java) · [`StepParamSchemasTest`](../../../backend/modules/workflow/src/test/java/com/flowcortex/workflow/application/StepParamSchemasTest.java).

### LT-UT-04

- **Use case:** UC-LLMTEXT-03
- **Mục tiêu:** `LlmTextStepExecutor` thực thi đúng chế độ `text` và `json`, lấy `input` bước khi thiếu `prompt`, ghi `completionRateLines` khi thành công, thất bại với `EMPTY_PROMPT` / `MODEL_UNRESOLVED` / mọi lỗi `provider_*` cùng 0 dòng tính phí.
- **Điều kiện & dữ liệu:** Mock `LlmClient` và `ModelCatalog` trong `LlmTextStepExecutorTest`.
- **Bước:** Thực thi bước cho từng kịch bản đầu vào, chế độ và lỗi.
- **Kết quả mong đợi:** Đầu ra JSON đúng cấu trúc, chỉ ghi `completionRateLines` khi gọi LLM thành công.
- **Bằng chứng:** [`LlmTextStepExecutorTest`](../../../backend/modules/workflow/src/test/java/com/flowcortex/workflow/application/LlmTextStepExecutorTest.java).

### LT-UT-05

- **Use case:** UC-LLMTEXT-02
- **Mục tiêu:** Các guard đầu lượt chạy (`CatalogRunStartGuard` và `CreditRunStartGuard`) truyền đúng ghim/mặc định vào `ModelResolveRequest`, báo `NO_MODEL_IN_TIER` theo `stepOrder`, ước lượng phí model `llm.text` (gồm cả bước con `iterate`), từ chối nhanh `MODEL_UNPRICED` và từ chối khi số dư thấp (trừ khi `acknowledgeCost`).
- **Điều kiện & dữ liệu:** Mock `ModelCatalog` và `CreditAccounts` trong `CatalogRunStartGuardTest` và `CreditRunStartGuardTest`.
- **Bước:** Chạy kiểm tra trước khi bắt đầu lượt chạy cho từng cấu hình workflow.
- **Kết quả mong đợi:** Chặn sớm trước khi tạo lượt chạy khi thiếu model, thiếu giá hoặc thiếu số dư.
- **Bằng chứng:** [`CatalogRunStartGuardTest`](../../../backend/modules/workflow/src/test/java/com/flowcortex/workflow/application/CatalogRunStartGuardTest.java) · [`CreditRunStartGuardTest`](../../../backend/modules/workflow/src/test/java/com/flowcortex/workflow/application/CreditRunStartGuardTest.java).

### LT-UT-06

- **Use case:** UC-LLMTEXT-03
- **Mục tiêu:** `RunStepTransactions` bỏ qua trừ phí khi nhận bước `chargesOnCompletion`, trừ nguyên tử theo `completionRateLines` lúc hoàn tất, chuyển lỗi `INSUFFICIENT_CREDITS` nếu ví tụt số dư lúc hoàn tất, không trừ ví khi CAS muộn và hoàn tác nguyên tử nếu mất CAS sau khi trừ; đồng thời giữ nguyên trừ `rateLines(config)` lúc nhận bước cho bước tính giá trước.
- **Điều kiện & dữ liệu:** Mock repository và `CreditAccounts` trong `RunStepTransactionsTest`.
- **Bước:** Chạy các kịch bản `charge` và `complete` cho cả bước trừ sau và bước trừ trước.
- **Kết quả mong đợi:** Đảm bảo không trừ trùng, không trừ âm ví và hoàn tác trọn vẹn khi thua CAS.
- **Bằng chứng:** [`RunStepTransactionsTest`](../../../backend/modules/workflow/src/test/java/com/flowcortex/workflow/application/RunStepTransactionsTest.java).

## Integration test

### LT-IT-01

- **Use case:** UC-LLMTEXT-02, UC-LLMTEXT-03
- **Mục tiêu:** Kiểm tra tích hợp đầu cuối toàn bộ định tuyến ghim và tính phí: không ghim (mặc định), ghim `model`, ghim `tier`, ghim rỗng, ghim kép trong DB (`model` thắng cả định tuyến lẫn tính phí), từ chối `422` không trừ phí khi model tắt/lạ/không phải văn bản hoặc tier rỗng/lạ, từ chối `402` khi ví đủ cho mặc định nhưng thiếu cho model cao cấp đã ghim, lỗi nhà cung cấp = 0 credit và prompt rỗng = 0 credit.
- **Điều kiện & dữ liệu:** Ứng dụng Spring Boot đầy đủ trong `LlmTextPinRoutingIT`.
- **Bước:** Khởi chạy và kiểm tra kết quả, mã lỗi HTTP và `credit_ledger` cho từng kịch bản.
- **Kết quả mong đợi:** Định tuyến model, số tiền trừ thực tế theo token và các nhánh từ chối 0 credit đều chính xác.
- **Bằng chứng:** [`LlmTextPinRoutingIT`](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/LlmTextPinRoutingIT.java#L135).

### LT-IT-02

- **Use case:** UC-LLMTEXT-02, UC-LLMTEXT-03
- **Mục tiêu:** Khi không cấu hình bất kỳ khóa API ngoài nào, model cục bộ Ollama mặc định (`ollama/qwen3.5:4b`, 0 credit) phục vụ được bước không ghim, ghim `standard` và ghim `cheap`.
- **Điều kiện & dữ liệu:** Môi trường test không có `GEMINI_API_KEY` trong `OllamaLlmTextIT`.
- **Bước:** Chạy `withoutAnyKeyTheDefaultModelServesEveryTierAStepMayAskFor`.
- **Kết quả mong đợi:** Cả ba dạng ghim chạy thành công trên model Ollama miễn phí.
- **Bằng chứng:** [`OllamaLlmTextIT`](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/OllamaLlmTextIT.java).

### LT-IT-03

- **Use case:** UC-LLMTEXT-02, UC-LLMTEXT-03
- **Mục tiêu:** Xác nhận mọi slot văn bản, chat và embedding mặc định trỏ về model Ollama cục bộ và các mốc timeout mặc định nằm dưới giới hạn bao ngoài của bước.
- **Điều kiện & dữ liệu:** Cấu hình đóng gói mặc định trong `ShippedGeminiSlotsTest`.
- **Bước:** Chạy `everyTextCallRunsOnTheLocalModelsWhenNothingIsSet` và `theShippedTimeoutsStayUnderTheLimitsTheyAreBoundBy`.
- **Kết quả mong đợi:** Không phụ thuộc khóa ngoài ở cấu hình mặc định và timeout hợp lệ.
- **Bằng chứng:** [`ShippedGeminiSlotsTest`](../../../backend/boot/app/src/test/java/com/flowcortex/app/llm/ShippedGeminiSlotsTest.java).

## Nghiệm thu thủ công

### LT-AC-01

- **Use case:** UC-LLMTEXT-01, UC-LLMTEXT-02, UC-LLMTEXT-03
- **Trạng thái:** Chưa tự động hóa (giao diện soạn workflow cho `llm.text` là đợt tiếp theo; nghiệm thu với Ollama/Gemini thật).
- **Mục tiêu:** Chạy một workflow chứa bước `llm.text` (cả chế độ `text` và `json`) trên môi trường có `COMPOSE_PROFILES=local-llm` hoặc `GEMINI_API_KEY` thật, kiểm tra định dạng JSON đầu ra và bút toán `credit_ledger`.
- **Điều kiện & dữ liệu:** Workflow có bước `llm.text`, dịch vụ Ollama chạy `qwen3.5:4b` hoặc Gemini có khóa và tài khoản thành viên.
- **Bước:** Tạo và chạy workflow qua API, đối chiếu kết quả bước, số token `usage` và số credit bị trừ trong sổ credit.
- **Kết quả mong đợi:** Đầu ra đúng schema/chế độ, Ollama trừ 0 credit, Gemini trừ đúng theo bảng giá token hiện hành.
