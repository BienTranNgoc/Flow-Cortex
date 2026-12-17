# Trình soạn quy trình

**Trạng thái: đang triển khai theo lát.** Lát 1 (soạn theo danh sách) và lát canvas (chọn, sắp xếp, nối bước bằng chuột hoặc bàn phím) đã có mã và test ở `frontend/src/features/workflowBuilder`. Chèn bước tại một vị trí (backend nhận `position`), nút "Chèn bước tại đây" trên canvas, kiểm tra sẵn sàng, nút Xuất bản và Hủy xuất bản, hoàn tác (cả xóa bước), nhân bản bước, phím tắt và lưu tự động đã có mã và test. Biểu mẫu theo schema, tham chiếu bằng `@` và lưu phiên bản kèm xuất bản phiên bản là **dự kiến** hoặc đang chờ và chưa mô tả ở đây.

## UC-WB-01 — Soạn quy trình theo danh sách bước

- **Tác nhân** — Chủ sở hữu quy trình. Thành viên khác và quản trị viên không sở hữu quy trình chỉ thấy thông báo, không có điều khiển ghi.
- **Điều kiện trước** — Thành viên đã đăng nhập. Trang soạn chỉ hiện điều khiển khi phản hồi `getWorkflow` có `owned` bằng `true`. Cờ `owned` do backend tính, nên một quy trình công khai do chính thành viên sở hữu vẫn sửa được, còn quy trình riêng tư của người khác thì không.
- **Luồng chính** — Thành viên bấm "Quy trình mới" ở trang `/workflows`, nhập tên (mặc định `Untitled workflow`) và vào `/workflows/:id/edit`. Tại đây thành viên thêm bước từ bảng chọn, sửa tên, tham chiếu đầu vào và cài đặt JSON của từng bước, đổi thứ tự bằng nút Chuyển lên hoặc Chuyển xuống, xóa bước, đổi tên hoặc xóa quy trình. Sau đó thành viên mở trang chi tiết để chạy quy trình.
- **Luồng thay thế** — Tên trống bị chặn ngay trên máy khách và không gửi yêu cầu. Máy chủ từ chối tên dài hơn 255 ký tự bằng `400` ở khóa `name`, hộp thoại giữ nguyên chữ đã nhập. Cài đặt không phải JSON, không phải đối tượng hoặc dài hơn 50.000 ký tự làm nút Lưu bị khóa và giữ nguyên văn bản. Khi sắp xếp lại bị từ chối, danh sách trở về thứ tự cũ. Xóa quy trình đã bị xóa ở nơi khác (`404`) vẫn đưa về danh sách.
- **Kết quả** — Quy trình có danh sách bước đúng thứ tự, sẵn sàng để chạy từ trang chi tiết.

### Quy tắc chủ sở hữu

- Nút "Sửa quy trình" trên trang chi tiết chỉ hiện khi `workflow.owned` đúng. Thành phần `EditWorkflowLink` đã có, nhưng khe cắm ở trang chi tiết (`detailSlots`) chưa có trên nhánh nền, nên chưa nối vào `WorkflowDetailPage`.
- Trang soạn tải quy trình bằng `getWorkflow` và chỉ cho sửa khi `owned` đúng. Phản hồi `404` hiện "không tồn tại hoặc đã bị xóa" kèm liên kết về danh sách. Phản hồi `owned` sai hiện "chỉ chủ sở hữu được sửa" kèm liên kết về trang chi tiết và không gửi yêu cầu ghi nào.
- Mọi yêu cầu ghi của một quy trình đi qua một hàng đợi tuần tự, vì máy chủ cũng ghi tuần tự theo từng quy trình.
- Bảng chọn ẩn 13 loại bước chạy trên media worker khi `/capabilities` báo `mediaEnabled` sai, vì lượt chạy chúng bị từ chối từ đầu. Bước đã có trong quy trình không bị ẩn. Cờ `productVideoEnabled` không ẩn loại bước nào.

## UC-WB-02 — Soạn quy trình trên canvas

