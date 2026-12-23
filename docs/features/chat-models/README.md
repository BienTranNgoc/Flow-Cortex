# Mô hình chat và sổ sử dụng

Quản trị viên chọn và xếp thứ tự các mô hình mà chat của thành viên hỏi. Mô hình đầu lỗi trước khi trả lời thì mô hình kế tiếp thay thế. Mỗi lượt chat để lại một dòng sử dụng: mô hình đã trả lời, token vào và ra, chi phí, kết cục.

Chat chỉ chạy khi `FLOWCORTEX_CHAT_ENABLED` bật (mặc định tắt). Khi chưa chọn mô hình nào, chat dùng `flowcortex.chat.model`: một mô hình, hoặc nhiều mô hình cách nhau bằng dấu phẩy và được hỏi theo thứ tự.

## Ca sử dụng

```mermaid
flowchart LR
  admin([Quản trị viên]) --> view["Xem danh sách mô hình chat<br/>(ai.model.view)"]
  admin --> set["Chọn, xếp thứ tự, xóa về mặc định<br/>(ai.model.update, ghi audit)"]
  member([Thành viên]) --> ask["Gửi tin nhắn trong Trò chuyện"]
  ask -. ghi .-> ledger[("chat_turn_usage")]
  admin --> report["Xem và xuất báo cáo mức dùng<br/>(ai.model.view)"]
  ledger -. đọc .-> report
```

## Luồng một lượt chat

```mermaid
flowchart TD
  start([Lượt chat bắt đầu]) --> chain{Quản trị viên đã chọn mô hình?}
  chain -- Có --> filter["Bỏ mô hình thiếu khóa, đang tắt hoặc đang nghỉ<br/>(mô hình cuối không bị bỏ vì đang nghỉ)"]
  chain -- Không --> default["Mô hình mặc định"]
  filter --> call["Hỏi mô hình"]
  default --> call
  call --> result{Kết quả}
  result -- "Lỗi, chưa có chữ hay lời gọi công cụ" --> retry{Còn lần thử hoặc mô hình khác?}
  retry -- Có --> call
  retry -- Không --> record
  result -- "Lỗi sau khi đã có chữ hoặc lời gọi công cụ" --> record
  result -- "Trả lời có gọi công cụ" --> tools["Chạy công cụ, vòng sau giữ nguyên mô hình"]
  tools --> call
  result -- "Trả lời xong, bị chặn hoặc dừng" --> record["Kết thúc lượt, rồi ghi sổ sử dụng"]
  record --> done([Hết lượt])
```

- Lỗi kết nối và quá giờ: thử lại một lần sau 1 giây, rồi chuyển mô hình (`flowcortex.llm.chat.attempts`, `retry-waits`). Hết hạn mức hoặc bị từ chối: chuyển ngay. Lỗi được tính vào bộ nghỉ mô hình dùng chung với các slot khác.
- `flowcortex.chat.turn-timeout` vẫn giới hạn cả lượt.
- Thành viên bấm dừng trong lúc chờ thử lại thì không hỏi thêm mô hình nào.
- Mô hình Gemini có mô tả dùng mức suy nghĩ (`LEVEL`) nhận mức thấp nhất của nó; mô hình dùng ngân sách (`BUDGET`) hoặc chưa có mô tả nhận `thinkingBudget`.

## Chọn mô hình

Trang **Danh mục mô hình**, tab **Mô hình chat**. Chỉ mô hình vừa trả lời theo luồng vừa gọi được công cụ mới chọn được: hiện là `gemini-3.5-flash-lite`, `gemini-3.8-flash` và `ollama/qwen3.5:4b`. Tối đa 5 mô hình, không lặp; danh sách rỗng là quay về mặc định. Mỗi lần lưu ghi audit `chat_chain.update`. Lượt chat bắt đầu sau khi lưu dùng danh sách mới.

API: `GET` và `PUT /api/v1/admin/ai/chat-chain`.

## Sổ sử dụng `chat_turn_usage`

