# Biểu mẫu đầu vào của workflow

Chủ workflow khai báo các trường người chạy phải điền. Trang chạy dựng biểu mẫu từ khai báo đó, máy chủ kiểm tra lại từng giá trị, và một bước có thể đọc riêng một trường. Workflow không khai báo trường nào vẫn chạy như cũ: một ô văn bản hoặc một tệp. Không có cờ bật tắt.

## Khai báo

- Tối đa **30 trường**, có thứ tự. Mỗi trường có khóa (`[a-z][a-z0-9_]*`, tối đa 40 ký tự, không trùng), tên (120 ký tự), hướng dẫn (300 ký tự), kiểu, có bắt buộc hay không, giá trị mặc định và giới hạn.
- Kiểu: `short_text`, `long_text`, `number`, `yes_no`, `choice` (tối đa 50 lựa chọn), `date`, `link`, `file`.
- Lưu ở `workflow.input_form`; `NULL` nghĩa là không có biểu mẫu. Bản chụp phiên bản giữ cả biểu mẫu, nên khôi phục phiên bản, sao chép, xuất và nhập tệp đều mang theo.
- Bước đọc một trường bằng `inputRef` dạng `{input:khóa}`. Bước đầu không ghi `inputRef` nhận mọi câu trả lời: một trường thì là chính giá trị đó, nhiều trường thì mỗi trường một dòng kèm tên. Trường `file` chỉ dành cho bước đầu nhận tệp. Danh sách `@` và "Đọc từ" ở bảng bước liệt kê bước đứng trước, mục của kho dữ liệu và các trường không phải tệp.

## UC-WF-FORM-01 — Khai báo biểu mẫu

- **Tác nhân** — Chủ workflow. Người xem được workflow nhưng không sở hữu nhận `403`.
- **Luồng chính** — Trong trình soạn, "Input form" mở hộp thoại thêm, sửa, sắp xếp và xóa trường. Khóa tự sinh từ tên cho tới khi chủ workflow tự gõ. "Save form" gửi `PUT /api/v1/workflows/{id}/input-form`. Lưu danh sách rỗng là bỏ biểu mẫu.
- **Từ chối** — `422` `INPUT_FORM_DEFINITION_INVALID`, lỗi nằm ở `fields[i].<thuộc tính>` và hiện ngay tại trường. Không xóa được trường mà một bước đang đọc. Bước ghi `{input:khóa}` với khóa không có trong biểu mẫu bị từ chối khi lưu.

## UC-WF-FORM-02 — Điền và chạy

- **Tác nhân** — Thành viên xem được workflow.
- **Luồng chính** — Trang workflow hiện các trường theo thứ tự, gửi `POST /api/v1/workflows/{id}/runs` với `values`. Trường không gửi lấy giá trị mặc định; trường gửi rỗng được giữ là rỗng.
- **Từ chối** — `422` `INPUT_FORM_INVALID`, mỗi trường sai một lý do ở `values.<khóa>`; không tạo lượt chạy. Gửi văn bản cho workflow có biểu mẫu cũng trả mã này; gửi `values` cho workflow không có biểu mẫu trả `422` `INPUT_FORM_CHANGED`. Khi biểu mẫu đã đổi sau lúc mở trang, trang báo và đọc lại biểu mẫu.

## UC-WF-FORM-03 — Chạy hàng loạt, theo lịch và từ trò chuyện

Cả ba đường dùng chung phép kiểm tra với lúc bắt đầu chạy, kể cả giới hạn 100.000 ký tự cho toàn bộ câu trả lời ở dạng lưu trữ: vượt giới hạn thì bị từ chối trước khi lưu, lỗi nằm ở trường dài nhất.

- **Hàng loạt** — Dòng đầu ghi khóa hoặc tên trường, mỗi dòng sau là một lượt chạy; hoặc mỗi dòng là một đối tượng JSON. Một ô sai thì cả bảng bị từ chối, lỗi ở `rows[i].values.<khóa>`, tối đa 50 lỗi mỗi lần. Ô trống ở đầu hoặc cuối dòng vẫn giữ đúng cột; dòng có nhiều ô hơn dòng đầu bị từ chối kèm số dòng.
- **Lịch** — Lịch giữ câu trả lời và chạy với chúng. Biểu mẫu bị bỏ hoặc câu trả lời không còn hợp lệ thì lượt đó bị từ chối, không chạy như văn bản.
- **Trò chuyện** — Trợ lý đọc danh sách trường, đề xuất thẻ kèm câu trả lời theo tên trường; thành viên bấm chạy. Thẻ lưu đúng những gì nó hiện, kể cả giá trị mặc định, nên đổi giá trị mặc định sau đó không làm lượt chạy khác thẻ. Biểu mẫu có trường tệp phải chạy từ trang workflow.

## Sơ đồ

![Use case biểu mẫu đầu vào](diagrams/images/use-case.svg)

[Nguồn PlantUML](diagrams/source/use-case.puml)

![Hoạt động khi chạy với biểu mẫu](diagrams/images/activity.svg)

[Nguồn PlantUML](diagrams/source/activity.puml)

## Kiểm thử