- **Tác nhân** — Chủ sở hữu quy trình, như UC-WB-01.
- **Điều kiện trước** — Đang ở trang `/workflows/:id/edit` và `owned` đúng. Công tắc "Danh sách" và "Canvas" (`aria-pressed`) dùng chung một trạng thái quy trình. Từ 768 px mặc định là Canvas và danh sách thu gọn thành một dòng tóm tắt; dưới 768 px mặc định là Danh sách. Mã `@xyflow/react` chỉ được tải khi Canvas hiện lần đầu.
- **Luồng chính** — Canvas vẽ mỗi bước thành một nút theo thứ tự từ trái sang phải và mỗi cạnh của `getWorkflowGraph` thành một đường: bước kế tiếp là nét liền, "đọc" là nét đứt có nhãn, "đầu ra" là nét chấm có nhãn, kèm chú giải bên dưới. Chủ sở hữu bấm một nút để mở cùng bảng bước với danh sách, kéo nút sang phải hoặc trái của nút bên cạnh để đổi thứ tự (một `PUT` khi thả, không gửi gì nếu thả trong nửa khoảng cách), kéo từ chốt ra của một bước tới chốt vào của bước đứng sau, hoặc chọn "Đọc từ" ở bảng bước, để ghi `inputRef` dạng `{step:N}`. Mỗi lần ghi thành công đồ thị được tải lại.
- **Luồng thay thế** — Nối ngược (nguồn không đứng trước đích) bị chặn trên máy khách, không gửi yêu cầu và thông báo "Một bước chỉ đọc được kết quả của bước đứng trước nó" trong vùng trạng thái. Máy chủ từ chối tham chiếu (`422`) thì cạnh không được vẽ và dòng từ chối hiện phía trên canvas. Sắp xếp bị từ chối thì nút trở về chỗ cũ (hoặc nhảy về ngay khi bật giảm chuyển động). Đọc đồ thị lỗi `500` hiện khối lỗi có "Thử lại" trong khi danh sách và bảng bước vẫn dùng được. Bước đang chọn bị xóa ở nơi khác thì bỏ chọn và đưa tiêu điểm về tiêu đề canvas.
- **Vấn đề trong đồ thị** — Nút có vấn đề mang huy hiệu (biểu tượng, số lượng và chữ ẩn cho từng loại `MALFORMED`, `UNKNOWN_STEP`, `AMBIGUOUS_NAME`, `NOT_EARLIER`). Dòng tóm tắt "N vấn đề ở M bước" có liên kết tới nút đầu tiên; khi hết vấn đề dòng này trống và vùng trạng thái ẩn đọc "Không có vấn đề".
- **Tên nút** — Mỗi nút là nút bấm có `aria-label` dựng theo ngôn ngữ hiện tại, ví dụ "Step 2 of 5: Greet, Translate, remote, reads from step 1, 1 problem: …" hoặc "Bước 2 trên 5: …". Bước chưa đặt tên dùng nhãn loại bước. Cạnh và biểu tượng trang trí là `aria-hidden`.
- **Thu phóng** — Phóng to, Thu nhỏ và Vừa khung có tên truy cập; Phóng to và Thu nhỏ dùng `aria-disabled` ở giới hạn. Khi người dùng bật giảm chuyển động, mọi thay đổi khung nhìn có thời lượng 0.
- **Kết quả** — Quy trình có thứ tự và các tham chiếu đúng, nhìn thấy được trên canvas mà không phải đọc JSON.

### Chèn bước tại một vị trí

- Yêu cầu thêm bước `POST /api/v1/workflows/{id}/steps` nhận thêm trường `position` (số nguyên, bắt đầu từ 1). Không gửi `position` thì bước được thêm vào cuối như trước.
- `position` hợp lệ từ 1 đến số bước hiện có cộng một. Giá trị 0, số âm hoặc lớn hơn số bước cộng một bị từ chối bằng `400` ở khóa `position`, chữ theo ngôn ngữ của người gọi, và không có bước nào đổi.
- Các bước từ vị trí đó trở đi lùi xuống một thứ tự. Máy chủ làm việc này trong một giao dịch, dùng chung bộ tính lại thứ tự với xóa bước và đổi thứ tự; các tham chiếu `{step:N}` trỏ tới những bước đã lùi được viết lại theo số mới, và nếu bước chèn làm một tham chiếu trỏ tới bước đứng sau nó thì yêu cầu bị từ chối như các thao tác khác.
- Trên canvas, mỗi nút có nút "Chèn bước vào đây, sau bước N" ở khoảng trống bên phải, kể cả nút cuối. Bấm nút (hoặc `A` khi nút có tiêu điểm) mở bảng chọn loại bước; chọn một loại gửi đúng một `POST` có `position` bằng N cộng một. Sau nút cuối `position` bằng số bước cộng một, tức là thêm vào cuối. Máy chủ từ chối `position` (danh sách đã đổi ở nơi khác) thì lời từ chối hiện trong bảng chọn và danh sách được tải lại.

### Phím tắt trên canvas

Canvas là một điểm dừng Tab; trong đó các phím dùng tiêu điểm cuốn (roving). Phím chữ chỉ có tác dụng khi tiêu điểm đang ở một nút của canvas, nên gõ `a` hoặc `c` trong ô tên không mở gì.

| Phím | Tác dụng |
|---|---|
| ← và → | Chuyển tiêu điểm sang nút trước hoặc nút sau |
| Enter hoặc Space | Chọn bước và mở bảng bước |
| Alt + ← hoặc Alt + → | Chuyển bước lên trước hoặc xuống sau, tiêu điểm ở lại nút vừa chuyển |
| `A` | Mở bảng chọn loại bước để chèn một bước ngay sau nút đang có tiêu điểm (`position` bằng thứ tự nút cộng một) |
| `D` | Nhân bản bước ở nút đang có tiêu điểm |
| `C` | Mở "Đọc từ" cho bước đang chọn |
| Delete | Mở hộp xác nhận xóa bước |
| Escape hoặc Tab | Rời canvas; Escape đưa tiêu điểm về tiêu đề canvas, Tab sang điều khiển kế tiếp |

## UC-WB-03 — Công cụ soạn: hoàn tác, phím tắt, tự lưu

### Hoàn tác và làm lại

