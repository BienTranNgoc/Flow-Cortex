# Kiểm thử trình soạn quy trình

Danh mục ca tiêu biểu cho [UC-WB-01](README.md#uc-wb-01--soạn-quy-trình-theo-danh-sách-bước) đến [UC-WB-07](README.md#uc-wb-07--tín-dụng-từng-bước-trên-trang-chạy). Các ca frontend chạy bằng `npm run test -w frontend -- src/features/workflowBuilder`. Ghi kết quả từng lần chạy theo [hướng dẫn kiểm thử](../../TESTING.md).

## Unit test

### WB-FE-14

- **UC** — UC-WB-02
- **Mục tiêu** — Kiểm tra mô hình canvas thuần: vị trí nút theo thứ tự, ba kiểu cạnh, đếm vấn đề và nhãn nút (`aria-label`).
- **Điều kiện & Dữ liệu** — Danh sách bước và đồ thị mẫu gồm bước đặt tên, chưa đặt tên và bước có vấn đề.
- **Bước** — Chạy hàm dựng mô hình trong `builderCanvasModel`.
- **Kết quả mong đợi** — Sinh đúng tọa độ, ba loại cạnh, bộ đếm vấn đề và nhãn nút theo ngôn ngữ.
- **Bằng chứng** — [builderCanvasModel.test.ts](../../../frontend/src/features/workflowBuilder/builderCanvasModel.test.ts)

### WB-FE-31

- **UC** — UC-WB-05
- **Mục tiêu** — Kiểm tra luật tham số phía client khớp `ParamContract`: khóa lạ (schema đóng), thứ tự `REQUIRED`, `WRONG_TYPE`, `NOT_IN_LIST`, `OUT_OF_RANGE`, `TOO_LONG` (code point), `TOO_MANY`, chấp nhận `30.0` cho số nguyên và đọc dòng lỗi máy chủ.
- **Điều kiện & Dữ liệu** — Lược đồ đóng/mở và các cấu hình ranh giới.
- **Bước** — Gọi các hàm kiểm tra và phân tích lỗi trong `paramRules`.
- **Kết quả mong đợi** — Trả đúng mã lỗi theo thứ tự ưu tiên giống backend.
- **Bằng chứng** — [paramRules.test.ts](../../../frontend/src/features/workflowBuilder/paramRules.test.ts)

### WB-FE-36

- **UC** — UC-WB-05
- **Mục tiêu** — Kiểm tra dịch lỗi `steps[i].config` và lỗi `outputInputs` từ máy chủ sang ngôn ngữ giao diện.
- **Điều kiện & Dữ liệu** — Các dòng lỗi dạng `<path>: <CODE> <chi tiết>` và dòng tham số không nhận dạng được.
- **Bước** — Gọi bộ ánh xạ lỗi `builderErrors`.
- **Kết quả mong đợi** — Dịch đầy đủ sang ngôn ngữ hiện tại không lộ câu tiếng Anh gốc; dòng lạ giữ câu chung kèm dòng gốc.
- **Bằng chứng** — [builderErrors.test.ts](../../../frontend/src/features/workflowBuilder/builderErrors.test.ts)

### WB-FE-37

- **UC** — UC-WB-05
- **Mục tiêu** — Kiểm tra danh mục 55 loại bước khớp hợp đồng, ẩn/hiện 11 thao tác video theo `mediaEnabled`, nhãn hai ngôn ngữ và gọi `getStepTypes` qua API client sinh tự động.
- **Điều kiện & Dữ liệu** — Bản chụp hợp đồng và cấu hình capabilities.
- **Bước** — Chạy test `stepCatalog` và `builderApi`.
- **Kết quả mong đợi** — Khớp đủ danh mục, lọc đúng khi tắt media và gọi đúng client.
- **Bằng chứng** — [stepCatalog.test.ts](../../../frontend/src/features/workflowBuilder/stepCatalog.test.ts) · [builderApi.test.ts](../../../frontend/src/features/workflowBuilder/builderApi.test.ts)

### WB-FE-39

- **UC** — UC-WB-05
- **Mục tiêu** — Kiểm tra mô hình thuần tham chiếu tệp: lọc nguồn theo bước trước, loại tệp và `remoteSourcesOnly`, tự chọn nguồn duy nhất, đánh số lại khi xóa dòng, nhận diện `stale`/`missing`/`later` và gắn lỗi máy chủ vào đúng dòng.
- **Điều kiện & Dữ liệu** — Danh sách bước và `outputInputs` hợp lệ/hỏng.
- **Bước** — Chạy các hàm xử lý trong `fileRefs`.
- **Kết quả mong đợi** — Lọc nguồn, đánh số và ánh xạ lỗi chính xác.
- **Bằng chứng** — [fileRefs.test.ts](../../../frontend/src/features/workflowBuilder/fileRefs.test.ts)

### WB-FE-44

- **UC** — UC-WB-05
- **Mục tiêu** — Kiểm tra mọi khóa khe đầu vào và tên tệp đầu ra khai báo trong `contracts/step-file-ports.json` đều có nhãn dịch đủ `en` và `vi`.
- **Điều kiện & Dữ liệu** — Tệp hợp đồng `contracts/step-file-ports.json` và tệp locale frontend.
- **Bước** — Duyệt mọi khóa cổng tệp và kiểm tra nhãn hai ngôn ngữ.
- **Kết quả mong đợi** — Không thiếu bất kỳ khóa dịch nào ở cả `en` và `vi`.
- **Bằng chứng** — [stepPorts.test.ts](../../../frontend/src/locales/stepPorts.test.ts)

## Component test

### WB-FE-01

- **UC** — UC-WB-01
- **Mục tiêu** — Trang soạn hiện vùng bận khi đang tải, sau đó hiện tiêu đề và một hàng cho mỗi bước của chủ sở hữu.
- **Điều kiện & Dữ liệu** — Mock `getWorkflow` đang tải và trả `owned: true`.
- **Bước** — Render `WorkflowBuilderPage`.
- **Kết quả mong đợi** — Hiện trạng thái tải rồi dựng đủ danh sách bước.
- **Bằng chứng** — [loading](../../../frontend/src/features/workflowBuilder/WorkflowBuilderPage.test.tsx#L28) · [chủ sở hữu](../../../frontend/src/features/workflowBuilder/WorkflowBuilderPage.test.tsx#L38)

### WB-FE-02

- **UC** — UC-WB-01
- **Mục tiêu** — Xử lý `404`, thành viên khác, quản trị viên không sở hữu và lỗi `500` có nút Thử lại.
- **Điều kiện & Dữ liệu** — Mock phản hồi `404`, `owned: false` và `500`.
- **Bước** — Render `WorkflowBuilderPage` cho từng trường hợp.
- **Kết quả mong đợi** — Ẩn điều khiển ghi khi không sở hữu, không gửi ghi nào và hiện đúng liên kết/nút thử lại.
- **Bằng chứng** — [404](../../../frontend/src/features/workflowBuilder/WorkflowBuilderPage.test.tsx#L48) · [người khác](../../../frontend/src/features/workflowBuilder/WorkflowBuilderPage.test.tsx#L62) · [quản trị viên](../../../frontend/src/features/workflowBuilder/WorkflowBuilderPage.test.tsx#L75) · [500](../../../frontend/src/features/workflowBuilder/WorkflowBuilderPage.test.tsx#L84)

### WB-FE-03

- **UC** — UC-WB-01
- **Mục tiêu** — Liên kết sửa chỉ hiện khi `workflow.owned` đúng, không phụ thuộc chế độ hiển thị.
- **Điều kiện & Dữ liệu** — Workflow công khai/riêng tư với `owned` true/false.
- **Bước** — Render `EditWorkflowLink`.
- **Kết quả mong đợi** — Chỉ hiện liên kết khi `owned === true`.
- **Bằng chứng** — [chủ sở hữu](../../../frontend/src/features/workflowBuilder/EditWorkflowLink.test.tsx#L13) · [người khác](../../../frontend/src/features/workflowBuilder/EditWorkflowLink.test.tsx#L22) · [theo quyền sở hữu](../../../frontend/src/features/workflowBuilder/EditWorkflowLink.test.tsx#L28)

### WB-FE-04

- **UC** — UC-WB-01
- **Mục tiêu** — Nút "Quy trình mới" đặt sau liên kết thống kê, Enter tạo với tên mặc định, chặn tên trống, giữ hộp thoại khi máy chủ từ chối, Escape trả tiêu điểm và khóa nút khi đang gửi.
- **Điều kiện & Dữ liệu** — `NewWorkflowButton` với mock API tạo quy trình.
- **Bước** — Mở hộp thoại, gửi rỗng, gửi lỗi, nhấn Escape và bấm gửi liên tiếp.
- **Kết quả mong đợi** — Đúng thứ tự điều khiển, xác thực và điều hướng sau khi tạo.
- **Bằng chứng** — [vị trí](../../../frontend/src/features/workflowBuilder/NewWorkflowButton.test.tsx#L37) · [tạo](../../../frontend/src/features/workflowBuilder/NewWorkflowButton.test.tsx#L55) · [trống](../../../frontend/src/features/workflowBuilder/NewWorkflowButton.test.tsx#L71) · [bị từ chối](../../../frontend/src/features/workflowBuilder/NewWorkflowButton.test.tsx#L86) · [Escape](../../../frontend/src/features/workflowBuilder/NewWorkflowButton.test.tsx#L111) · [đang gửi](../../../frontend/src/features/workflowBuilder/NewWorkflowButton.test.tsx#L125)

### WB-FE-05

- **UC** — UC-WB-01
- **Mục tiêu** — Đổi tên quy trình chỉ gửi `{name}`, bỏ qua khi không đổi, chặn tên trống; xóa có xác nhận, `404` vẫn về danh sách, Hủy trả tiêu điểm.
- **Điều kiện & Dữ liệu** — `WorkflowSettings` trên quy trình đang mở.
- **Bước** — Thực hiện đổi tên, xóa và hủy hộp thoại.
- **Kết quả mong đợi** — Gửi đúng payload, không gửi dư và điều hướng sạch sau xóa.
- **Bằng chứng** — [đổi tên](../../../frontend/src/features/workflowBuilder/WorkflowSettings.test.tsx#L36) · [không đổi](../../../frontend/src/features/workflowBuilder/WorkflowSettings.test.tsx#L51) · [trống](../../../frontend/src/features/workflowBuilder/WorkflowSettings.test.tsx#L62) · [xóa](../../../frontend/src/features/workflowBuilder/WorkflowSettings.test.tsx#L76) · [xóa khi đã mất](../../../frontend/src/features/workflowBuilder/WorkflowSettings.test.tsx#L92) · [Hủy](../../../frontend/src/features/workflowBuilder/WorkflowSettings.test.tsx#L110)

### WB-FE-06

- **UC** — UC-WB-01, UC-WB-05
- **Mục tiêu** — Bảng chọn bước hiển thị đủ 55 loại khi media bật, hỗ trợ tìm kiếm có thông báo số lượng, thêm loại không có trường bắt buộc chỉ gửi `{type}`, xử lý đang tải và lỗi có Thử lại.
- **Điều kiện & Dữ liệu** — `StepPalette` với `mediaEnabled: true` và phản hồi `getStepTypes` thành công/lỗi.
- **Bước** — Mở bảng chọn, lọc tìm kiếm và thêm bước.
- **Kết quả mong đợi** — Hiển thị đủ loại, thêm đúng payload và vẫn dùng được bảng dự phòng khi lỗi mạng.
- **Bằng chứng** — [hàng](../../../frontend/src/features/workflowBuilder/StepPalette.test.tsx#L47) · [rỗng](../../../frontend/src/features/workflowBuilder/StepPalette.test.tsx#L65) · [thêm](../../../frontend/src/features/workflowBuilder/StepPalette.test.tsx#L76) · [tìm kiếm](../../../frontend/src/features/workflowBuilder/StepPalette.test.tsx#L97) · [39 loại và 11 thao tác video](../../../frontend/src/features/workflowBuilder/StepPalette.test.tsx#L141) · [thêm llm.text](../../../frontend/src/features/workflowBuilder/StepPalette.test.tsx#L154) · [đang tải](../../../frontend/src/features/workflowBuilder/StepPalette.test.tsx#L166) · [đọc lỗi và Thử lại](../../../frontend/src/features/workflowBuilder/StepPalette.test.tsx#L177) · [thêm khi đọc lỗi](../../../frontend/src/features/workflowBuilder/StepPalette.test.tsx#L203)

### WB-FE-07

- **UC** — UC-WB-01, UC-WB-05
- **Mục tiêu** — Khi `mediaEnabled` tắt ẩn 24 loại media worker cùng `document.read` và 4 bước xuất (còn 26 trên 55), giữ bước sẵn có, tắt `productVideoEnabled` không ẩn loại nào.
- **Điều kiện & Dữ liệu** — Mock `/capabilities` ở các trạng thái bật/tắt/đang tải.
- **Bước** — Render `StepPalette` theo từng cờ capability.
- **Kết quả mong đợi** — Lọc đúng danh sách và hiện Skeleton khi đang tải.
- **Bằng chứng** — [media tắt](../../../frontend/src/features/workflowBuilder/StepPalette.test.tsx#L110) · [product video tắt](../../../frontend/src/features/workflowBuilder/StepPalette.test.tsx#L130) · [đang tải](../../../frontend/src/features/workflowBuilder/StepPalette.test.tsx#L215) · [bước sẵn có](../../../frontend/src/features/workflowBuilder/StepPalette.test.tsx#L240)

### WB-FE-08

- **UC** — UC-WB-01, UC-WB-05
- **Mục tiêu** — Bảng bước chỉ gửi khóa đã đổi, gửi `""` khi xóa trường, không bao giờ gửi `type`, gửi `config` dạng đối tượng JSON.
- **Điều kiện & Dữ liệu** — `StepPanel` mở trên một bước đã lưu.
- **Bước** — Sửa tên, xóa trường, lưu không đổi và sửa cài đặt.
- **Kết quả mong đợi** — Payload tối giản đúng quy tắc.
- **Bằng chứng** — [tên](../../../frontend/src/features/workflowBuilder/StepPanel.test.tsx#L36) · [xóa trường](../../../frontend/src/features/workflowBuilder/StepPanel.test.tsx#L52) · [không đổi](../../../frontend/src/features/workflowBuilder/StepPanel.test.tsx#L63) · [không có type](../../../frontend/src/features/workflowBuilder/StepPanel.test.tsx#L73) · [đối tượng](../../../frontend/src/features/workflowBuilder/StepPanel.test.tsx#L89)

### WB-FE-09

- **UC** — UC-WB-01, UC-WB-05
- **Mục tiêu** — Ô JSON dự phòng/Nâng cao chặn lưu khi JSON lỗi, là mảng hoặc dài 50.001 ký tự; cho phép 50.000 ký tự.
- **Điều kiện & Dữ liệu** — Chuỗi JSON hỏng, mảng `[]`, chuỗi 50.000 và 50.001 ký tự.
- **Bước** — Nhập vào ô JSON trong `StepPanel`.
- **Kết quả mong đợi** — Khóa nút lưu và giữ nguyên văn bản khi vi phạm.
- **Bằng chứng** — [không phải JSON](../../../frontend/src/features/workflowBuilder/StepPanel.test.tsx#L100) · [mảng](../../../frontend/src/features/workflowBuilder/StepPanel.test.tsx#L115) · [giới hạn](../../../frontend/src/features/workflowBuilder/StepPanel.test.tsx#L125)

### WB-FE-10

- **UC** — UC-WB-01
- **Mục tiêu** — Đổi thứ tự bước gửi `PUT`, khóa nút ở đầu/cuối mà vẫn giữ tiêu điểm và khôi phục thứ tự cũ khi máy chủ từ chối.
- **Điều kiện & Dữ liệu** — `StepActions` với danh sách nhiều bước.
- **Bước** — Bấm Chuyển lên/Chuyển xuống ở trạng thái thành công và lỗi.
- **Kết quả mong đợi** — Gửi đúng `PUT` và rollback giao diện khi bị từ chối.
- **Bằng chứng** — [chuyển](../../../frontend/src/features/workflowBuilder/StepActions.test.tsx#L34) · [đầu cuối](../../../frontend/src/features/workflowBuilder/StepActions.test.tsx#L52) · [bị từ chối](../../../frontend/src/features/workflowBuilder/StepActions.test.tsx#L71)

### WB-FE-11

- **UC** — UC-WB-01
- **Mục tiêu** — Xóa bước giữa chuyển tiêu điểm sang nút Sửa hàng kế; xóa bước duy nhất chuyển về "Thêm bước"; Escape hủy không gửi gì.
- **Điều kiện & Dữ liệu** — `StepActions` có 1 hoặc nhiều bước.
- **Bước** — Mở xác nhận xóa và xác nhận hoặc nhấn Escape.
- **Kết quả mong đợi** — Quản lý tiêu điểm đúng và không gửi khi hủy.
- **Bằng chứng** — [bước giữa](../../../frontend/src/features/workflowBuilder/StepActions.test.tsx#L93) · [bước duy nhất](../../../frontend/src/features/workflowBuilder/StepActions.test.tsx#L109) · [Escape](../../../frontend/src/features/workflowBuilder/StepActions.test.tsx#L124)

### WB-FE-12

- **UC** — UC-WB-01, UC-WB-03
- **Mục tiêu** — Hàng đợi ghi chạy tuần tự, nhả hàng đợi khi lỗi và làm mới quy trình cùng danh sách sau ghi thành công.
- **Điều kiện & Dữ liệu** — Hook `useBuilderSteps` với nhiều mutation đồng thời.
- **Bước** — Phát liên tiếp các thao tác ghi thành công và thất bại.
- **Kết quả mong đợi** — Không gửi song song hai yêu cầu ghi trên cùng một quy trình.
- **Bằng chứng** — [tuần tự](../../../frontend/src/features/workflowBuilder/useBuilderSteps.test.tsx#L64) · [nhả hàng đợi](../../../frontend/src/features/workflowBuilder/useBuilderSteps.test.tsx#L97) · [làm mới](../../../frontend/src/features/workflowBuilder/useBuilderSteps.test.tsx#L121)

### WB-FE-13

- **UC** — UC-WB-01
- **Mục tiêu** — Chế độ hiển thị (`VisibilitySelect`) chỉ gửi `{visibility}`, chặn hạn dùng trong quá khứ phía client, hiển thị lỗi `422 expiresAt` từ máy chủ và không gửi khi không đổi.
- **Điều kiện & Dữ liệu** — `VisibilitySelect` với các giá trị Private/Unlisted/Public.
- **Bước** — Chọn chế độ mới, nhập hạn quá khứ và mô phỏng lỗi 422.
- **Kết quả mong đợi** — Gửi đúng payload và trả về lựa chọn cũ khi 422.
- **Bằng chứng** — [công khai](../../../frontend/src/features/workflowBuilder/VisibilitySelect.test.tsx#L24) · [quá khứ](../../../frontend/src/features/workflowBuilder/VisibilitySelect.test.tsx#L37) · [422](../../../frontend/src/features/workflowBuilder/VisibilitySelect.test.tsx#L50) · [không đổi](../../../frontend/src/features/workflowBuilder/VisibilitySelect.test.tsx#L68)

### WB-FE-15

- **UC** — UC-WB-02
- **Mục tiêu** — Canvas chọn chế độ mặc định theo độ rộng 768 px, tải lười `@xyflow/react`, đồng bộ chọn bước hai chiều, báo lỗi đồ thị `500` có Thử lại trong khi danh sách vẫn hoạt động và trả tiêu điểm khi bước bị xóa.
- **Điều kiện & Dữ liệu** — `BuilderCanvas` ở các kích thước màn hình và phản hồi đồ thị khác nhau.
- **Bước** — Chuyển đổi chế độ, chọn bước và mô phỏng lỗi 500.
- **Kết quả mong đợi** — Tách biệt lỗi đồ thị với thao tác danh sách và giữ đồng bộ chọn bước.
- **Bằng chứng** — [BuilderCanvas.test.tsx](../../../frontend/src/features/workflowBuilder/BuilderCanvas.test.tsx)

### WB-FE-16

- **UC** — UC-WB-02
- **Mục tiêu** — Chú giải ba kiểu cạnh, tóm tắt vấn đề đồ thị (`N vấn đề ở M bước` / `No problems`), khóa Phóng to ở giới hạn và Vừa khung thời lượng 0 khi giảm chuyển động.
- **Điều kiện & Dữ liệu** — `CanvasChrome` có và không có vấn đề đồ thị.
- **Bước** — Render khung điều khiển canvas và thao tác thu phóng.
- **Kết quả mong đợi** — Hiển thị đúng chú giải, vùng trạng thái và giới hạn thu phóng.
- **Bằng chứng** — [CanvasChrome.test.tsx](../../../frontend/src/features/workflowBuilder/CanvasChrome.test.tsx)

### WB-FE-17

- **UC** — UC-WB-02
- **Mục tiêu** — Điều khiển canvas bằng bàn phím: `←`/`→`, `Alt+→` đổi thứ tự giữ tiêu điểm, `Tab` rời canvas, phím `C`/`Delete` mở hộp thoại, không kích hoạt khi đang ở ô nhập.
- **Điều kiện & Dữ liệu** — `CanvasKeyboard` với 3 nút tiếng Việt.
- **Bước** — Điều hướng phím và gõ phím tắt trong/ngoài ô nhập.
- **Kết quả mong đợi** — Đúng roving tabindex và phạm vi phím tắt.
- **Bằng chứng** — [CanvasKeyboard.test.tsx](../../../frontend/src/features/workflowBuilder/CanvasKeyboard.test.tsx)

### WB-FE-18

- **UC** — UC-WB-02
- **Mục tiêu** — Nối bước 1 vào bước 3 gửi `{"inputRef":"{step:1}"}`, chặn nối ngược phía client, kéo đổi thứ tự gửi một `PUT` và bỏ qua khi thả trong nửa khoảng cách.
- **Điều kiện & Dữ liệu** — `CanvasEdits` với ba nút A, B, C.
- **Bước** — Nối xuôi, nối ngược và kéo thả nút.
- **Kết quả mong đợi** — Gửi đúng `PATCH`/`PUT` và chặn nối ngược không gọi API.
- **Bằng chứng** — [CanvasEdits.test.tsx](../../../frontend/src/features/workflowBuilder/CanvasEdits.test.tsx#L44)

### WB-FE-19

- **UC** — UC-WB-03
- **Mục tiêu** — Lịch sử hoàn tác/làm lại tối đa 50 mục, ghi mới xóa Làm lại, hoàn tác thêm/sửa/đổi thứ tự gửi đúng yêu cầu ngược, xử lý `409` khi có bước phụ thuộc.
- **Điều kiện & Dữ liệu** — `useBuilderHistory` trên chuỗi thao tác.
- **Bước** — Ghi vượt 50 lần, hoàn tác, làm lại và mô phỏng từ chối 409.
- **Kết quả mong đợi** — Ngăn xếp chuẩn 50 mục và giữ nguyên ngăn xếp nếu hoàn tác bị từ chối.
- **Bằng chứng** — [useBuilderHistory.test.tsx](../../../frontend/src/features/workflowBuilder/useBuilderHistory.test.tsx)

### WB-FE-20

- **UC** — UC-WB-03
- **Mục tiêu** — Phím tắt trình soạn (`N`, `D`, `Delete`, `Alt+↑/↓`, `Ctrl/Cmd+Z`, `?`, `Ctrl/Cmd+S`) đúng phạm vi vùng soạn và không chặn nhập liệu.
- **Điều kiện & Dữ liệu** — `builderShortcuts` trong vùng soạn, ô nhập và tiêu đề trang.
- **Bước** — Bấm từng tổ hợp phím ở các vị trí tiêu điểm khác nhau.
- **Kết quả mong đợi** — Chỉ `Ctrl/Cmd+S` chạy toàn trang; phím chữ bỏ qua khi ở ô nhập hoặc tiêu đề.
- **Bằng chứng** — [builderShortcuts.test.tsx](../../../frontend/src/features/workflowBuilder/builderShortcuts.test.tsx)

### WB-FE-21

- **UC** — UC-WB-03
- **Mục tiêu** — Tự lưu debounce đúng 1500 ms, gom nhiều thay đổi, không gửi giá trị sai, flush khi rời bảng/chuyển bước, tạm dừng khi lỗi kèm nút Thử lại và cảnh báo rời trang.
- **Điều kiện & Dữ liệu** — `useAutosave` với đồng hồ giả (fake timers).
- **Bước** — Nhập liên tiếp ở 1499 ms/1500 ms, mô phỏng gửi chậm, lỗi và rời bảng.
- **Kết quả mong đợi** — Không có yêu cầu thừa và không mất dữ liệu đang nhập khi lỗi.
- **Bằng chứng** — [useAutosave.test.tsx](../../../frontend/src/features/workflowBuilder/useAutosave.test.tsx)

### WB-FE-22

- **UC** — UC-WB-02
- **Mục tiêu** — Chèn bước tại vị trí trên canvas bằng nút "Chèn bước vào đây" hoặc phím `A` gửi đúng `position = N + 1`.
- **Điều kiện & Dữ liệu** — `CanvasInsert` với ba bước.
- **Bước** — Chèn sau bước 1, sau bước cuối và bằng phím `A` ở bước 2.
- **Kết quả mong đợi** — Gửi đúng `position` tương ứng và cập nhật canvas.
- **Bằng chứng** — [CanvasInsert.test.tsx](../../../frontend/src/features/workflowBuilder/CanvasInsert.test.tsx)

### WB-FE-23

- **UC** — UC-WB-03
- **Mục tiêu** — Nhân bản bước tạo tên cộng `" (copy)"` ở `position = N + 1` (cắt giữ tối đa 255 ký tự), hỗ trợ hoàn tác xóa bản sao và phím tắt `D`.
- **Điều kiện & Dữ liệu** — `DuplicateStep` với bước có tên thường và tên dài 255 ký tự.
- **Bước** — Nhân bản bằng nút/phím `D` rồi hoàn tác.
- **Kết quả mong đợi** — Gửi đúng bản sao và hoàn tác xóa đúng mã bước mới.
- **Bằng chứng** — [DuplicateStep.test.tsx](../../../frontend/src/features/workflowBuilder/DuplicateStep.test.tsx)

### WB-FE-24

- **UC** — UC-WB-04
- **Mục tiêu** — Khối mức sẵn sàng hiển thị lỗi kèm nút "Đi tới bước" / "Add step", thông báo `"Ready to run"` khi hết lỗi, đọc lại một lần sau mỗi lần ghi và hiện lỗi có Thử lại.
- **Điều kiện & Dữ liệu** — `ReadinessChecklist` với phản hồi có lỗi, sẵn sàng, đang tải và lỗi mạng.
- **Bước** — Render và kích hoạt nút điều hướng tới bước lỗi.
- **Kết quả mong đợi** — Chọn đúng bước lỗi và khóa nút Xuất bản khi chưa sẵn sàng hoặc đọc lỗi.
- **Bằng chứng** — [ReadinessChecklist.test.tsx](../../../frontend/src/features/workflowBuilder/ReadinessChecklist.test.tsx)

### WB-FE-25

- **UC** — UC-WB-04
- **Mục tiêu** — Bảng chọn đánh dấu `aria-disabled` các loại trong `unavailableTypes` và chặn chọn bằng chuột hoặc phím Enter.
- **Điều kiện & Dữ liệu** — `PaletteAvailability` với `translate`, `tts` không khả dụng.
- **Bước** — Mở bảng chọn và bấm Enter trên loại bị khóa.
- **Kết quả mong đợi** — Không gửi yêu cầu thêm bước cho loại không khả dụng.
- **Bằng chứng** — [PaletteAvailability.test.tsx](../../../frontend/src/features/workflowBuilder/PaletteAvailability.test.tsx)

### WB-FE-26

- **UC** — UC-WB-04
- **Mục tiêu** — Hộp thoại xuất bản chỉ gửi `{"status":"published"}` khi sẵn sàng, khóa khi còn lỗi, hiện chi phí ước tính, hủy xuất bản gửi `{"status":"draft"}` và chống ấn đúp.
- **Điều kiện & Dữ liệu** — `PublishDialog` với trạng thái sẵn sàng, còn lỗi và đã xuất bản.
- **Bước** — Mở hộp thoại, bấm xác nhận xuất bản/hủy xuất bản và bấm đúp.
- **Kết quả mong đợi** — Đúng payload và chỉ gửi một yêu cầu.
- **Bằng chứng** — [cho phép](../../../frontend/src/features/workflowBuilder/PublishDialog.test.tsx#L26) · [chặn](../../../frontend/src/features/workflowBuilder/PublishDialog.test.tsx#L44) · [hủy xuất bản](../../../frontend/src/features/workflowBuilder/PublishDialog.test.tsx#L84)

### WB-FE-27

- **UC** — UC-WB-04
- **Mục tiêu** — Vùng bất đồng bộ hiển thị vùng bận có Skeleton cho mức sẵn sàng và khối lỗi có Thử lại khi so sánh bản nháp thất bại.
- **Điều kiện & Dữ liệu** — `AsyncStates` trong trạng thái chờ và lỗi.
- **Bước** — Render trạng thái đang tải và lỗi.
- **Kết quả mong đợi** — Hiện đúng nhãn truy cập và không hiển thị thông tin sai lệch.
- **Bằng chứng** — [AsyncStates.test.tsx](../../../frontend/src/features/workflowBuilder/AsyncStates.test.tsx)

### WB-FE-28

- **UC** — UC-WB-03
- **Mục tiêu** — Chuỗi hoàn tác/làm lại qua các bước bị xóa và tạo lại vẫn ánh xạ đúng mã bước mới.
- **Điều kiện & Dữ liệu** — `HistoryChains` thực hiện chuỗi thêm → sửa → xóa → hoàn tác → làm lại.
- **Bước** — Chạy các kịch bản chuỗi hoàn tác liên tiếp.
- **Kết quả mong đợi** — Mọi lần sửa/xóa sau khi tái tạo bước gửi đúng ID mới nhất.
- **Bằng chứng** — [HistoryChains.test.tsx](../../../frontend/src/features/workflowBuilder/HistoryChains.test.tsx)

### WB-FE-29

- **UC** — UC-WB-04
- **Mục tiêu** — Hộp thoại lưu phiên bản gửi `changelog` (tối đa 200 ký tự), phân biệt bản mới với bản trùng, và flush thay đổi đang chờ trước khi `POST` phiên bản.
- **Điều kiện & Dữ liệu** — `SaveVersionDialog` với chỉnh sửa bước đang chờ lưu.
- **Bước** — Mở hộp thoại lưu phiên bản khi sửa bước thành công và khi sửa bước bị từ chối.
- **Kết quả mong đợi** — Không gửi `POST` phiên bản nếu bước sửa trước đó bị từ chối.
- **Bằng chứng** — [SaveVersionDialog.test.tsx](../../../frontend/src/features/workflowBuilder/SaveVersionDialog.test.tsx)

### WB-FE-30

- **UC** — UC-WB-04
- **Mục tiêu** — Luồng lưu và xuất bản phiên bản theo thứ tự (lưu → chuyển con trỏ → đổi trạng thái), cho phép thử lại đúng bước lỗi và chống bấm đúp.
- **Điều kiện & Dữ liệu** — `PublishVersionFlow` với bản nháp khác phiên bản đang phát hành.
- **Bước** — Chạy luồng thành công và mô phỏng lỗi ở bước chuyển con trỏ hoặc đổi trạng thái.
- **Kết quả mong đợi** — Nút Thử lại chỉ gửi lại bước bị lỗi, không tạo phiên bản trùng.
- **Bằng chứng** — [PublishVersionFlow.test.tsx](../../../frontend/src/features/workflowBuilder/PublishVersionFlow.test.tsx)

### WB-FE-32

- **UC** — UC-WB-05
- **Mục tiêu** — Biểu mẫu sinh từ schema (`ParamForm`) hiển thị nhãn, lỗi dịch, hỗ trợ số `"0,7"`, bộ đếm chuỗi dài, danh sách đối tượng, bản đồ và đánh dấu lựa chọn ngoài danh sách.
- **Điều kiện & Dữ liệu** — Các `StepParamSchema` mẫu.
- **Bước** — Nhập và kiểm tra giá trị phát ra `{ok, value}`.
- **Kết quả mong đợi** — Kiểm lỗi tại chỗ chính xác cho mọi kiểu trường.
- **Bằng chứng** — [ParamForm.test.tsx](../../../frontend/src/features/workflowBuilder/ParamForm.test.tsx)

### WB-FE-33

- **UC** — UC-WB-05
- **Mục tiêu** — Khối "Other settings" giữ khóa lạ trên schema mở, chặn lưu trên schema đóng cho tới khi xóa, và ẩn `outputInputs`, `model`, `tier`.
- **Điều kiện & Dữ liệu** — `OtherSettings` với cấu hình có khóa không khai báo.
- **Bước** — Render ở chế độ schema mở và đóng rồi xóa khóa lạ.
- **Kết quả mong đợi** — Bảo toàn khóa mở và buộc xóa khóa lạ ở schema đóng.
- **Bằng chứng** — [OtherSettings.test.tsx](../../../frontend/src/features/workflowBuilder/OtherSettings.test.tsx)

### WB-FE-34

- **UC** — UC-WB-05
- **Mục tiêu** — Hộp thoại "Add step" chỉ hiện trường bắt buộc và khối tham chiếu tệp, khóa xác nhận khi thiếu nguồn tệp, gắn lỗi máy chủ đúng vị trí và đặt `aria-disabled` khi đang gửi.
- **Điều kiện & Dữ liệu** — `AddStepDialog` với bước có trường bắt buộc và khe tệp.
- **Bước** — Thử gửi thiếu trường, thiếu nguồn tệp, lỗi thuộc bước mới và lỗi thuộc bước khác.
- **Kết quả mong đợi** — Chặn gửi thiếu, báo lỗi đúng ô/phía trên biểu mẫu và giữ nguyên văn bản đã nhập.
- **Bằng chứng** — [AddStepDialog.test.tsx](../../../frontend/src/features/workflowBuilder/AddStepDialog.test.tsx)

### WB-FE-35

- **UC** — UC-WB-05
- **Mục tiêu** — `StepPanel` ẩn JSON vào mục Nâng cao, tự lưu khi hợp lệ, giữ `outputInputs`, đồng bộ hai chiều khi sửa JSON Nâng cao và quay về ô JSON khi thiếu schema.
- **Điều kiện & Dữ liệu** — `StepPanel` có và không có schema khai báo.
- **Bước** — Chỉnh trên biểu mẫu và trong mục Nâng cao.
- **Kết quả mong đợi** — Đồng bộ nhất quán và không gửi khi lỗi.
- **Bằng chứng** — [StepPanel.test.tsx](../../../frontend/src/features/workflowBuilder/StepPanel.test.tsx)

### WB-FE-38

- **UC** — UC-WB-05
- **Mục tiêu** — Kịch bản trên trang: thêm `connector.call` qua hộp thoại và sửa `method` trong biểu mẫu mà không mở ô JSON; Hủy trở về bảng chọn không gửi gì.
- **Điều kiện & Dữ liệu** — `WorkflowBuilderPage` với danh sách loại bước đầy đủ.
- **Bước** — Chọn `connector.call`, điền thông tin bắt buộc, lưu rồi sửa `method`.
- **Kết quả mong đợi** — Gửi đúng một yêu cầu thêm và một yêu cầu sửa.
- **Bằng chứng** — [WorkflowBuilderPage.test.tsx](../../../frontend/src/features/workflowBuilder/WorkflowBuilderPage.test.tsx)

### WB-FE-40

- **UC** — UC-WB-05
- **Mục tiêu** — Khối "Files from earlier steps" dùng `<fieldset>` theo khe, tự chọn nguồn duy nhất, hỗ trợ "Run upload", giới hạn dòng đánh số, giữ tham chiếu hỏng chỉ đọc và xóa khóa `outputInputs` khi rỗng.
- **Điều kiện & Dữ liệu** — `FileRefsSection` với nhiều cấu hình khe.
- **Bước** — Chọn nguồn, thêm/xóa dòng đánh số và kiểm tra giá trị phát ra.
- **Kết quả mong đợi** — Đúng cấu trúc ARIA, quản lý tiêu điểm và payload `outputInputs`.
- **Bằng chứng** — [FileRefsSection.test.tsx](../../../frontend/src/features/workflowBuilder/FileRefsSection.test.tsx)

### WB-FE-41

- **UC** — UC-WB-05
- **Mục tiêu** — Tham chiếu tệp trên trang soạn: chọn bước có khe tệp mở hộp thoại, tự chọn nguồn duy nhất, tự lưu `outputInputs` mới và gắn lỗi từ chối đúng vị trí.
- **Điều kiện & Dữ liệu** — `FileRefsPage` với nhiều bước nguồn.
- **Bước** — Thêm bước đọc tệp, đổi nguồn trong bảng bước và mô phỏng lỗi từ chối.
- **Kết quả mong đợi** — Tự lưu đúng `outputInputs` và hiển thị lỗi dịch.
- **Bằng chứng** — [FileRefsPage.test.tsx](../../../frontend/src/features/workflowBuilder/FileRefsPage.test.tsx)

### WB-FE-42

- **UC** — UC-WB-02, UC-WB-05
- **Mục tiêu** — Chèn bước đọc tệp sau bước N chỉ liệt kê đầu ra của các bước trước theo thứ tự mới từ máy chủ.
- **Điều kiện & Dữ liệu** — `FileRefsInsert` chèn vào giữa quy trình.
- **Bước** — Chèn bước đọc tệp sau bước N và kiểm tra danh sách nguồn.
- **Kết quả mong đợi** — Không liệt kê đầu ra của các bước đứng sau vị trí chèn.
- **Bằng chứng** — [FileRefsInsert.test.tsx](../../../frontend/src/features/workflowBuilder/FileRefsInsert.test.tsx)

### WB-FE-43

- **UC** — UC-WB-05
- **Mục tiêu** — Mọi thuộc tính `aria-describedby` trong hộp thoại thêm bước và bảng bước đều trỏ tới `id` thật trong DOM.
- **Điều kiện & Dữ liệu** — `AddStepDialog` và `StepPanel` ở các trạng thái hợp lệ/lỗi.
- **Bước** — Quét mọi phần tử có `aria-describedby`.
- **Kết quả mong đợi** — Không có tham chiếu `id` mồ côi nào.
- **Bằng chứng** — [DescribedBy.test.tsx](../../../frontend/src/features/workflowBuilder/DescribedBy.test.tsx)

### WB-FE-45

- **UC** — UC-WB-06
- **Mục tiêu** — Điều khiển ghim trên `StepPanel`: ba chế độ cho `llm.text`, bắt buộc model cho `image.gen`, ẩn ở loại không có model, gửi tối đa một trong `model`/`tier`, giữ model đã tắt và nút "Gỡ bỏ" khi ghim thừa.
- **Điều kiện & Dữ liệu** — `StepPanel` cho `llm.text`, `image.gen` và `translate`.
- **Bước** — Chuyển giữa Mặc định, Theo hạng, Model cụ thể và bấm Gỡ bỏ.
- **Kết quả mong đợi** — Gửi đúng một `PATCH` hợp lệ không làm mất các khóa khác.
- **Bằng chứng** — [StepPanel.test.tsx](../../../frontend/src/features/workflowBuilder/StepPanel.test.tsx)

### WB-FE-46

- **UC** — UC-WB-06
- **Mục tiêu** — Hiển thị giá ước tính từng bước và tổng trên trang soạn cùng hộp thoại xuất bản; cập nhật sau khi đổi ghim; ẩn khi tắt tín dụng (`503`) và hiển thị dấu `"–"` khi lỗi đọc.
- **Điều kiện & Dữ liệu** — `WorkflowBuilderPage` và `PublishDialog` với các phản hồi `/estimate`.
- **Bước** — Đổi ghim model, kiểm tra dòng giá, tổng và hộp thoại xuất bản.
- **Kết quả mong đợi** — Nhất quán một con số giữa trang soạn và hộp thoại xuất bản.
- **Bằng chứng** — [WorkflowBuilderPage.test.tsx](../../../frontend/src/features/workflowBuilder/WorkflowBuilderPage.test.tsx) · [PublishDialog.test.tsx](../../../frontend/src/features/workflowBuilder/PublishDialog.test.tsx)

### WB-FE-47

- **UC** — UC-WB-05, UC-WB-06
- **Mục tiêu** — Dựng quy trình ba bước `fetch_video` → `llm.text` (ghim model) → `probe` (đọc video) hoàn toàn qua biểu mẫu, ghim và cổng tệp mà không mở ô JSON.
- **Điều kiện & Dữ liệu** — `WorkflowBuilderFlow` mô phỏng đầy đủ luồng trình soạn (AC-18 nửa frontend).
- **Bước** — Thêm và cấu hình lần lượt ba bước trên trang soạn.
- **Kết quả mong đợi** — Mọi yêu cầu ghi hợp lệ và dòng giá từng bước/tổng cập nhật đúng theo ghim.
- **Bằng chứng** — [WorkflowBuilderFlow.test.tsx](../../../frontend/src/features/workflowBuilder/WorkflowBuilderFlow.test.tsx)

### WB-FE-48

- **UC** — UC-WB-07
- **Mục tiêu** — Trang chạy hiển thị `"Đã tính N / ước tính M Credit"`, `"chưa có ước tính"` khi `estimatedCredits` là `null`, ẩn khi tắt tín dụng và cập nhật theo lần đọc lại.
- **Điều kiện & Dữ liệu** — `Pipeline` và `RunProgressPage` với dữ liệu bước có/không có tín dụng.
- **Bước** — Render tiến độ lượt chạy và làm mới dữ liệu.
- **Kết quả mong đợi** — Hiển thị đúng định dạng ở cả trạng thái bật và tắt tín dụng.
- **Bằng chứng** — [Pipeline.test.tsx](../../../frontend/src/features/workflow/Pipeline.test.tsx) · [RunProgressPage.test.tsx](../../../frontend/src/features/workflow/RunProgressPage.test.tsx)

## Integration test

### WB-IT-01

- **UC** — UC-WB-02, UC-WB-04
- **Mục tiêu** — Chèn bước ở `position` 2 dời bước sau, từ chối `position` ngoài khoảng (`400` hai ngôn ngữ), tám lần chèn đồng thời ở vị trí 1 tạo dãy 1..8 không hở, và kiểm tra phân quyền đọc mức sẵn sàng (`GET /readiness`).
- **Điều kiện & Dữ liệu** — Ứng dụng Spring Boot + PostgreSQL (chạy trong CI).
- **Bước** — Chạy test tích hợp chèn bước đồng thời và truy vấn readiness theo vai trò.
- **Kết quả mong đợi** — Thứ tự bước liên tục không trùng/hở; phân quyền `401`/`403`/`404`/`200` đúng quy định.
- **Bằng chứng** — [WorkflowStepInsertIT](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/WorkflowStepInsertIT.java) · [WorkflowReadinessIT](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/WorkflowReadinessIT.java)

### WB-IT-02

- **UC** — UC-WB-06
- **Mục tiêu** — Ước tính chi phí theo ghim (hạng, model, model ảnh), trả `complete: false` khi model chưa có giá, tổng ước tính khớp số kiểm tra lúc chạy và `estimatedCredits` của quy trình.
- **Điều kiện & Dữ liệu** — `WorkflowEstimateIT`, `StepPricerTest`, `EstimateBreakdownTest`.
- **Bước** — Gọi `GET /api/v1/workflows/{id}/estimate` và đơn vị tính giá chung.
- **Kết quả mong đợi** — Bộ định giá chung thống nhất giữa ước tính và lớp chặn đầu lượt chạy.
- **Bằng chứng** — [WorkflowEstimateIT](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/WorkflowEstimateIT.java) · [StepPricerTest](../../../backend/modules/workflow/src/test/java/com/flowcortex/workflow/application/StepPricerTest.java) · [EstimateBreakdownTest](../../../backend/modules/workflow/src/test/java/com/flowcortex/workflow/application/EstimateBreakdownTest.java)

### WB-IT-03

- **UC** — UC-WB-07
- **Mục tiêu** — Lượt chạy ba bước `fetch_video` → `llm.text` ghim model → `probe` hoàn tất có `chargedCredits` từng bước khớp `estimatedCredits` và khớp sổ tín dụng theo `run_step_id`; cả hai là `null` khi tắt tín dụng (AC-18 nửa backend).
- **Điều kiện & Dữ liệu** — `RunStepCreditsProofIT`, `CreditsIT`, `CreditsSwitchedOffIT`, `RunStepCreditsImplTest`.
- **Bước** — Chạy lượt thực thi giả lập worker rồi kiểm tra phản hồi lượt chạy và sổ tín dụng.
- **Kết quả mong đợi** — Đối chiếu chính xác giữa chi phí từng bước, tổng lượt chạy và bảng sổ tín dụng.
- **Bằng chứng** — [RunStepCreditsProofIT](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/RunStepCreditsProofIT.java) · [CreditsIT](../../../backend/boot/app/src/test/java/com/flowcortex/app/credit/CreditsIT.java) · [CreditsSwitchedOffIT](../../../backend/boot/app/src/test/java/com/flowcortex/app/credit/CreditsSwitchedOffIT.java) · [RunStepCreditsImplTest](../../../backend/modules/workflow/src/test/java/com/flowcortex/workflow/application/RunStepCreditsImplTest.java)

## Nghiệm thu thủ công

### WB-E2E-01

- **UC** — UC-WB-01, UC-WB-02, UC-WB-04
- **Trạng thái** — Chưa tự động hóa (nghiệm thu thủ công trên trình duyệt).
- **Mục tiêu** — Tạo quy trình mới, thêm hai bước `echo`, đổi thứ tự trên danh sách hoặc canvas, kiểm tra sẵn sàng và chạy từ trang chi tiết đến khi hoàn tất.
- **Điều kiện** — Tài khoản thành viên đã đăng nhập trên môi trường chạy đầy đủ.
- **Bước** — Bấm "Quy trình mới", thêm hai bước `echo`, đổi thứ tự, mở trang chi tiết và khởi chạy.
- **Kết quả mong đợi** — Quy trình lưu đúng thứ tự và lượt chạy hoàn tất không lỗi.