- **WF-FORM-IT-01 · UC-WF-FORM-02.** Bước đọc một câu trả lời theo khóa; trường bỏ trống lấy mặc định; mỗi câu trả lời sai có lý do và không tạo lượt chạy; workflow không có biểu mẫu chạy như cũ. `aStepReadsOneAnswerByItsKeyAndAnEmptyFieldTakesItsDefault`, `everyRefusedAnswerIsNamedAndNoRunIsCreated`, `aWorkflowWithoutAFormStartsFromItsTextAndRefusesAnswers` trong [WorkflowInputFormStartRunIT](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/WorkflowInputFormStartRunIT.java)
- **WF-FORM-IT-02 · UC-WF-FORM-01.** Chỉ chủ workflow đặt biểu mẫu; khóa lạ bị từ chối; trường đang dùng không xóa được; phiên bản, sao chép và tệp nhập mang theo biểu mẫu. `onlyTheOwnerSetsTheFormAndABadFieldIsNamedByItsPosition`, `aStepCannotReadAnUnknownFieldAndAFieldInUseCannotBeRemoved`, `aRestoredVersionBringsItsFormBackAndTheDiffSaysTheFormChanged`, `aForkAndAnImportedFileCarryTheForm` trong cùng tệp.
- **WF-FORM-IT-03 · UC-WF-FORM-03.** Lô đọc cột theo trường và từ chối cả bảng khi một ô sai; lịch chạy với câu trả lời đã lưu và bị từ chối khi biểu mẫu không còn. `aBatchReadsItsColumnsByFieldAndRefusesTheWholeTableForOneBadCell`, `aScheduleKeepsItsAnswersRunsWithThemAndIsRefusedOnceTheFormIsGone` trong cùng tệp.
- **WF-FORM-IT-04 · UC-WF-FORM-02.** Tệp của thành viên khác bị từ chối; lời gọi lồng trả lời biểu mẫu bằng đối tượng JSON; chạy lại giữ câu trả lời. `anotherMembersFileIsRefusedAndNoRunIsCreated`, `aNestedCallAnswersTheFormWithAJsonObjectAndAnyOtherInputFailsTheStep`, `aRunStartedAgainReadsTheSameAnswers` trong cùng tệp.
- **WF-FORM-IT-05 · UC-WF-FORM-02.** Các bước đọc cả câu trả lời, mục của kho dữ liệu và kết quả bước trước; tham chiếu nằm trong một giá trị chỉ là chữ. Bản sao và tệp nhập mang biểu mẫu cùng riêng các mục đã bật. `theStepsReadAnAnswerAnEntryAndAnOutputAndAReferenceInsideOneIsText`, `aForkAndAnImportedFileCarryTheFormAndOnlyTheMarkedEntries` trong cùng tệp.
- **WF-FORM-IT-06 · UC-WF-FORM-02, 03.** Workflow có biểu mẫu và bước gửi: chạy lại lô hoặc chạy lại từ bước đã gửi đều hỏi xác nhận và giữ câu trả lời. `retryingABatchOfAFormAsksBeforeSendingAgainAndKeepsTheAnswers`, `runningAFormAgainFromItsSentStepAsksAndSendsTheSameAnswer` trong [DeliveryStepsIT](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/DeliveryStepsIT.java)
- **WF-FORM-UT-03 · UC-WF-FORM-02, 03.** Bảng giữ đúng cột: [BatchFormTableTest](../../../backend/modules/workflow/src/test/java/com/flowcortex/workflow/application/BatchFormTableTest.java). Lịch từ chối câu trả lời quá dài và một lịch hỏng không che danh sách: [ScheduleFormAnswersTest](../../../backend/modules/workflow/src/test/java/com/flowcortex/workflow/application/ScheduleFormAnswersTest.java). Câu trả lời và các bước thuộc cùng một phiên bản: [StartFromOneVersionTest](../../../backend/modules/workflow/src/test/java/com/flowcortex/workflow/application/StartFromOneVersionTest.java).
- **WF-FORM-UT-01 · UC-WF-FORM-02.** Từng kiểu giá trị, giới hạn và lý do từ chối: [InputAnswersTest](../../../backend/modules/workflow/src/test/java/com/flowcortex/workflow/application/InputAnswersTest.java). Quy tắc khai báo: [InputFormTest](../../../backend/modules/workflow/src/test/java/com/flowcortex/workflow/application/InputFormTest.java).
- **WF-FORM-UT-02 · UC-WF-FORM-03.** Thẻ trò chuyện mang câu trả lời đã kiểm tra; câu trả lời sai và biểu mẫu cần tệp không tạo thẻ. `aWorkflowWithAnInputFormIsProposedWithItsCheckedAnswers`, `refusedAnswersAndAFormThatNeedsAFileStoreNoCard` trong [ChatToolsTest](../../../backend/modules/chat/src/test/java/com/flowcortex/chat/tools/ChatToolsTest.java)
- **WF-FORM-CT-01 · UC-WF-FORM-01, 02, 03.** Giao diện khai báo, điền, chạy hàng loạt và đặt lịch: [InputFormDialog.test.tsx](../../../frontend/src/features/workflowBuilder/InputFormDialog.test.tsx), [FieldsStartForm.test.tsx](../../../frontend/src/features/workflow/inputForm/FieldsStartForm.test.tsx), [BatchStartDialog.test.tsx](../../../frontend/src/features/batches/BatchStartDialog.test.tsx), [SchedulePanel.test.tsx](../../../frontend/src/features/schedules/SchedulePanel.test.tsx)