| `usage_state` | Ý nghĩa |
|---|---|
| `known` | Nhà cung cấp trả số token của mọi vòng. Token là tổng các vòng, kể cả vòng gọi công cụ. |
| `partial` | Có vòng bị cắt, không có số đếm, hoặc có lần thử lỗi có thể đã tốn token trước khi thử lại hay chuyển mô hình. Token của lần thử đó không được cộng, nên token và chi phí là mức tối thiểu. |
| `unknown` | Không có số đếm nào. Token và chi phí là `NULL`, không phải 0. |

- `outcome`: `done`, `stopped`, `failed`, hoặc `discarded` (lượt có trả lời nhưng không ai giữ lại).
- `cost_credits` tính theo bảng giá `text` tại lúc ghi, chưa làm tròn lên. Mô hình chưa có giá thì để `NULL`. Sổ này không trừ credit của thành viên.
- Ghi sổ lỗi chỉ ghi log `chat.usage outcome=write_failed`; câu trả lời thành viên đã nhận giữ nguyên.

## Báo cáo mức dùng và chi phí

Trang **Trò chuyện > Mức dùng và chi phí** (`/chat/usage`, quyền `ai.model.view`) cộng sổ sử dụng theo ngày, theo mô hình và theo thành viên (có phân trang).

- Ngày tính theo giờ Việt Nam. Mặc định 30 ngày gần nhất, tối đa 366 ngày.
- Lượt đếm một phần, lượt không đếm được và lượt chưa có giá nằm ở cột riêng. Tổng thiếu các lượt đó được ghi "ít nhất"; không có số nào thì ghi "Không có số liệu", không ghi 0.
- Mỗi bảng xuất được CSV, tối đa 1000 dòng. Ô không có số liệu để trống.
- Email thành viên bị che trên bảng và trong tệp, trừ khi người gọi có quyền `user.account.view_pii`. Tệp có email đầy đủ được ghi audit `chat_usage.export` trước khi đọc email; không ghi được thì trả `503` và không có tệp.
- Chi phí tính bằng credit theo bảng giá lúc lượt chạy, không phải tiền nhà cung cấp thu.

API: `GET /api/v1/admin/chat/usage`, `/usage/members`, `/usage/export?by=day|model|member`.

## Giới hạn

- Mô hình mặc định `ollama/qwen3.5:4b` chạy trên máy chủ của bạn, chi phí 0 credit. Cửa sổ ngữ cảnh là 16384 token (`OLLAMA_CONTEXT_LENGTH`), trong đó câu trả lời dùng tối đa 4096. Khi 20 tin nhắn gần nhất có thể vượt phần còn lại, các tin cũ nhất được bỏ bớt cho vừa, và lịch sử gửi đi luôn bắt đầu bằng một tin của thành viên. Lượt chat chỉ thất bại (`rejected`, được hoàn lượt) khi riêng tin nhắn cuối, cùng chỉ dẫn, công cụ và kết quả công cụ của lượt đó, đã không vừa.
- Nếu đặt `FLOWCORTEX_CHAT_MODEL=gemini-3.5-flash`: mô hình này chưa có mô tả và giá, nên lượt chạy có token nhưng không có chi phí, và không xếp được vào danh sách.

## Ca kiểm thử

