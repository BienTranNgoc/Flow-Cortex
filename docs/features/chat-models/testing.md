# Kiểm thử mô hình chat và sổ sử dụng

Danh mục ca tiêu biểu cho [UC-CHATMODEL-01](README.md#uc-chatmodel-01--cấu-hình-chuỗi-mô-hình-chat), [UC-CHATMODEL-02](README.md#uc-chatmodel-02--định-tuyến-lượt-chat-có-dự-phòng-và-ghi-sổ-sử-dụng) và [UC-CHATMODEL-03](README.md#uc-chatmodel-03--xem-và-xuất-báo-cáo-mức-dùng-và-chi-phí-chat).

## Unit test

### CHATMODEL-UT-01

- **Use case:** UC-CHATMODEL-02
- **Mục tiêu:** Kiểm tra đầy đủ cơ chế thử lại và chuyển mô hình dự phòng của `ChatGateway`: thử lại sau gián đoạn rồi chuyển sang mô hình kế tiếp; không thử lại/chuyển sau khi đã có chữ đầu tiên hoặc lời gọi công cụ; các vòng công cụ tiếp theo giữ nguyên mô hình; bỏ qua mô hình đang nghỉ/thiếu khóa/đang tắt nhưng không bỏ mô hình cuối; báo lại lần thử lỗi có thể đã tốn token và dừng ngay khi người dùng bấm dừng trong lúc chờ thử lại.
- **Điều kiện & dữ liệu:** Các chuỗi mô hình giả lập lỗi kết nối, từ chối, cooldown và tín hiệu hủy trên `ChatGatewayTest`.
- **Bước:** Thực thi các ca kiểm thử trong `ChatGatewayTest`.
- **Kết quả mong đợi:** Chuyển dự phòng và ghi nhận `abandonedUsage` chính xác theo từng kịch bản; không gọi thêm mô hình sau khi hủy.
- **Bằng chứng:** [`ChatGatewayTest`](../../../backend/modules/llm/src/test/java/com/flowcortex/llm/gateway/ChatGatewayTest.java#L142).

### CHATMODEL-UT-02

- **Use case:** UC-CHATMODEL-02
- **Mục tiêu:** Mô hình Gemini được mô tả dùng mức suy nghĩ (`LEVEL`) nhận mức thấp nhất thay vì `thinkingBudget`.
- **Điều kiện & dữ liệu:** Yêu cầu chat stream tới mô hình Gemini có cấu hình `LEVEL`.
- **Bước:** Kiểm tra tham số gửi đi trong `GeminiChatStreamTest`.
- **Kết quả mong đợi:** Payload chứa mức suy nghĩ thấp nhất theo mô tả mô hình.
- **Bằng chứng:** [`GeminiChatStreamTest`](../../../backend/modules/llm/src/test/java/com/flowcortex/llm/gemini/GeminiChatStreamTest.java).

### CHATMODEL-UT-03

- **Use case:** UC-CHATMODEL-02
- **Mục tiêu:** `TurnRunner` cộng dồn token qua mọi vòng gọi công cụ và xác định đúng `usage_state` cho lượt thất bại sau vòng đã đếm (`partial`), lượt thất bại không đếm được (`unknown`), lượt bị dừng (`partial`) và lượt bị chặn (`known`).
- **Điều kiện & dữ liệu:** Các kịch bản nhiều vòng công cụ, lỗi, dừng và chặn trong `TurnRunnerTest`.
- **Bước:** Chạy `TurnRunner` cho từng kịch bản kết thúc.
- **Kết quả mong đợi:** Tổng token và `usage_state` phản ánh đúng dữ liệu thực tế nhận được.
- **Bằng chứng:** [`TurnRunnerTest`](../../../backend/modules/chat/src/test/java/com/flowcortex/chat/turn/TurnRunnerTest.java).

### CHATMODEL-UT-04

- **Use case:** UC-CHATMODEL-02
- **Mục tiêu:** `TurnUsageLedger` ghi `known` kèm chi phí, ghi `NULL` (không phải `0`) cho lượt `unknown`, đánh dấu `partial` khi có lần thử bỏ dở, giữ token khi giá không đọc được, bỏ qua lượt chưa gọi mô hình và nuốt lỗi DB để không làm hỏng câu trả lời.
- **Điều kiện & dữ liệu:** `JdbcTemplate` và `LlmTextCosts` giả lập trong `TurnUsageLedgerTest`.
- **Bước:** Gọi `ledger.record(...)` và `ledger.recordSwept(...)` cho từng kịch bản.
- **Kết quả mong đợi:** Ghi đúng bộ giá trị cột và không ném ngoại lệ khi DB lỗi.
- **Bằng chứng:** [Ghi lượt đã đếm](../../../backend/modules/chat/src/test/java/com/flowcortex/chat/turn/TurnUsageLedgerTest.java#L54) · [Lượt unknown ghi NULL](../../../backend/modules/chat/src/test/java/com/flowcortex/chat/turn/TurnUsageLedgerTest.java#L63) · [Lần thử bỏ dở là partial](../../../backend/modules/chat/src/test/java/com/flowcortex/chat/turn/TurnUsageLedgerTest.java#L72) · [Lỗi ghi sổ không ném lỗi](../../../backend/modules/chat/src/test/java/com/flowcortex/chat/turn/TurnUsageLedgerTest.java#L105).

## Component test

### CHATMODEL-CT-01

- **Use case:** UC-CHATMODEL-01
- **Mục tiêu:** Màn hình **Mô hình chat** cho phép thêm mô hình, sắp xếp lại bằng bàn phím, xóa về mặc định, hiển thị chế độ chỉ đọc khi thiếu quyền sửa, và báo lỗi kèm thử lại khi máy chủ lỗi.
- **Điều kiện & dữ liệu:** Thành phần `ChatChainView` với các quyền xem/sửa và phản hồi lỗi API.
- **Bước:** Tương tác thêm, đổi thứ tự bằng bàn phím, xóa danh sách và kiểm tra chế độ chỉ đọc trong `ChatChainView.test.tsx`.
- **Kết quả mong đợi:** Gửi đúng mảng `models` theo thứ tự đã chọn và ẩn nút sửa khi chỉ có quyền xem.
- **Bằng chứng:** [`ChatChainView.test.tsx`](../../../admin/src/features/modelCatalog/ChatChainView.test.tsx).

### CHATMODEL-CT-02

- **Use case:** UC-CHATMODEL-03
- **Mục tiêu:** Trang `/chat/usage` hiển thị tổng hợp theo ngày, mô hình, thành viên, phân biệt nhãn thiếu số liệu thay vì `0`, gọi đúng API xuất CSV và xử lý kiểm soát quyền trên controller web slice.
- **Điều kiện & dữ liệu:** Thành phần `ChatUsagePage` và web slice `AdminChatUsageControllerTest`.
- **Bước:** Chạy các kịch bản hiển thị bảng, phân trang, xuất CSV và lỗi quyền.
- **Kết quả mong đợi:** Hiển thị chuẩn xác nhãn thiếu số liệu và đúng tham số truy vấn.
- **Bằng chứng:** [`ChatUsagePage.test.tsx`](../../../admin/src/features/chat/ChatUsagePage.test.tsx) · [`AdminChatUsageControllerTest`](../../../backend/modules/chat/src/test/java/com/flowcortex/chat/web/AdminChatUsageControllerTest.java).

## Integration test

### CHATMODEL-IT-01

- **Use case:** UC-CHATMODEL-01, UC-CHATMODEL-02
- **Mục tiêu:** Chạy trọn luồng từ cấu hình chuỗi `PUT /api/v1/admin/ai/chat-chain` (kèm audit `chat_chain.update`, từ chối người không có quyền và chuỗi không hợp lệ) tới lượt chat chuyển dự phòng, cộng token nhiều vòng công cụ, tính `cost_credits`, giữ nguyên kết quả `done` khi bảng sổ sử dụng lỗi và xử lý mô hình mặc định chưa có giá.
- **Điều kiện & dữ liệu:** Ứng dụng Spring Boot đầy đủ trong `ChatChainIT` với `StubChatClient` và bảng giá `rate_card`.
- **Bước:** Đặt chuỗi, gửi tin nhắn qua các kịch bản fallback/lỗi sau chữ đầu/bảng sổ lỗi, đọc/xóa chuỗi và kiểm tra bảng `chat_turn_usage`, `admin_audit_event`.
- **Kết quả mong đợi:** Chuỗi định tuyến, số token, `usage_state`, chi phí và bản ghi audit khớp hoàn toàn đặc tả.
- **Bằng chứng:** [Fallback nhiều vòng công cụ](../../../backend/boot/app/src/test/java/com/flowcortex/app/chat/ChatChainIT.java#L60) · [Mô hình mặc định chưa có giá](../../../backend/boot/app/src/test/java/com/flowcortex/app/chat/ChatChainIT.java#L83) · [Lỗi sau chữ đầu không fallback](../../../backend/boot/app/src/test/java/com/flowcortex/app/chat/ChatChainIT.java#L95) · [Lỗi ghi sổ giữ nguyên câu trả lời](../../../backend/boot/app/src/test/java/com/flowcortex/app/chat/ChatChainIT.java#L113) · [Đọc, lưu, xóa chuỗi và ghi audit](../../../backend/boot/app/src/test/java/com/flowcortex/app/chat/ChatChainIT.java#L129).

### CHATMODEL-IT-02

- **Use case:** UC-CHATMODEL-03
- **Mục tiêu:** Báo cáo mức dùng tính đúng tổng theo ngày Việt Nam, theo mô hình, theo thành viên (có phân trang), tách riêng `partial`/`unknown`/`unpriced`, xuất CSV chuẩn, che email khi thiếu `user.account.view_pii`, ghi audit `chat_usage.export` khi xuất email đầy đủ (trả `503` nếu không ghi được audit) và từ chối tham số sai (`400`).
- **Điều kiện & dữ liệu:** Dữ liệu mẫu trong `chat_turn_usage` phủ hai ngày theo giờ Việt Nam và hai tài khoản quản trị (có và không có `user.account.view_pii`).
- **Bước:** Gọi các tuyến `/api/v1/admin/chat/usage`, `/members`, `/export` với từng tài khoản và tham số lỗi.
- **Kết quả mong đợi:** Số liệu, che PII, bản ghi audit và mã lỗi `503`/`400` đều chính xác.
- **Bằng chứng:** [Tổng hợp ngày/mô hình/thành viên](../../../backend/boot/app/src/test/java/com/flowcortex/app/chat/AdminChatUsageIT.java#L51) · [Xuất CSV thành viên](../../../backend/boot/app/src/test/java/com/flowcortex/app/chat/AdminChatUsageIT.java#L77) · [Che email khi thiếu quyền PII](../../../backend/boot/app/src/test/java/com/flowcortex/app/chat/AdminChatUsageIT.java#L96) · [Audit xuất email đầy đủ và chặn 503](../../../backend/boot/app/src/test/java/com/flowcortex/app/chat/AdminChatUsageIT.java#L112) · [Tham số sai trả 400](../../../backend/boot/app/src/test/java/com/flowcortex/app/chat/AdminChatUsageIT.java#L139).

### CHATMODEL-IT-03

- **Use case:** UC-CHATMODEL-02
- **Mục tiêu:** Lượt chat bị bỏ dở do sự cố tiến trình được `TurnSweeper` quét và ghi dòng `chat_turn_usage` với `usage_state = 'unknown'`.
- **Điều kiện & dữ liệu:** Tin nhắn đang ở trạng thái `streaming` quá hạn trong `TurnSweeperIT`.
- **Bước:** Chạy tác vụ quét lượt bị treo.
- **Kết quả mong đợi:** Lượt được đóng với trạng thái lỗi timeout và ghi dòng sổ sử dụng `unknown`.
- **Bằng chứng:** [`TurnSweeperIT`](../../../backend/boot/app/src/test/java/com/flowcortex/app/chat/TurnSweeperIT.java).

## Nghiệm thu thủ công

### CHATMODEL-AC-01

- **Use case:** UC-CHATMODEL-01, UC-CHATMODEL-02, UC-CHATMODEL-03
- **Trạng thái:** Chưa tự động hóa (nghiệm thu đầu cuối với nhà cung cấp LLM thật và kiểm tra tải về tệp CSV).
- **Mục tiêu:** Xác nhận quản trị viên đổi chuỗi mô hình trên giao diện Admin, thành viên gửi tin nhắn sinh ra dòng mức dùng mới trên `/chat/usage`, và tệp CSV tải xuống mở đúng tiếng Việt có dấu, tôn trọng quyền `user.account.view_pii`.
- **Điều kiện & dữ liệu:** Môi trường bật `FLOWCORTEX_CHAT_ENABLED=true`, ít nhất hai mô hình có khóa hợp lệ và hai tài khoản quản trị (có và không có `user.account.view_pii`).
- **Bước:** Đổi thứ tự chuỗi trên Admin, thực hiện hội thoại chat, mở `/chat/usage` đối chiếu số liệu và xuất CSV bằng từng tài khoản.
- **Kết quả mong đợi:** Lượt chat chạy đúng mô hình đầu chuỗi, báo cáo cộng đúng theo ngày Việt Nam và tệp CSV che/hiện email đúng quyền.
