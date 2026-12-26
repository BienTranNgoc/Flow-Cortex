# Dịch video tiếng Trung

Tính năng chuyển lời thoại tiếng Trung sang tiếng Việt và tổng hợp giọng nói tiếng Việt theo từng đoạn thoại có mốc thời gian (`segments`). Trong checkout hiện tại, mã nguồn và kiểm thử xác minh đầy đủ bước dịch (`translate`), bước duyệt/chỉnh sửa câu thoại (`APPROVAL_CHECKPOINT`) và bước tổng hợp giọng nói (`tts`). Khi mô tả một lượt chạy đầu cuối trên môi trường đích, cần đối chiếu thêm định nghĩa workflow đang triển khai (vì seed [Douyin Video Repurpose](../../../backend/boot/app/src/main/resources/db/migration/V2026.10.02.002__douyin_workflow_seed.sql) chỉ gồm `echo_input`, `approval_checkpoint`, `echo_output`).

## UC-VT-01 — Chuyển lời thoại sang tiếng Việt

- **Tác nhân** — Thành viên đã đăng nhập (khởi chạy lượt chạy có bước `translate`).
- **Điều kiện trước** — Lượt chạy cung cấp danh sách đoạn thoại hợp lệ (`segments`: `index`, `startMs < endMs`, `zh`) và cấu hình nhà cung cấp LLM (`DubSlots.TRANSLATE`) khả dụng.
- **Luồng chính** — [TranslateStepExecutor](../../../backend/modules/workflow/src/main/java/com/flowcortex/workflow/application/TranslateStepExecutor.java) chạy inline trên `Pool.PROVIDER`, đọc các đoạn thoại qua `DubSegments.read`, ghép quy tắc từ vựng người dùng đã lưu (`DubRules`, nếu có) và gọi mô hình dịch mỗi dòng tiếng Trung sang tiếng Việt sao cho số ký tự đọc kịp thời lượng đoạn theo `flowcortex.dub.chars-per-second` (mặc định 13 ký tự/giây). Kết quả hợp lệ được chuyển sang bước duyệt tiếp theo.
- **Luồng thay thế** — Nếu lần dịch đầu trả sai số dòng hoặc có dòng vượt giới hạn ký tự, hệ thống gửi yêu cầu sửa lại đúng một lần nêu rõ các dòng vi phạm. Với lượt chạy bán hàng (sales facts), hệ thống kiểm soát việc không tự bịa số tiền chưa được nhập và gắn cờ nhắc người duyệt nếu thiếu giá.
- **Ngoại lệ** — Đầu vào không phải danh sách đoạn thoại hợp lệ hoặc trùng `index` trả `contract_violation`. Nếu sau hai lần hỏi mô hình vẫn sai số dòng hoặc vượt giới hạn, bước thất bại với `translation_invalid`. Lỗi từ chối của nhà cung cấp (như hết quota) giữ nguyên mã lỗi (`provider_quota_exceeded`).
- **Kết quả** — Danh sách các đoạn thoại đã có bản dịch tiếng Việt sẵn sàng cho bước duyệt.
- **Kiểm thử liên quan** — [VT-UT-01](testing.md#vt-ut-01), [VT-UT-02](testing.md#vt-ut-02).

## UC-VT-02 — Duyệt và chỉnh sửa các câu thoại tiếng Việt

- **Tác nhân** — Thành viên là chủ lượt chạy.
- **Điều kiện trước** — Lượt chạy đang tạm dừng ở bước duyệt (`APPROVAL_CHECKPOINT`) với danh sách đoạn thoại có `startMs`, `endMs`, `zh`, `vi`.
- **Luồng chính** — Thành viên mở màn duyệt ([SegmentReview](../../../frontend/src/features/workflow/SegmentReview.tsx)) xem video gốc song song với từng câu thoại (chọn mốc thời gian hoặc đặt con trỏ để tua video tới đúng đoạn), lọc câu quá dài hoặc câu đã sửa, chỉnh sửa phần `vi` (hoặc khôi phục từng câu về bản gốc) rồi gửi duyệt. Máy chủ dùng [ReviewedSegments](../../../backend/modules/workflow/src/main/java/com/flowcortex/workflow/application/ReviewedSegments.java) dựng lại danh sách từ bản gốc của mình, chỉ nhận phần `vi`, tự tính cờ `edited` và đưa danh sách đã duyệt sang bước kế tiếp.
- **Luồng thay thế** — Duyệt mà không gửi nội dung sửa sẽ giữ nguyên danh sách gốc đi tiếp. Câu được sửa thành rỗng được chấp nhận (và bỏ qua khi đọc). Bản sửa chưa gửi được giữ cục bộ trong tab trình duyệt tới khi máy chủ nhận quyết định hoặc thành viên đăng xuất. Danh sách bị thiếu `zh`/`vi`, trùng `index` hoặc sai khoảng thời gian được duyệt như văn bản thường.
- **Ngoại lệ** — Gửi `pickedOption` cho danh sách câu thoại bị từ chối `422` (yêu cầu vẫn ở trạng thái chờ duyệt). Gửi thiếu câu hoặc thay đổi `index`, `startMs`, `endMs`, `zh` bị từ chối `422` tại `segments` hoặc `segments[i]`. Câu đã sửa dài vượt quá 2 lần giới hạn ký tự bị từ chối `422` tại `segments[i].vi` kèm số ký tự tối đa (câu không sửa không bị chặn độ dài).
- **Kết quả** — Tác vụ duyệt hoàn tất với bản lời thoại chuẩn hóa, giữ cờ `edited` do máy chủ xác định (kể cả kế thừa cờ `edited: true` từ lần duyệt trước).
- **Kiểm thử liên quan** — [VT-UT-03](testing.md#vt-ut-03) đến [VT-UT-13](testing.md#vt-ut-13), [VT-UT-15](testing.md#vt-ut-15), [VT-UT-16](testing.md#vt-ut-16), [VT-IT-01](testing.md#vt-it-01), [VT-IT-02](testing.md#vt-it-02).

## UC-VT-03 — Tổng hợp giọng đọc tiếng Việt theo đoạn thoại

- **Tác nhân** — Thành viên (chủ lượt chạy sau khi đã duyệt câu thoại).
- **Điều kiện trước** — Bước duyệt câu thoại đã hoàn tất và nhà cung cấp giọng nói (`DubSlots.SPEECH`) cùng bộ lưu trữ media (`MediaJobs`) khả dụng.
- **Luồng chính** — [TtsStepExecutor](../../../backend/modules/workflow/src/main/java/com/flowcortex/workflow/application/TtsStepExecutor.java) đọc các đoạn thoại đã duyệt theo thứ tự `index`, bỏ qua các câu có `vi` rỗng, tổng hợp giọng nói tiếng Việt qua `LlmSlots` và lưu tệp âm thanh `voice.wav` kèm bảng kê `voice-manifest.json` ghi nhận chính xác nội dung từng câu đã đọc.
- **Luồng thay thế** — Với câu không có `edited: true` (và không thuộc lượt bán hàng) mà thời lượng đọc dự kiến vượt ngưỡng cấu hình, hệ thống gọi một lượt rút gọn lời qua `DubSlots.TRANSLATE` trước khi đọc và lặp lại các câu đã rút gọn trong đầu ra bước. Câu có `edited: true` (kể cả dài gấp 1,5 lần giới hạn) luôn được giữ nguyên văn để đọc.
- **Ngoại lệ** — Lỗi nhà cung cấp giọng nói hoặc bộ lưu trữ media không khả dụng (`MediaStoreUnavailableException`) làm bước thất bại và giữ mã lỗi tương ứng.
- **Kết quả** — Lượt chạy tạo ra tệp `voice.wav` và `voice-manifest.json` khớp thứ tự các đoạn thoại đã duyệt.
- **Kiểm thử liên quan** — [VT-UT-14](testing.md#vt-ut-14), [VT-AC-01](testing.md#vt-ac-01).

## Quy tắc duyệt các câu thoại

Khi bước duyệt nhận danh sách câu thoại có thời gian, máy chủ áp dụng các quy tắc sau:

- **Không phải danh sách lựa chọn.** Danh sách từ hai câu trở lên, câu nào cũng có `startMs` và `endMs` là số, được duyệt cả danh sách. Yêu cầu gửi kèm `pickedOption` bị từ chối với mã `422`. [PickOptions](../../../backend/modules/workflow/src/main/java/com/flowcortex/workflow/application/PickOptions.java)
- **Chỉ sửa được phần tiếng Việt.** Máy chủ dựng lại danh sách từ bản của mình và chỉ lấy `vi` từ yêu cầu duyệt. Sai số câu hoặc đổi `index`, `startMs`, `endMs`, `zh` bị từ chối với mã `422`, kèm tên trường `segments` hoặc `segments[i]` (`i` là vị trí trong danh sách, tính từ 0). [ReviewedSegments](../../../backend/modules/workflow/src/main/java/com/flowcortex/workflow/application/ReviewedSegments.java)
- **Máy chủ đánh dấu câu đã sửa.** `edited` là `true` ở câu có phần tiếng Việt khác bản của máy chủ hoặc đã được đánh dấu ở lần duyệt trước, và `false` ở các câu còn lại, bất kể giá trị được gửi lên. Bước đọc không tự rút gọn câu có `edited` là `true`.
- **Độ dài tối đa của câu đã sửa** là hai lần giới hạn của câu (`ReviewedSegments.LIMIT_FACTOR = 2`). Giới hạn là số ký tự nguyên đọc kịp trong thời lượng của câu, theo tốc độ `flowcortex.dub.chars-per-second` (mặc định 13 ký tự mỗi giây). Câu dài hơn bị từ chối tại `segments[i].vi`, kèm số ký tự tối đa. Câu không sửa không bị từ chối vì độ dài. Câu để trống được chấp nhận và không được đọc.

## Sơ đồ use case

![Use case dịch và tổng hợp lời thoại](diagrams/images/use-case.svg)

[Nguồn PlantUML](diagrams/source/use-case.puml)

## Sơ đồ hoạt động

![Hoạt động dịch, duyệt và tổng hợp lời thoại](diagrams/images/activity.svg)

[Nguồn PlantUML](diagrams/source/activity.puml)

## Sơ đồ tuần tự

![Tuần tự dịch, duyệt câu thoại và tổng hợp giọng nói](diagrams/images/sequence.svg)

[Nguồn PlantUML](diagrams/source/sequence.puml)

## Sơ đồ lớp miền

![Các lớp miền của dịch và lồng tiếng video](diagrams/images/domain-class.svg)

Sơ đồ mô tả các lớp xử lý nghiệp vụ thực tế trong module `workflow`: `DubSegments.Segment`, `ReviewedSegments`, `PickOptions`, `TranslateStepExecutor` và `TtsStepExecutor`. [Nguồn PlantUML](diagrams/source/domain-class.puml)

## Kiểm thử

Danh mục chi tiết từng ca kiểm thử Unit, Integration và Nghiệm thu thủ công nằm tại [testing.md](testing.md):

- **Unit test (backend):** [VT-UT-01](testing.md#vt-ut-01) đến [VT-UT-16](testing.md#vt-ut-16).
- **Integration test (backend):** [VT-IT-01](testing.md#vt-it-01), [VT-IT-02](testing.md#vt-it-02).
- **Nghiệm thu thủ công:** [VT-AC-01](testing.md#vt-ac-01).