| Ca | Kiểm thử |
|---|---|
| Thử lại rồi chuyển mô hình; không chuyển sau chữ đầu tiên hoặc lời gọi công cụ; các vòng sau giữ mô hình; bỏ mô hình đang nghỉ, thiếu khóa, đang tắt | [ChatGatewayTest](../../../backend/modules/llm/src/test/java/com/flowcortex/llm/gateway/ChatGatewayTest.java): `anOutageIsRetriedAfterTheWaitThenTheNextModelAnswers`, `aFailureAfterTheFirstTextIsNeitherRetriedNorMovedOnButCountsForTheCooldown`, `aFailureAfterAToolCallIsNotMovedOn`, `laterRoundsStayOnTheModelThatAnsweredEvenWhenItFails`, `aCoolingModelIsSkippedButTheLastOneNever`, `modelsWithNoKeyOrSwitchedOffAreLeftOut` |
| Lần thử lỗi có thể đã tốn token được báo lại; lần bị từ chối thì không; dừng trong lúc chờ thử lại | [ChatGatewayTest](../../../backend/modules/llm/src/test/java/com/flowcortex/llm/gateway/ChatGatewayTest.java): `anAttemptThatUsedTokensIsReportedWhenARetryAnswers`, `anUncountedAttemptIsReportedWhenTheNextModelAnswers`, `refusedAndUnreachableAttemptsUsedNoTokens`, `aStopPressedDuringTheRetryWaitAsksNothingMoreAndKeepsTheCount` |
| Mức suy nghĩ lấy từ mô tả mô hình | [GeminiChatStreamTest](../../../backend/modules/llm/src/test/java/com/flowcortex/llm/gemini/GeminiChatStreamTest.java): `aModelDescribedWithLevelsGetsItsWeakestLevelInsteadOfTheBudget` |
| Báo cáo: tổng theo ngày, mô hình, thành viên; số thiếu không thành 0; CSV; người không có quyền | [AdminChatUsageIT](../../../backend/boot/app/src/test/java/com/flowcortex/app/chat/AdminChatUsageIT.java), [AdminChatUsageControllerTest](../../../backend/modules/chat/src/test/java/com/flowcortex/chat/web/AdminChatUsageControllerTest.java), [ChatUsagePage.test.tsx](../../../admin/src/features/chat/ChatUsagePage.test.tsx) |
| Không có quyền danh tính thì email bị che; tệp có email đầy đủ được ghi audit | [AdminChatUsageIT](../../../backend/boot/app/src/test/java/com/flowcortex/app/chat/AdminChatUsageIT.java): `withoutTheIdentityKeyEmailsAreMaskedAndTheExportIsNotRecorded`, `anExportWithFullEmailsIsRecordedAndRefusedWhenItCannotBe` |
| Cộng token mọi vòng công cụ; lượt lỗi, dừng, bị chặn | [TurnRunnerTest](../../../backend/modules/chat/src/test/java/com/flowcortex/chat/turn/TurnRunnerTest.java): `theUsageOfATurnIsTheSumOfEveryToolRound`, `aFailureAfterACountedRoundIsPartialAndAFailureWithNoCountIsUnknown`, `aStoppedTurnKeepsTheCountSeenSoFarAsPartialAndABlockedOneItsFinalCount` |
| Không có số đếm thì ghi `NULL`; lỗi ghi sổ không làm hỏng lượt | [TurnUsageLedgerTest](../../../backend/modules/chat/src/test/java/com/flowcortex/chat/turn/TurnUsageLedgerTest.java): `aTurnWithNoCountIsUnknownWithNullsNeverZero`, `aCountedAnswerAfterAnAbandonedAttemptIsPartial`, `aFailedWriteIsSwallowed` |
| Từ lúc chọn mô hình tới dòng sổ có giá; audit; người không có quyền; dữ liệu sai | [ChatChainIT](../../../backend/boot/app/src/test/java/com/flowcortex/app/chat/ChatChainIT.java): `aTurnThatFellBackSumsItsRoundsAndIsPartialForTheAttemptsItGaveUp`, `aUsageRowThatCannotBeWrittenLeavesTheAnswerDone`, `anAdminReadsSetsAndClearsTheChainAndEachChangeIsAudited`, `aMemberAndAnAnonymousCallerMayNeitherReadNorSetTheChain`, `aModelThatCannotCallToolsATooLongChainAndAMissingListAreBadRequests` |
| Lượt bị bỏ dở được ghi `unknown` | [TurnSweeperIT](../../../backend/boot/app/src/test/java/com/flowcortex/app/chat/TurnSweeperIT.java) |
| Giao diện: thêm, xếp bằng bàn phím, xóa về mặc định, lỗi máy chủ, chỉ xem, thử lại | [ChatChainView.test.tsx](../../../admin/src/features/modelCatalog/ChatChainView.test.tsx) |
