# Kiểm thử thử lại và chạy tiếp lượt chạy

Danh mục ca tiêu biểu cho [UC-RUN-RES-01](README.md#uc-run-res-01--thử-lại-đặt-lại-và-thực-thi-một-bước-lỗi), [UC-RUN-RES-02](README.md#uc-run-res-02--kiểm-tra-tín-dụng-trước-khi-thử-lại-hoặc-thực-thi) và [UC-RUN-RES-03](README.md#uc-run-res-03--thử-lại-cả-lượt-chạy-từ-một-bước). Ghi kết quả theo [hướng dẫn kiểm thử](../../TESTING.md).

## Unit test

### RUN-RES-UT-01

- **Use case:** UC-RUN-RES-02
- **Mục tiêu:** Thao tác **Thử lại** và **Thực thi** gọi `RunStartGuards.checkDefs` đúng một lần với định nghĩa bước và cờ `acknowledgeCost`; thao tác **Đặt lại** không gọi kiểm tra tín dụng.
- **Điều kiện & dữ liệu:** Mock `RunStartGuards` và bước lỗi/pending trong `RunResumptionTest`.
- **Bước:** Gọi lần lượt `retry`, `execute` và `reset`.
- **Kết quả mong đợi:** `checkDefs` được gọi đúng 1 lần ở `retry` và `execute`, 0 lần ở `reset`.
- **Bằng chứng:** [`RunResumptionTest`](../../../backend/modules/workflow/src/test/java/com/flowcortex/workflow/application/RunResumptionTest.java).

## Component test

### RUN-RES-CT-01

- **Use case:** UC-RUN-RES-01, UC-RUN-RES-02
- **Mục tiêu:** Hiển thị đúng ma trận nút theo `failure.retryable` và `failure.recovery`, luồng đặt lại rồi thực thi, nút "Run anyway" gửi `acknowledgeCost: true`, và trạng thái bận khóa đồng thời các nút.
- **Điều kiện & dữ liệu:** Thành phần `StepFailureActions` với từng tổ hợp trạng thái bước lỗi.
- **Bước:** Render và tương tác các nút trong `StepFailureActions.test.tsx`.
- **Kết quả mong đợi:** Nút hiển thị và trạng thái `aria-busy` khớp đúng quy tắc.
- **Bằng chứng:** [`StepFailureActions.test.tsx`](../../../frontend/src/features/workflow/StepFailureActions.test.tsx).

### RUN-RES-CT-02

- **Use case:** UC-RUN-RES-03
- **Mục tiêu:** Danh sách "From step" chỉ chứa bước hợp lệ, gửi đúng `fromStepOrder`, ẩn nút khi lượt đang chạy, xử lý `402` và hiển thị lỗi `WORKFLOW_RETRY_FROM_INVALID` ngay dưới danh sách chọn.
- **Điều kiện & dữ liệu:** Thành phần `RunRetry` với lượt đang chạy và lượt đã kết thúc.
- **Bước:** Chạy bộ kiểm thử `RunRetry.test.tsx`.
- **Kết quả mong đợi:** Payload và thông báo lỗi từng nhánh chính xác.
- **Bằng chứng:** [`RunRetry.test.tsx`](../../../frontend/src/features/workflow/RunRetry.test.tsx).

### RUN-RES-CT-03

- **Use case:** UC-RUN-RES-01, UC-RUN-RES-02
- **Mục tiêu:** Hook `useRunResume` ghi đè cache `['runs', id]` từ phản hồi thành công, chỉ gửi thân `acknowledgeCost` sau khi bấm "Run anyway" và tự động làm mới số dư tín dụng.
- **Điều kiện & dữ liệu:** Hook `useRunResume` với React Query cache.
- **Bước:** Chạy `useRunResume.test.ts`.
- **Kết quả mong đợi:** Cache lượt chạy và truy vấn số dư cập nhật đúng sau thao tác.
- **Bằng chứng:** [`useRunResume.test.ts`](../../../frontend/src/features/workflow/useRunResume.test.ts).

### RUN-RES-CT-04

- **Use case:** UC-RUN-RES-01
- **Mục tiêu:** Ánh xạ đầy đủ bảng lỗi S5-1 đến S5-19 theo `code` máy đọc được ở cả tiếng Anh và tiếng Việt, kèm dự phòng theo trạng thái HTTP/tuyến và `problemDetailOf` cho mã lạ.
- **Điều kiện & dữ liệu:** Toàn bộ 19 mã lỗi trong `errorMap.test.ts`.
- **Bước:** Gọi hàm ánh xạ lỗi cho từng `code` ở hai ngôn ngữ.
- **Kết quả mong đợi:** Mỗi mã trả đúng thông báo và hướng dẫn hành động tương ứng.
- **Bằng chứng:** [`errorMap.test.ts`](../../../frontend/src/features/workflow/runResume/errorMap.test.ts).

### RUN-RES-CT-05

- **Use case:** UC-RUN-RES-01
- **Mục tiêu:** Đảm bảo trợ năng: tên truy cập rõ ràng, `aria-busy` khi đang gửi, kích thước vùng chạm đạt chuẩn và hàng nút tự xuống dòng ở màn hình hẹp.
- **Điều kiện & dữ liệu:** Bộ kiểm thử trợ năng `runResumeA11y.test.tsx`.
- **Bước:** Kiểm tra thuộc tính ARIA và cấu trúc nút.
- **Kết quả mong đợi:** Đạt đầy đủ tiêu chí trợ năng.
- **Bằng chứng:** [`runResumeA11y.test.tsx`](../../../frontend/src/features/workflow/runResume/runResumeA11y.test.tsx).

## Integration test

### RUN-RES-IT-01

- **Use case:** UC-RUN-RES-02
- **Mục tiêu:** Với tín dụng bật: số dư `0` từ chối `402` kể cả khi gửi `acknowledgeCost: true` và giữ bước `error`; số dư thiếu từ chối kèm số thiếu; gửi `acknowledgeCost: true` khi số dư dương xếp lại thành công; thực thi bước đã đặt lại với số dư `0` bị từ chối; kiểm tra trạng thái luôn ưu tiên trước kiểm tra tín dụng; lượt của người khác trả `404`; phản hồi tiếng Việt đúng ngôn ngữ.
- **Điều kiện & dữ liệu:** Ứng dụng Spring Boot bật credit trong `RunResumptionCreditsIT`.
- **Bước:** Chạy toàn bộ bộ kiểm thử `RunResumptionCreditsIT`.
- **Kết quả mong đợi:** Quy tắc tín dụng, thứ tự kiểm tra và bản địa hóa khớp hoàn toàn đặc tả.
- **Bằng chứng:** [`RunResumptionCreditsIT`](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/RunResumptionCreditsIT.java).

### RUN-RES-IT-02

- **Use case:** UC-RUN-RES-01
- **Mục tiêu:** Khi tín dụng tắt, thử lại bước vẫn chấp nhận thân tùy chọn `acknowledgeCost`; mọi nhánh từ chối `404` và `409` của 4 tuyến phục hồi đều mang đúng mã máy đọc được (`workflow.run.notFailed`, `workflow.run.notResumable`, `workflow.runStep.notPending`, `workflow.runStep.notRetryable`, `workflow.runStep.notNext`, `workflow.run.notFinished`, `workflow.runStep.notFound`, `workflow.run.notFound`).
- **Điều kiện & dữ liệu:** Các lượt chạy mẫu ở các trạng thái khác nhau trong `RunResumptionEndpointsIT`.
- **Bước:** Gọi các tuyến với từng trạng thái hợp lệ và vi phạm.
- **Kết quả mong đợi:** Khớp 100% mã HTTP và trường `code` trong từng phản hồi Problem Detail.
- **Bằng chứng:** [Thân tùy chọn khi tín dụng tắt](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/RunResumptionEndpointsIT.java#L59) · [Mã máy đọc được của mọi nhánh 404/409](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/RunResumptionEndpointsIT.java#L74).

### RUN-RES-IT-03

- **Use case:** UC-RUN-RES-01, UC-RUN-RES-03
- **Mục tiêu:** Thử lại bước lỗi mở lại lượt và hoàn tất; đặt lại giữ lượt ở `error` rồi thực thi hoàn tất; thử lại cả lượt tạo lượt mới tái sử dụng các bước đã hoàn tất (giữ lượt cũ ở `error`); `fromStepOrder` sai trả `422 WORKFLOW_RETRY_FROM_INVALID`; thông báo xung đột tiếng Việt; lượt của người khác trả `404` trên cả 4 tuyến.
- **Điều kiện & dữ liệu:** Các lượt chạy inline `echo` trong `RunResumptionEndpointsIT`.
- **Bước:** Thực thi lần lượt các tuyến `retry`, `reset`, `execute` và `/runs/{id}/retry`.
- **Kết quả mong đợi:** Luồng phục hồi bước và phục hồi lượt chạy hoàn tất đúng trạng thái và bảo toàn cô lập chủ sở hữu.
- **Bằng chứng:** [Thử lại bước hoàn tất](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/RunResumptionEndpointsIT.java#L44) · [Đặt lại rồi thực thi](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/RunResumptionEndpointsIT.java#L111) · [Thử lại lượt tái sử dụng bước xong](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/RunResumptionEndpointsIT.java#L132) · [fromStepOrder ngoài biên 422](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/RunResumptionEndpointsIT.java#L151) · [Xung đột tiếng Việt](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/RunResumptionEndpointsIT.java#L165) · [Người khác nhận 404](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/RunResumptionEndpointsIT.java#L183).

## Nghiệm thu thủ công

### RUN-RES-MT-01

- **Use case:** UC-RUN-RES-01, UC-RUN-RES-03
- **Trạng thái:** Chưa tự động hóa (nghiệm thu giao diện đáp ứng).
- **Mục tiêu:** Kiểm tra hàng nút Thử lại / Đặt lại / Thực thi trên bước lỗi và hộp chọn "Retry run / From step" trên lượt chạy đã kết thúc ở độ rộng 375 px và 1920 px.
- **Điều kiện & dữ liệu:** Một lượt chạy có bước lỗi và một lượt chạy đã kết thúc trên môi trường chạy thật.
- **Bước:** Mở trang chi tiết lượt chạy trên viewport 375 px và 1920 px, thao tác các nút và kiểm tra xuống dòng tự nhiên.
- **Kết quả mong đợi:** Nút không tràn màn hình, dễ chạm, trạng thái bận và thông báo lỗi hiển thị rõ ràng.