Trang giữ trong bộ nhớ tối đa 50 lần ghi thành công của phiên (thêm bước, sửa tên, tham chiếu hoặc cài đặt, đổi thứ tự, đổi tên quy trình). Lần ghi thứ 51 đẩy bản cũ nhất ra; rời trang thì lịch sử mất. Nút Hoàn tác, Làm lại và Ctrl/Cmd+Z, Ctrl/Cmd+Shift+Z, Ctrl+Y gửi ngược hoặc gửi lại đúng lần ghi đó: hoàn tác thêm bước gửi `DELETE`, hoàn tác sửa chỉ gửi các khóa đã đổi về giá trị cũ, hoàn tác đổi thứ tự gửi lại dãy trước đó. Một ghi mới xóa phần Làm lại. Hoàn tác bị máy chủ từ chối thì lịch sử giữ nguyên; `409` vì bước khác đang đọc bước đó mở hộp thoại danh sách bước đọc. Xóa quy trình, lưu phiên bản, xuất bản và đổi chế độ hiển thị không vào lịch sử. Xóa bước và nhân bản bước có vào lịch sử: hoàn tác xóa bước thêm lại bước với đúng loại, tên, tham chiếu, cài đặt và `position` cũ (bước quay lại dưới một mã mới), còn Làm lại xóa nó lần nữa; hoàn tác nhân bản gửi `DELETE` cho bản sao.

### Nhân bản bước

Nút "Nhân bản" ở hàng bước, ở bảng bước, phím `D` (vùng soạn) hoặc `D` ở nút canvas gửi một yêu cầu thêm bước có cùng loại, tham chiếu đầu vào và cài đặt, tên cộng " (copy)" và `position` bằng thứ tự bước gốc cộng một. Tên gốc được cắt để cả tên không quá 255 ký tự. Bản sao được chọn và tiêu điểm chuyển sang ô tên.

### Phím tắt của trình soạn

Phím chữ chỉ có tác dụng khi tiêu điểm nằm trong vùng soạn (danh sách và bảng bước), ngoài ô nhập, ô chọn và hộp thoại; tiêu đề trang không thuộc vùng này. Chỉ Ctrl/Cmd+S có tác dụng ở mọi nơi trên trang.

| Phím | Tác dụng |
|---|---|
| `N` | Mở bảng chọn loại bước để thêm bước |
| `D` | Nhân bản bước đang chọn |
| Delete | Mở hộp xác nhận xóa bước đang chọn |
| Alt + ↑ hoặc Alt + ↓ | Chuyển bước đang chọn lên hoặc xuống |
| Ctrl/Cmd + Z | Hoàn tác |
| Ctrl/Cmd + Shift + Z hoặc Ctrl + Y | Làm lại |
| `?` | Mở danh sách phím tắt; Escape đóng |
| Ctrl/Cmd + S | Gửi ngay thay đổi đang chờ, không mở hộp thoại lưu của trình duyệt |

### Tự lưu

Các trường của bảng bước (tên, tham chiếu, cài đặt) tự lưu sau đúng 1500 ms kể từ lần đổi cuối: chưa tới 1500 ms thì không có yêu cầu nào, mười lần đổi trong một giây chỉ gửi một yêu cầu với giá trị cuối. Mỗi bước có tối đa một yêu cầu đang chạy; đổi trong lúc đó thì chờ câu trả lời rồi gửi một lần. JSON sai, xung đột chưa giải quyết hoặc trường bị từ chối không bao giờ được gửi. Thay đổi đang chờ được gửi khi rời ô, khi chọn bước khác và khi rời trang trong ứng dụng; đóng hoặc tải lại trang khi còn thay đổi chưa gửi hoặc lưu lỗi thì trình duyệt hỏi xác nhận. Dòng trạng thái (vùng `polite`) đọc "Đã lưu mọi thay đổi", "Đang lưu...", "Chưa lưu: hãy sửa ô được đánh dấu" hoặc "Không lưu được" kèm nút Thử lại; lưu lỗi giữ nguyên văn bản và tạm dừng tự lưu tới lần đổi kế tiếp hoặc khi bấm Thử lại hay Lưu ngay.

Giới hạn hiện tại: rời trang trong ứng dụng gửi thay đổi đang chờ ngay khi bảng bước đóng, nhưng điều hướng không chờ câu trả lời; một lần gửi lỗi sau khi bảng đã đóng không còn chỗ để hiện thông báo.

## UC-WB-04 — Kiểm tra sẵn sàng và xuất bản

### Đọc mức sẵn sàng

- `GET /api/v1/workflows/{id}/readiness` (`getWorkflowReadiness`) chỉ dành cho chủ sở hữu: `403` cho người xem được nhưng không sở hữu, `404` cho người không thấy hoặc mã không có, `401` khi chưa đăng nhập. Máy chủ đọc bản nháp đang sống, không đọc phiên bản đã lưu.
- Phản hồi có `ready`, `faults` và `unavailableTypes`. Mỗi lỗi có `stepOrder` (0 cho cả quy trình, khi đó `stepId` rỗng), `stepId`, `kind` và `message` theo ngôn ngữ của người gọi. `INCOMPLETE` là lỗi mà lúc bắt đầu chạy cũng sẽ báo, ví dụ quy trình không có bước; `UNAVAILABLE` là bước mà loại của nó (hoặc loại con của `iterate`) không chạy được trên máy chủ lúc này. `ready` đúng khi `faults` rỗng. `unavailableTypes` liệt kê các loại bước máy chủ chưa chạy được, kể cả khi chưa có bước nào dùng chúng.
- Đọc mức sẵn sàng không ghi gì và không tính phí.

