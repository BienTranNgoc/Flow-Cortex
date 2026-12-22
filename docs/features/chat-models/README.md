# Mô hình chat và sổ sử dụng

Quản trị viên chọn và xếp thứ tự các mô hình mà chat của thành viên hỏi. Mô hình đầu lỗi trước khi trả lời thì mô hình kế tiếp thay thế. Mỗi lượt chat để lại một dòng sử dụng: mô hình đã trả lời, token vào và ra, chi phí, kết cục.

Chat chỉ chạy khi `FLOWCORTEX_CHAT_ENABLED` bật (mặc định tắt). Khi chưa chọn mô hình nào, chat dùng mô hình `flowcortex.chat.model` như trước.

## Ca sử dụng

```mermaid
flowchart LR
  admin([Quản trị viên]) --> view["Xem danh sách mô hình chat<br/>(ai.model.view)"]
  admin --> set["Chọn, xếp thứ tự, xóa về mặc định<br/>(ai.model.update, ghi audit)"]
  member([Thành viên]) --> ask["Gửi tin nhắn trong Trò chuyện"]
  ask -. ghi .-> ledger[("chat_turn_usage")]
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

## Chọn mô hình

Trang **Danh mục mô hình**, tab **Mô hình chat**. Chỉ mô hình vừa trả lời theo luồng vừa gọi được công cụ mới chọn được: hiện là `gemini-3.5-flash-lite` và `gemini-3.8-flash`. Tối đa 5 mô hình, không lặp; danh sách rỗng là quay về mặc định. Mỗi lần lưu ghi audit `chat_chain.update`. Lượt chat bắt đầu sau khi lưu dùng danh sách mới.

API: `GET` và `PUT /api/v1/admin/ai/chat-chain`.

## Sổ sử dụng `chat_turn_usage`

| `usage_state` | Ý nghĩa |
|---|---|
| `known` | Nhà cung cấp trả số token của mọi vòng. Token là tổng các vòng, kể cả vòng gọi công cụ. |
| `partial` | Có vòng bị cắt hoặc không có số đếm. Token và chi phí là mức tối thiểu. |
| `unknown` | Không có số đếm nào. Token và chi phí là `NULL`, không phải 0. |

- `outcome`: `done`, `stopped`, `failed`, hoặc `discarded` (lượt có trả lời nhưng không ai giữ lại).
- `cost_credits` tính theo bảng giá `text` tại lúc ghi, chưa làm tròn lên. Mô hình chưa có giá thì để `NULL`. Sổ này không trừ credit của thành viên.
- Ghi sổ lỗi chỉ ghi log `chat.usage outcome=write_failed`; câu trả lời thành viên đã nhận giữ nguyên.

## Giới hạn

- Mô hình mặc định `gemini-3.5-flash` chưa có mô tả và giá, nên lượt chạy bằng mô hình này có token nhưng không có chi phí.
- Lần thử lỗi đã được thử lại hoặc chuyển mô hình không cộng vào sổ.
- Chưa có trang xem báo cáo sử dụng.

## Ca kiểm thử

| Ca | Kiểm thử |
|---|---|
| Thử lại rồi chuyển mô hình; không chuyển sau chữ đầu tiên hoặc lời gọi công cụ; các vòng sau giữ mô hình; bỏ mô hình đang nghỉ, thiếu khóa, đang tắt | [ChatGatewayTest](../../../backend/modules/llm/src/test/java/com/flowcortex/llm/gateway/ChatGatewayTest.java): `anOutageIsRetriedAfterTheWaitThenTheNextModelAnswers`, `aFailureAfterTheFirstTextIsNeitherRetriedNorMovedOnButCountsForTheCooldown`, `aFailureAfterAToolCallIsNotMovedOn`, `laterRoundsStayOnTheModelThatAnsweredEvenWhenItFails`, `aCoolingModelIsSkippedButTheLastOneNever`, `modelsWithNoKeyOrSwitchedOffAreLeftOut` |
| Cộng token mọi vòng công cụ; lượt lỗi, dừng, bị chặn | [TurnRunnerTest](../../../backend/modules/chat/src/test/java/com/flowcortex/chat/turn/TurnRunnerTest.java): `theUsageOfATurnIsTheSumOfEveryToolRound`, `aFailureAfterACountedRoundIsPartialAndAFailureWithNoCountIsUnknown`, `aStoppedTurnKeepsTheCountSeenSoFarAsPartialAndABlockedOneItsFinalCount` |
| Không có số đếm thì ghi `NULL`; lỗi ghi sổ không làm hỏng lượt | [TurnUsageLedgerTest](../../../backend/modules/chat/src/test/java/com/flowcortex/chat/turn/TurnUsageLedgerTest.java): `aTurnWithNoCountIsUnknownWithNullsNeverZero`, `aFailedWriteIsSwallowed` |
| Từ lúc chọn mô hình tới dòng sổ có giá; audit; người không có quyền; dữ liệu sai | [ChatChainIT](../../../backend/boot/app/src/test/java/com/flowcortex/app/chat/ChatChainIT.java): `theChosenChainServesATurnFallsBackAndTheUsageOfItsRoundsIsSummedAndPriced`, `aUsageRowThatCannotBeWrittenLeavesTheAnswerDone`, `anAdminReadsSetsAndClearsTheChainAndEachChangeIsAudited`, `aMemberAndAnAnonymousCallerMayNeitherReadNorSetTheChain`, `aModelThatCannotCallToolsATooLongChainAndAMissingListAreBadRequests` |
| Lượt bị bỏ dở được ghi `unknown` | [TurnSweeperIT](../../../backend/boot/app/src/test/java/com/flowcortex/app/chat/TurnSweeperIT.java) |
| Giao diện: thêm, xếp bằng bàn phím, xóa về mặc định, lỗi máy chủ, chỉ xem, thử lại | [ChatChainView.test.tsx](../../../admin/src/features/modelCatalog/ChatChainView.test.tsx) |
