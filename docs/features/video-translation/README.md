# Dịch video tiếng Trung

## UC-VT-01 — Chuyển lời thoại sang tiếng Việt

Thành viên muốn nhận bản tiếng Việt từ video tiếng Trung. Trong checkout này, có thể xác minh riêng bước dịch các đoạn thoại và bước tổng hợp giọng nói từ các dòng đã duyệt. Khi mô tả một lượt chạy cụ thể, cần đối chiếu định nghĩa workflow được triển khai để xác nhận nguồn video, các bước đứng trước/sau và tệp cuối cùng người dùng nhận.

```mermaid
flowchart TD
    Segments["Đầu vào bước dịch: các đoạn thoại"] --> Translate["Dịch từng đoạn sang tiếng Việt"]
    Translate --> Valid{"Kết quả đúng hợp đồng?"}
    Valid -->|Không sau lần yêu cầu lại| Fail["Báo translation_invalid"]
    Valid -->|Có| Review["Chờ duyệt: thành viên sửa phần tiếng Việt"]
    Review --> Checked{"Chỉ phần tiếng Việt thay đổi và đủ ngắn?"}
    Checked -->|Không| Refused["Từ chối 422, yêu cầu vẫn chờ duyệt"]
    Refused --> Review
    Checked -->|Có| Voice["Tổng hợp giọng theo thứ tự đoạn"]
    Voice --> Outputs["Lưu âm thanh và manifest"]
```

Sơ đồ bao quát phần xử lý có bằng chứng trong [TranslateStepExecutor](../../../backend/modules/workflow/src/main/java/com/flowcortex/workflow/application/TranslateStepExecutor.java) và [TtsStepExecutor](../../../backend/modules/workflow/src/main/java/com/flowcortex/workflow/application/TtsStepExecutor.java). Nhánh từ chối của nhà cung cấp và lỗi dịch vụ được ghi trong [ca kiểm thử](testing.md). Điều kiện khả dụng phụ thuộc cấu hình và nhà cung cấp.

## Quy tắc duyệt các câu thoại

Khi bước duyệt nhận danh sách câu thoại có thời gian, máy chủ áp dụng các quy tắc sau:

- **Không phải danh sách lựa chọn.** Danh sách từ hai câu trở lên, câu nào cũng có `startMs` và `endMs` là số, được duyệt cả danh sách. Yêu cầu gửi kèm `pickedOption` bị từ chối với mã 422. [PickOptions](../../../backend/modules/workflow/src/main/java/com/flowcortex/workflow/application/PickOptions.java)
- **Chỉ sửa được phần tiếng Việt.** Máy chủ dựng lại danh sách từ bản của mình và chỉ lấy `vi` từ yêu cầu duyệt. Sai số câu hoặc đổi `index`, `startMs`, `endMs`, `zh` bị từ chối với mã 422, kèm tên trường `segments` hoặc `segments[i]` (`i` là vị trí trong danh sách, tính từ 0). [ReviewedSegments](../../../backend/modules/workflow/src/main/java/com/flowcortex/workflow/application/ReviewedSegments.java)
- **Máy chủ đánh dấu câu đã sửa.** `edited` là `true` ở câu có phần tiếng Việt khác bản của máy chủ hoặc đã được đánh dấu ở lần duyệt trước, và `false` ở các câu còn lại, bất kể giá trị được gửi lên. Bước đọc không tự rút gọn câu có `edited` là `true`.
- **Độ dài tối đa của câu đã sửa** là hai lần giới hạn của câu. Giới hạn là số ký tự nguyên đọc kịp trong thời lượng của câu, theo tốc độ `flowcortex.dub.chars-per-second` (mặc định 13 ký tự mỗi giây). Câu dài hơn bị từ chối tại `segments[i].vi`, kèm số ký tự tối đa. Câu không sửa không bị từ chối vì độ dài. Câu để trống được chấp nhận và không được đọc.

Trên màn duyệt, video gốc nằm cạnh các câu: chọn thời gian của một câu, hoặc đặt con trỏ vào câu đó, thì video chuyển tới đúng chỗ. Có thể lọc câu quá dài hoặc câu đã sửa và khôi phục từng câu về bản gốc. Bản sửa chưa gửi được giữ trong tab trình duyệt tới khi máy chủ nhận quyết định hoặc thành viên đăng xuất. [SegmentReview](../../../frontend/src/features/workflow/SegmentReview.tsx)

Duyệt mà không gửi nội dung sửa thì danh sách gốc đi tiếp nguyên vẹn. Danh sách có câu thiếu `zh` hoặc `vi`, trùng `index` hoặc sai khoảng thời gian không áp dụng ba quy tắc cuối: nội dung được duyệt như văn bản thường.

Seed [Douyin Video Repurpose](../../../backend/boot/app/src/main/resources/db/migration/V2026.10.02.002__douyin_workflow_seed.sql) chứa ba bước `echo_input`, `approval_checkpoint` và `echo_output`. Định nghĩa đầy đủ ghép các bước dịch và lồng tiếng trên môi trường đích vẫn cần được xác nhận.
