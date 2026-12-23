# Ảnh bìa và kết quả mẫu của quy trình

Chủ sở hữu chọn một ảnh trong Thư viện làm ảnh bìa và ghim một lần chạy đã hoàn thành làm kết quả mẫu. Cả hai hiện trên thẻ ở trang Khám phá, trang Quy trình, mục quy trình tương tự và trên trang chi tiết. Không có cờ riêng: chỉ người đã đăng nhập và xem được quy trình mới thấy.

## UC-WF-SC-01 — Chọn ảnh bìa

- **Tác nhân** — Chủ sở hữu quy trình.
- **Luồng chính** — Ở trang chi tiết, nhấn **Chọn ảnh bìa**, tìm và chọn một ảnh trong Thư viện. Có thể đổi hoặc gỡ.
- **Luồng thay thế** — Ảnh không thuộc Thư viện của chủ sở hữu, đã vào Thùng rác hoặc mất tệp: `404`. Ảnh bìa đang dùng tự biến mất khi ảnh gốc vào Thùng rác và hiện lại khi khôi phục.

## UC-WF-SC-02 — Ghim kết quả mẫu

- **Tác nhân** — Chủ sở hữu quy trình.
- **Luồng chính** — Mở một lần chạy đã hoàn thành, nhấn **Dùng làm kết quả mẫu**. Hộp thoại hiện đúng nội dung người khác sẽ thấy; chủ sở hữu kiểm tra rồi xác nhận. Ghim lần khác sẽ thay lần cũ.
- **Quy tắc chính: sự đồng ý** — Yêu cầu ghim mang theo mã băm của bản xem trước. Kết quả đã đổi thì trả `409` và hộp thoại hiện bản mới. Mã băm được lưu cùng quy trình: nếu kết quả bị sửa sau khi ghim, kết quả mẫu tự ẩn cho đến khi chủ sở hữu xác nhận lại.
- **Tệp** — Từ chối bước nhận tệp tải lên (`ingest_image`, `ingest_video`) và mọi tệp có nội dung giống hệt một tệp đầu vào của lần chạy. Không so sánh được tệp thì cũng từ chối.
- **Văn bản** — Lớp bảo vệ thứ hai: từ chối khi kết quả trùng toàn bộ đầu vào, hoặc chứa một giá trị đầu vào từ 12 ký tự trở lên. Lần chạy có biểu mẫu: so sánh riêng từng câu trả lời, kể cả tên tệp. Trước khi so sánh, máy chủ giải mã chuỗi JSON, chuẩn hóa Unicode, gộp khoảng trắng và bỏ phân biệt hoa thường. Lớp này không nhận ra nội dung được viết lại, dịch hoặc nằm trong tệp, vì vậy việc xem trước vẫn là lớp bảo vệ chính.
- **Kho dữ liệu** — Từ chối, và ẩn khi đang hiện, nếu lần chạy đã đọc một mục của [kho dữ liệu](../workflow-data-store/README.md) chưa mở cho người khác, trực tiếp, qua quy trình được gọi hoặc trong bước dùng lại từ lần chạy trước. Không xét nội dung kết quả.
- **Luồng thay thế** — Không phải lần chạy của mình hoặc của quy trình này: `404`. Chưa hoàn thành: `409`. Bước cuối không có gì hiện được hoặc lặp lại đầu vào: `422`. Xóa lần chạy thì kết quả mẫu biến mất.

![Activity ghim kết quả mẫu](diagrams/images/activity-pin-sample.svg)

[Nguồn PlantUML](diagrams/source/activity-pin-sample.puml)

## UC-WF-SC-03 — Xem ảnh bìa và kết quả mẫu

- **Tác nhân** — Người xem được quy trình.
- **Luồng chính** — Thẻ hiện ảnh bìa; nếu không có thì dùng ảnh của kết quả mẫu, sau đó là hình minh họa có sẵn. Trang chi tiết hiện đầy đủ kết quả mẫu. Mã tài sản và mã lần chạy chỉ trả cho chủ sở hữu.
- **Phạm vi** — Trang `/w/{khóa}` dành cho người chưa đăng nhập không hiện hai mục này. Bản sao, tệp xuất và phiên bản không mang theo chúng.

## Sơ đồ use case

![Use case ảnh bìa và kết quả mẫu](diagrams/images/use-case.svg)

[Nguồn PlantUML](diagrams/source/use-case.puml)

## Kiểm thử

- **WF-SC-IT-01 · UC-WF-SC-01, UC-WF-SC-03.** Ảnh bìa hiện cho người xem và mất theo tài sản: `theCoverShowsToReadersAndDisappearsWithTheAsset`. [WorkflowShowcaseIT](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/WorkflowShowcaseIT.java)
- **WF-SC-IT-02 · UC-WF-SC-02, UC-WF-SC-03.** Kết quả mẫu không lộ đầu vào và mất theo lần chạy: `theSampleShowsTheResultWithoutTheInputAndDisappearsWithTheRun`. [WorkflowShowcaseIT](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/WorkflowShowcaseIT.java)
- **WF-SC-IT-03 · UC-WF-SC-01, UC-WF-SC-02.** Chỉ chủ sở hữu đổi được, các câu từ chối, bản sao không mang theo: `onlyTheOwnerChangesThemAndAPrivateWorkflowShowsNothing`, `whatIsNotTheOwnersOrNotFinishedIsRefused`, `aForkCarriesNeither`. [WorkflowShowcaseIT](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/WorkflowShowcaseIT.java)
- **WF-SC-IT-04 · UC-WF-SC-02.** Chỉ ghim và hiện đúng bản đã xem trước, từ chối tệp tải lên: `onlyThePreviewedResultIsPinnedAndShown`, `aPinWithoutAHashOrOfAnUploadIsRefused`. [WorkflowShowcaseIT](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/WorkflowShowcaseIT.java)
- **WF-SC-UT-01 · UC-WF-SC-02.** Mã băm, quy tắc văn bản và tệp: `aResultThatChangedAfterThePreviewIsNotPinned`, `aFileWithTheContentOfAnUploadIsRefused`, `anInputWrittenAnotherWayIsRefused`, `anAnswerOfAnInputFormIsRefusedOnItsOwn`, `theFileOfAnyFileAnswerIsRefused`. [WorkflowShowcasesTest](../../../backend/modules/workflow/src/test/java/com/flowcortex/workflow/application/WorkflowShowcasesTest.java)
- **WF-SC-CT-01 · UC-WF-SC-01 đến UC-WF-SC-03.** Chọn, gỡ, xem trước, ghim, kết quả đã đổi, thẻ và liên kết hỏng. [showcase.test.tsx](../../../frontend/src/features/workflow/showcase/showcase.test.tsx)
