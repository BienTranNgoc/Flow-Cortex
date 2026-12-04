# Kiểm thử thử lại và chạy tiếp lượt chạy

Danh mục ca tiêu biểu cho [UC-RUN-RES-01](README.md#uc-run-res-01--thử-lại-đặt-lại-và-thực-thi-một-bước-lỗi), [UC-RUN-RES-02](README.md#uc-run-res-02--kiểm-tra-tín-dụng-trước-khi-thử-lại-hoặc-thực-thi) và [UC-RUN-RES-03](README.md#uc-run-res-03--thử-lại-cả-lượt-chạy-từ-một-bước). Ghi kết quả theo [hướng dẫn kiểm thử](../../TESTING.md).

## Unit

- **RUN-RES-UT-01 · UC-RUN-RES-02.** Thử lại và thực thi gọi bộ kiểm tra đúng một lần với định nghĩa của bước và cờ; đặt lại không gọi. [RunResumptionTest](../../../backend/modules/workflow/src/test/java/com/flowcortex/workflow/application/RunResumptionTest.java)

## Integration (chạy trong CI)

- **RUN-RES-IT-01 · UC-RUN-RES-02.** Số dư 0 từ chối cả khi có xác nhận và bước giữ `error`; số dư thiếu từ chối kèm số thiếu; có xác nhận thì xếp lại; thực thi bước đã đặt lại với số dư 0 bị từ chối; từ chối trạng thái thắng kiểm tra tín dụng; lượt chạy của người khác là 404; từ chối bằng tiếng Việt. [RunResumptionCreditsIT](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/RunResumptionCreditsIT.java)
- **RUN-RES-IT-02 · UC-RUN-RES-01.** Tín dụng tắt vẫn nhận thân tùy chọn; mỗi từ chối 404 và 409 của các tuyến mang đúng `code`. [withCreditsOffAStepRetryAcceptsTheOptionalBodyAndBehavesAsWithoutOne](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/RunResumptionEndpointsIT.java#L59) · [everyDistinctRefusalOfTheResumeRoutesCarriesItsMachineCode](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/RunResumptionEndpointsIT.java#L74)

## Component

- **RUN-RES-CT-01 · UC-RUN-RES-01.** Ma trận nút theo `retryable` và `recovery`, đặt lại rồi thực thi, "Run anyway" gửi `acknowledgeCost`, trạng thái bận. [StepFailureActions.test.tsx](../../../frontend/src/features/workflow/StepFailureActions.test.tsx)
- **RUN-RES-CT-02 · UC-RUN-RES-03.** Danh sách "From step", thân `fromStepOrder`, không có nút khi đang chạy, 402, `WORKFLOW_RETRY_FROM_INVALID`. [RunRetry.test.tsx](../../../frontend/src/features/workflow/RunRetry.test.tsx)
- **RUN-RES-CT-03 · UC-RUN-RES-01.** Ghi bộ nhớ đệm, thân chỉ có sau "Run anyway", làm mới số dư. [useRunResume.test.ts](../../../frontend/src/features/workflow/useRunResume.test.ts)
- **RUN-RES-CT-04 · UC-RUN-RES-01.** Bảng lỗi S5-1 đến S5-19 bằng tiếng Anh và tiếng Việt. [errorMap.test.ts](../../../frontend/src/features/workflow/runResume/errorMap.test.ts)
- **RUN-RES-CT-05 · UC-RUN-RES-01.** Tên truy cập, `aria-busy`, kích thước chạm và hàng nút tự xuống dòng. [runResumeA11y.test.tsx](../../../frontend/src/features/workflow/runResume/runResumeA11y.test.tsx)

## Thủ công

- **RUN-RES-MT-01.** Kiểm tra bước lỗi và lượt chạy đã kết thúc ở độ rộng 375 và 1920 px. Chưa thực hiện trong lượt này.

Xem [cách chạy và ghi kết quả](../../TESTING.md).