### Trên trang soạn

- Khối "Sẵn sàng chạy chưa?" dưới dòng trạng thái hiện "Ready to run" hoặc "N việc cần sửa" kèm một dòng cho mỗi lỗi ("Bước 2 Greet: ..." hoặc "Quy trình: ..."). Nút "Đi tới bước" chọn bước đó; lỗi cho cả quy trình có nút "Thêm bước". Đọc lại đúng một lần sau mỗi lần ghi thành công, không thăm dò theo giờ; số lỗi đổi thì vùng `polite` thông báo.
- Đang tải hiện vùng bận có Skeleton và chữ ẩn "Đang kiểm tra quy trình có chạy được không". Đọc lỗi hiện khối lỗi có "Thử lại".
- Bảng chọn loại bước vẫn liệt kê loại nằm trong `unavailableTypes` nhưng đặt `aria-disabled` và chữ "Không có trên máy chủ lúc này"; chọn nó không gửi gì. Khác với việc ẩn 13 loại media khi `mediaEnabled` sai. Chưa có câu trả lời mức sẵn sàng thì chưa khóa loại nào.
- Nút "Xuất bản" chỉ dùng được khi `ready` đúng; không thì `aria-disabled` kèm mô tả "N việc cần sửa trước" hoặc "Chưa rõ trạng thái sẵn sàng" khi đọc lỗi. Cạnh lý do có nút "Xem việc cần sửa" đưa tiêu điểm tới khối kiểm tra sẵn sàng. Hộp thoại ghi chế độ hiển thị bằng chữ (Riêng tư, Không công khai, Công khai), phiên bản thành viên sẽ chạy ("phiên bản N" khi quy trình có `servedVersion`, không thì "bản nháp đúng như hiện tại") và, khi `estimatedCredits` không rỗng (kể cả 0), dòng chi phí mỗi lần chạy; xác nhận gửi một `PATCH` chỉ có `{"status":"published"}`. Ấn đúp chỉ gửi một yêu cầu. Quy trình đã xuất bản có nút "Hủy xuất bản" (có xác nhận) gửi `{"status":"draft"}`.
- Trước khi xuất bản, thay đổi đang chờ trong bảng bước được gửi và phải được máy chủ trả lời xong; yêu cầu xuất bản đi qua cùng hàng đợi ghi tuần tự nên không vượt trước ghi nào đang chờ. Nếu lần lưu đó bị từ chối hoặc lỗi, hộp thoại báo "Chưa lưu được chỉnh sửa mới nhất nên chưa xuất bản" và không gửi yêu cầu xuất bản.
- `position` của yêu cầu thêm bước chỉ nhận số nguyên JSON: `1.5`, `"2"` và `2.0` bị `400` ở khóa `position` thay vì bị làm tròn. Chèn một bước trước bước media đầu tiên khiến bước media sau đó không còn đứng sau bước media nào, nên bị `400` ở khóa `steps[1].type` và danh sách giữ nguyên.
- Chưa có: lưu phiên bản, "Xuất bản phiên bản N như đã lưu" và "Lưu bản nháp rồi xuất bản"; chúng chờ hook `useSaveVersion` của nhóm member-ui.

## UC-WB-05 — Cài đặt bước bằng biểu mẫu

- **Nguồn danh sách loại** — Trình soạn đọc `GET /api/v1/step-types` (`getStepTypes`) một lần mỗi lần tải trang; bảng chọn có 39 loại (thêm `llm.text`, `image.gen` và 11 thao tác video). 11 thao tác video đọc tệp (inspect, contact_sheet, detect_shots, still, flip, reframe, derive, grade_match, concat_video, caption_burn, clean_overlay) bị ẩn tới khi có trình soạn tham chiếu tệp. Đọc lỗi thì bảng chọn hiện dòng lỗi có "Thử lại" và vẫn liệt kê các loại trong bảng hiển thị.
- **Thêm bước có trường bắt buộc** — Chọn loại có trường bắt buộc (trừ `outputInputs`) mở hộp thoại "Add step: <loại>" chỉ có các trường đó. Thiếu trường thì chặn, báo lỗi và đưa tiêu điểm tới ô đầu tiên bị lỗi. Máy chủ từ chối thì hộp thoại giữ nguyên chữ đã nhập và hiện lý do dưới ô. Loại không có trường bắt buộc thêm ngay, không gửi khóa `config`.
- **Biểu mẫu trong bảng bước** — Cài đặt hiện thành các ô sinh từ schema (chữ, số, bật tắt, lựa chọn, danh sách, bản đồ, JSON). Mặc định chỉ để hiển thị, không ghi vào bước. Luật kiểm tra phía client giống máy chủ (xem `docs/features/workflow-step-params`, mục «Kiểm tra tham số khi lưu bước»); giá trị sai không bao giờ được gửi. Khóa đã lưu mà schema không khai báo nằm ở "Other settings" và được giữ khi lưu.
- **JSON dự phòng** — Ô JSON chỉ còn trong mục "Advanced" (đóng sẵn). Với loại máy chủ không khai báo schema, hoặc khi không đọc được danh sách loại, ô JSON là giao diện chính kèm thông báo.
- **Lỗi từ chối của máy chủ** — Dòng `steps[i].config` dạng `<path>: <CODE> <chi tiết>` được dịch sang ngôn ngữ giao diện và gắn vào đúng ô; dòng không đọc được hiện câu chung kèm dòng gốc.

## Sơ đồ use case

![Use case trình soạn quy trình](diagrams/images/use-case.svg)

Các thao tác của chủ sở hữu nằm trong ranh giới tính năng. [Nguồn PlantUML](diagrams/source/use-case.puml)

## Sơ đồ hoạt động

![Activity trình soạn quy trình](diagrams/images/activity.svg)

Vòng lặp thêm và sửa bước, kèm nhánh từ chối của máy chủ. [Nguồn PlantUML](diagrams/source/activity.puml)

## Kiểm thử

Các ca dưới đây là test vitest chạy bằng `npm run test -w frontend -- src/features/workflowBuilder`. Ghi kết quả từng lần chạy theo [hướng dẫn kiểm thử](../../TESTING.md).

| Mã | Ca | Test |
|---|---|---|
| WB-FE-01 | Trang soạn hiện vùng bận khi đang tải, rồi tiêu đề và một hàng cho mỗi bước | [loading](../../../frontend/src/features/workflowBuilder/WorkflowBuilderPage.test.tsx#L28) · [chủ sở hữu](../../../frontend/src/features/workflowBuilder/WorkflowBuilderPage.test.tsx#L38) |
| WB-FE-02 | `404`, người khác, quản trị viên không sở hữu và lỗi `500` có Thử lại | [404](../../../frontend/src/features/workflowBuilder/WorkflowBuilderPage.test.tsx#L48) · [người khác](../../../frontend/src/features/workflowBuilder/WorkflowBuilderPage.test.tsx#L62) · [quản trị viên](../../../frontend/src/features/workflowBuilder/WorkflowBuilderPage.test.tsx#L75) · [500](../../../frontend/src/features/workflowBuilder/WorkflowBuilderPage.test.tsx#L84) |
| WB-FE-03 | Liên kết sửa chỉ hiện cho chủ sở hữu, không phụ thuộc chế độ hiển thị | [chủ sở hữu](../../../frontend/src/features/workflowBuilder/EditWorkflowLink.test.tsx#L13) · [người khác](../../../frontend/src/features/workflowBuilder/EditWorkflowLink.test.tsx#L22) · [theo quyền sở hữu](../../../frontend/src/features/workflowBuilder/EditWorkflowLink.test.tsx#L28) |
| WB-FE-04 | Nút "Quy trình mới" nằm sau liên kết thống kê, Enter tạo với tên mặc định, tên trống bị chặn, tên bị máy chủ từ chối giữ hộp thoại, Escape trả tiêu điểm, nút khóa khi đang gửi | [vị trí](../../../frontend/src/features/workflowBuilder/NewWorkflowButton.test.tsx#L37) · [tạo](../../../frontend/src/features/workflowBuilder/NewWorkflowButton.test.tsx#L55) · [trống](../../../frontend/src/features/workflowBuilder/NewWorkflowButton.test.tsx#L71) · [bị từ chối](../../../frontend/src/features/workflowBuilder/NewWorkflowButton.test.tsx#L86) · [Escape](../../../frontend/src/features/workflowBuilder/NewWorkflowButton.test.tsx#L111) · [đang gửi](../../../frontend/src/features/workflowBuilder/NewWorkflowButton.test.tsx#L125) |
| WB-FE-05 | Đổi tên chỉ gửi `{name}`, tên không đổi không gửi gì, tên trống bị chặn; xóa có xác nhận, `404` vẫn về danh sách, Hủy trả tiêu điểm | [đổi tên](../../../frontend/src/features/workflowBuilder/WorkflowSettings.test.tsx#L36) · [không đổi](../../../frontend/src/features/workflowBuilder/WorkflowSettings.test.tsx#L51) · [trống](../../../frontend/src/features/workflowBuilder/WorkflowSettings.test.tsx#L62) · [xóa](../../../frontend/src/features/workflowBuilder/WorkflowSettings.test.tsx#L76) · [xóa khi đã mất](../../../frontend/src/features/workflowBuilder/WorkflowSettings.test.tsx#L92) · [Hủy](../../../frontend/src/features/workflowBuilder/WorkflowSettings.test.tsx#L110) |
| WB-FE-06 | Hàng bước, trạng thái rỗng, thêm bước chỉ gửi `{type}` (loại không có trường bắt buộc, không có khóa `config`), tìm kiếm có thông báo số lượng; bảng chọn lấy 39 loại từ máy chủ, đọc lỗi thì hiện dòng lỗi có Thử lại mà vẫn liệt kê các loại trong bảng hiển thị | [hàng](../../../frontend/src/features/workflowBuilder/StepPalette.test.tsx#L32) · [rỗng](../../../frontend/src/features/workflowBuilder/StepPalette.test.tsx#L50) · [thêm](../../../frontend/src/features/workflowBuilder/StepPalette.test.tsx#L61) · [tìm kiếm](../../../frontend/src/features/workflowBuilder/StepPalette.test.tsx#L82) |
| WB-FE-07 | Tắt media còn 13 trên 26 loại, tắt product video vẫn đủ 26, chờ capabilities hiện Skeleton, bước media sẵn có không bị ẩn | [media tắt](../../../frontend/src/features/workflowBuilder/StepPalette.test.tsx#L95) · [product video tắt](../../../frontend/src/features/workflowBuilder/StepPalette.test.tsx#L107) · [đang tải](../../../frontend/src/features/workflowBuilder/StepPalette.test.tsx#L118) · [bước sẵn có](../../../frontend/src/features/workflowBuilder/StepPalette.test.tsx#L143) |
| WB-FE-08 | Panel bước chỉ gửi khóa đã đổi, `""` khi xóa trường, không bao giờ có `type`, cài đặt gửi dạng đối tượng | [tên](../../../frontend/src/features/workflowBuilder/StepPanel.test.tsx#L36) · [xóa trường](../../../frontend/src/features/workflowBuilder/StepPanel.test.tsx#L52) · [không đổi](../../../frontend/src/features/workflowBuilder/StepPanel.test.tsx#L63) · [không có type](../../../frontend/src/features/workflowBuilder/StepPanel.test.tsx#L73) · [đối tượng](../../../frontend/src/features/workflowBuilder/StepPanel.test.tsx#L89) |
| WB-FE-09 | JSON sai hoặc mảng (trong mục Nâng cao hoặc khi dùng ô JSON dự phòng) chặn Lưu và giữ văn bản; 50.001 ký tự bị từ chối, 50.000 được nhận | [không phải JSON](../../../frontend/src/features/workflowBuilder/StepPanel.test.tsx#L100) · [mảng](../../../frontend/src/features/workflowBuilder/StepPanel.test.tsx#L115) · [giới hạn](../../../frontend/src/features/workflowBuilder/StepPanel.test.tsx#L125) |
| WB-FE-10 | Chuyển bước hai lần gửi hai `PUT`, nút ở đầu hoặc cuối bị khóa mà vẫn giữ tiêu điểm, sắp xếp bị từ chối thì trả về thứ tự cũ | [chuyển](../../../frontend/src/features/workflowBuilder/StepActions.test.tsx#L34) · [đầu cuối](../../../frontend/src/features/workflowBuilder/StepActions.test.tsx#L52) · [bị từ chối](../../../frontend/src/features/workflowBuilder/StepActions.test.tsx#L71) |
| WB-FE-11 | Xóa bước giữa chuyển tiêu điểm tới nút Sửa của hàng kế, xóa bước duy nhất chuyển tới "Thêm bước", Escape không gửi gì | [bước giữa](../../../frontend/src/features/workflowBuilder/StepActions.test.tsx#L93) · [bước duy nhất](../../../frontend/src/features/workflowBuilder/StepActions.test.tsx#L109) · [Escape](../../../frontend/src/features/workflowBuilder/StepActions.test.tsx#L124) |
| WB-FE-12 | Hàng đợi ghi tuần tự, ghi lỗi thì nhả hàng đợi, ghi thành công làm mới quy trình và danh sách | [tuần tự](../../../frontend/src/features/workflowBuilder/useBuilderSteps.test.tsx#L64) · [nhả hàng đợi](../../../frontend/src/features/workflowBuilder/useBuilderSteps.test.tsx#L97) · [làm mới](../../../frontend/src/features/workflowBuilder/useBuilderSteps.test.tsx#L121) |
| WB-FE-13 | Chế độ hiển thị: Công khai chỉ gửi `{visibility}`, hạn dùng trong quá khứ bị chặn phía client, `422` trên `expiresAt` hiện chữ của máy chủ cạnh ô và trả về lựa chọn đã lưu, xác nhận khi không đổi thì không gửi gì | [công khai](../../../frontend/src/features/workflowBuilder/VisibilitySelect.test.tsx#L24) · [quá khứ](../../../frontend/src/features/workflowBuilder/VisibilitySelect.test.tsx#L37) · [422](../../../frontend/src/features/workflowBuilder/VisibilitySelect.test.tsx#L50) · [không đổi](../../../frontend/src/features/workflowBuilder/VisibilitySelect.test.tsx#L68) |
| WB-FE-14 | Mô hình canvas: vị trí theo thứ tự, ba kiểu cạnh, đếm vấn đề, nhãn nút (tên, loại, nguồn đọc, vấn đề, bước chưa đặt tên) | [builderCanvasModel](../../../frontend/src/features/workflowBuilder/builderCanvasModel.test.ts) |
| WB-FE-15 | Canvas: mặc định theo độ rộng, mã canvas chỉ tải khi bấm Canvas, chọn bước dùng chung hai chiều, đồ thị `500` có Thử lại mà danh sách vẫn thêm được bước, bước đang chọn bị xóa thì tiêu điểm về tiêu đề | [BuilderCanvas](../../../frontend/src/features/workflowBuilder/BuilderCanvas.test.tsx) |
| WB-FE-16 | Chú giải ba kiểu nét, tóm tắt "2 problems in 2 steps" và chữ ẩn theo loại, "No problems" khi hết, Phóng to bị khóa ở giới hạn và Vừa khung dùng thời lượng 0 | [CanvasChrome](../../../frontend/src/features/workflowBuilder/CanvasChrome.test.tsx) |
| WB-FE-17 | Bàn phím: hai lần → tới nút 3, tên nút theo tiếng Việt, Alt+→ gửi một `PUT` và giữ tiêu điểm, Tab rời canvas, `a` và `c` trong ô tên không mở gì, `C` và Delete mở hộp thoại | [CanvasKeyboard](../../../frontend/src/features/workflowBuilder/CanvasKeyboard.test.tsx) |
| WB-FE-18 | Nối bước 1 vào bước 3 gửi `{"inputRef":"{step:1}"}`, nối ngược không gửi gì và có thông báo, kéo A qua B gửi một `PUT` `[B,A,C]`, thả trong nửa khoảng cách không gửi gì | [CanvasEdits](../../../frontend/src/features/workflowBuilder/CanvasEdits.test.tsx) |
| WB-FE-19 | Lịch sử tối đa 50 mục, ghi mới xóa phần Làm lại, Làm lại gửi lại đúng lần ghi, hoàn tác bị từ chối giữ nguyên ngăn xếp; trên trang: hoàn tác đổi tên gửi tên cũ, hoàn tác thêm gửi `DELETE`, hoàn tác đổi thứ tự gửi dãy cũ, `409` mở hộp thoại bước đọc, xóa bước không vào lịch sử | [useBuilderHistory](../../../frontend/src/features/workflowBuilder/useBuilderHistory.test.tsx) |
| WB-FE-20 | Phím tắt: `n` và `d` trong ô nhập không làm gì, `N` trên hàng mở bảng chọn, `?` liệt kê và Escape đóng, Ctrl+S gửi ngay và chặn hộp thoại trình duyệt, `n` ở tiêu đề trang không làm gì, Ctrl+Z và Alt+↑ | [builderShortcuts](../../../frontend/src/features/workflowBuilder/builderShortcuts.test.tsx) |
| WB-FE-21 | Tự lưu (đồng hồ giả): không gửi ở 1499 ms và gửi một lần ở 1500 ms, mười lần đổi gửi một yêu cầu, giá trị sai không gửi, đổi trong lúc đang gửi chờ rồi gửi một lần, rời bảng trong 500 ms vẫn gửi, lưu lỗi dừng tới lần đổi kế và có Thử lại; "Không lưu được" giữ văn bản và xin cảnh báo rời trang | [useAutosave](../../../frontend/src/features/workflowBuilder/useAutosave.test.tsx) |
| WB-FE-22 | Chèn bước: nút sau bước 1 gửi `{"type":"echo","position":2}` và canvas hiện A, Echo, B, C; nút sau bước cuối của ba gửi `position` 4; `A` ở nút 2 gửi `position` 3 | [CanvasInsert](../../../frontend/src/features/workflowBuilder/CanvasInsert.test.tsx) |
| WB-FE-23 | Nhân bản: "Greet (copy)" ở `position` 3 kèm tham chiếu và cài đặt, tên 255 ký tự vẫn 255 và hoàn tác xóa bản sao, `D` trong ô tên không làm gì còn `D` ở hàng nhân bản bước đang chọn | [DuplicateStep](../../../frontend/src/features/workflowBuilder/DuplicateStep.test.tsx) |
| WB-FE-24 | Mức sẵn sàng: lỗi có "Đi tới bước" chọn bước, hết lỗi thì đọc "Ready to run", lỗi cả quy trình có "Add step", đọc lại một lần sau mỗi lần ghi, đọc lỗi có Thử lại và khóa Xuất bản, đang tải là vùng bận | [ReadinessChecklist](../../../frontend/src/features/workflowBuilder/ReadinessChecklist.test.tsx) |
| WB-FE-25 | Bảng chọn: `translate` và `tts` hiện nhưng `aria-disabled` và Enter không gửi gì, chưa có câu trả lời thì không khóa loại nào, tắt media vẫn liệt kê `translate` đã khóa | [PaletteAvailability](../../../frontend/src/features/workflowBuilder/PaletteAvailability.test.tsx) |
| WB-FE-26 | Xuất bản: chỉ gửi `{"status":"published"}`, chưa sẵn sàng thì khóa kèm số lỗi, dòng chi phí 12 tín dụng và không có khi không có chi phí, Hủy xuất bản gửi `{"status":"draft"}`, ấn đúp gửi một yêu cầu | [PublishDialog](../../../frontend/src/features/workflowBuilder/PublishDialog.test.tsx) |
| WB-FE-28 | Lịch sử qua bước tạo lại: sửa bản sao rồi hoàn tác, làm lại nhân bản và làm lại sửa gửi tới mã mới; hoàn tác xóa sau chuỗi thêm, hoàn tác, làm lại, sửa, xóa vẫn đưa sửa cũ tới mã mới; làm lại xóa sau hoàn tác xóa | [HistoryChains](../../../frontend/src/features/workflowBuilder/HistoryChains.test.tsx) |
| WB-FE-27 | Vùng bất đồng bộ: mức sẵn sàng đang tải là vùng bận có Skeleton và chữ ẩn, so sánh bản nháp lỗi hiện khối lỗi có Thử lại và không có chữ "Members run version" | [AsyncStates](../../../frontend/src/features/workflowBuilder/AsyncStates.test.tsx) |
| WB-FE-29 | Lưu phiên bản: gửi `{"changelog":"added voice"}`, báo "Saved as version 3" hoặc "No changes since version 3", ô nhập dừng ở 200 ký tự kèm số đếm, sửa bước chờ gửi trước khi `POST` phiên bản và sửa bị từ chối thì không gửi `POST` | [SaveVersionDialog](../../../frontend/src/features/workflowBuilder/SaveVersionDialog.test.tsx) |
| WB-FE-30 | Xuất bản phiên bản mới: có con trỏ và bản nháp khác thì có hai lựa chọn (nêu phiên bản 2), lưu rồi chuyển con trỏ rồi xuất bản theo thứ tự, chuyển lỗi thì báo "Version 3 is saved but not published" và Thử lại chỉ gửi bước chuyển, chuyển xong mà đổi trạng thái lỗi thì Thử lại chỉ gửi bước đổi trạng thái, bấm đúp chỉ lưu một phiên bản, lưu trùng thì chuyển tới mã phiên bản được trả về; với workflow đã xuất bản và bản nháp khác con trỏ thì có "Save current draft and publish it" cạnh Unpublish (lưu rồi chuyển con trỏ, không đổi trạng thái; chuyển lỗi thì thành viên vẫn chạy phiên bản cũ và Thử lại chỉ gửi bước chuyển) | [PublishVersionFlow](../../../frontend/src/features/workflowBuilder/PublishVersionFlow.test.tsx) |
| WB-FE-31 | Luật tham số phía client giống `ParamContract`: khóa lạ (chỉ schema đóng), thứ tự REQUIRED, WRONG_TYPE, NOT_IN_LIST, OUT_OF_RANGE, TOO_LONG (theo code point), TOO_MANY; `30.0` được nhận là số nguyên; chuỗi rỗng ở lựa chọn hoặc số tùy chọn coi như vắng; đọc dòng từ chối `<path>: <CODE> <chi tiết>` | [paramRules](../../../frontend/src/features/workflowBuilder/paramRules.test.ts) |
| WB-FE-32 | Biểu mẫu sinh từ schema: nhãn, bắt buộc, lỗi dịch tại ô, số gõ "0,7", chuỗi dài có bộ đếm, danh sách và bản đồ thêm/xóa dòng, JSON, giá trị ngoài danh sách đánh dấu "no longer offered"; chỉ phát `{ok, value}` | [ParamForm](../../../frontend/src/features/workflowBuilder/ParamForm.test.tsx) |
| WB-FE-33 | "Other settings": khóa đã lưu mà schema không khai báo được giữ khi lưu; schema đóng thì báo không nhận và chặn tới khi xóa; `outputInputs`, `model`, `tier` không hiện | [OtherSettings](../../../frontend/src/features/workflowBuilder/OtherSettings.test.tsx) |
| WB-FE-34 | Hộp thoại "Add step: ...": chỉ hiện trường bắt buộc, chặn khi thiếu và đưa tiêu điểm tới ô lỗi, từ chối của máy chủ hiện ngay dưới ô, bấm đúp không gửi hai lần | [AddStepDialog](../../../frontend/src/features/workflowBuilder/AddStepDialog.test.tsx) |
| WB-FE-35 | Bảng bước dùng biểu mẫu: không có JSON ngoài mục Nâng cao, tự lưu một yêu cầu khi hợp lệ và không gửi khi sai, giữ khóa cũ và `outputInputs`, sửa JSON trong Nâng cao cập nhật biểu mẫu, loại không khai báo hoặc đọc lỗi thì quay về ô JSON kèm thông báo | [StepPanel](../../../frontend/src/features/workflowBuilder/StepPanel.test.tsx) |
| WB-FE-36 | Từ chối `steps[i].config` của máy chủ được dịch sang ngôn ngữ giao diện, không hiện dòng tiếng Anh; dòng không đọc được giữ câu chung kèm dòng gốc | [builderErrors](../../../frontend/src/features/workflowBuilder/builderErrors.test.ts) |
| WB-FE-37 | Danh mục 39 loại khớp ảnh chụp hợp đồng, 11 thao tác video đọc tệp bị ẩn, nhãn đủ hai ngôn ngữ; `getStepTypes` qua client sinh ra | [stepCatalog](../../../frontend/src/features/workflowBuilder/stepCatalog.test.ts) · [builderApi](../../../frontend/src/features/workflowBuilder/builderApi.test.ts) |
| WB-FE-38 | Trên trang: chọn `connector.call` mở hộp thoại, điền connector và URL gửi đúng một yêu cầu thêm kèm `config`, rồi đổi method trong biểu mẫu gửi đúng một yêu cầu sửa mà không chạm ô JSON; Hủy trở về bảng chọn và không gửi gì | [WorkflowBuilderPage](../../../frontend/src/features/workflowBuilder/WorkflowBuilderPage.test.tsx) |
| WB-IT-01 | Backend: chèn ở `position` 2 dời các bước sau, `position` ngoài danh sách trả `400` tiếng Anh và tiếng Việt, tám lần chèn đồng thời ở vị trí 1 để thứ tự 1 đến 8 không hở; đọc mức sẵn sàng theo vai trò | [WorkflowStepInsertIT](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/WorkflowStepInsertIT.java) · [WorkflowReadinessIT](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/WorkflowReadinessIT.java) · **chạy trong CI** |
| WB-E2E-01 | Tạo quy trình, thêm hai bước `echo`, đổi thứ tự, chạy từ trang chi tiết đến khi xong | **Chưa tự động hóa.** Kiểm tra thủ công trên trình duyệt. |
