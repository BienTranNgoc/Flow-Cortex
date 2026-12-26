# Trình soạn quy trình

**Trạng thái: đang triển khai theo lát.** Soạn theo danh sách, canvas (chọn, sắp xếp, nối bước bằng chuột hoặc bàn phím), chèn bước tại một vị trí (backend nhận `position`), nút "Chèn bước tại đây" trên canvas, kiểm tra sẵn sàng, nút Xuất bản và Hủy xuất bản, hoàn tác (cả xóa bước), nhân bản bước, phím tắt, tự lưu, biểu mẫu tham số theo lược đồ, tham chiếu cổng tệp, ghim model/tier, ước tính giá và tín dụng từng bước đã có mã và test ở `frontend/src/features/workflowBuilder` và `backend/modules/workflow`. Tham chiếu bằng `@` và tích hợp đầy đủ lưu/xuất bản phiên bản gắn vào hook nhóm member-ui vẫn còn phần dự kiến như ghi chú ở từng UC.

Kiểm thử hành vi hiện có gồm [nối bước trên canvas](../../../frontend/src/features/workflowBuilder/CanvasEdits.test.tsx#L44), [xuất bản khi sẵn sàng](../../../frontend/src/features/workflowBuilder/PublishDialog.test.tsx#L26), [khóa xuất bản khi còn lỗi](../../../frontend/src/features/workflowBuilder/PublishDialog.test.tsx#L44) và [hủy xuất bản](../../../frontend/src/features/workflowBuilder/PublishDialog.test.tsx#L84).

## UC-WB-01 — Soạn quy trình theo danh sách bước

- **Tác nhân** — Chủ sở hữu quy trình. Thành viên khác và quản trị viên không sở hữu quy trình chỉ thấy thông báo, không có điều khiển ghi.
- **Điều kiện trước** — Thành viên đã đăng nhập. Trang soạn chỉ hiện điều khiển khi phản hồi `getWorkflow` có `owned` bằng `true`. Cờ `owned` do backend tính, nên một quy trình công khai do chính thành viên sở hữu vẫn sửa được, còn quy trình riêng tư của người khác thì không.
- **Luồng chính** — Thành viên bấm "Quy trình mới" ở trang `/workflows`, nhập tên (mặc định `Untitled workflow`) và vào `/workflows/:id/edit`. Tại đây thành viên thêm bước từ bảng chọn, sửa tên, tham chiếu đầu vào và cài đặt JSON của từng bước, đổi thứ tự bằng nút Chuyển lên hoặc Chuyển xuống, xóa bước, đổi tên hoặc xóa quy trình. Sau đó thành viên mở trang chi tiết để chạy quy trình.
- **Luồng thay thế** — Tên trống bị chặn ngay trên máy khách và không gửi yêu cầu. Máy chủ từ chối tên dài hơn 255 ký tự bằng `400` ở khóa `name`, hộp thoại giữ nguyên chữ đã nhập. Cài đặt không phải JSON, không phải đối tượng hoặc dài hơn 50.000 ký tự làm nút Lưu bị khóa và giữ nguyên văn bản. Khi sắp xếp lại bị từ chối, danh sách trở về thứ tự cũ. Xóa quy trình đã bị xóa ở nơi khác (`404`) vẫn đưa về danh sách.
- **Ngoại lệ** — `404` hiện "không tồn tại hoặc đã bị xóa" kèm liên kết về danh sách; `owned = false` hiện "chỉ chủ sở hữu được sửa" kèm liên kết về trang chi tiết và không gửi yêu cầu ghi nào; lỗi `500` hiện khối lỗi có nút Thử lại.
- **Kết quả** — Quy trình có danh sách bước đúng thứ tự, sẵn sàng để chạy từ trang chi tiết.
- **Kiểm thử** — [WB-FE-01](testing.md#wb-fe-01) đến [WB-FE-13](testing.md#wb-fe-13) · [WB-E2E-01](testing.md#wb-e2e-01)

### Quy tắc chủ sở hữu

- Nút "Sửa quy trình" trên trang chi tiết chỉ hiện khi `workflow.owned` đúng. Thành phần `EditWorkflowLink` đã có, nhưng khe cắm ở trang chi tiết (`detailSlots`) chưa có trên nhánh nền, nên chưa nối vào `WorkflowDetailPage`.
- Trang soạn tải quy trình bằng `getWorkflow` và chỉ cho sửa khi `owned` đúng. Phản hồi `404` hiện "không tồn tại hoặc đã bị xóa" kèm liên kết về danh sách. Phản hồi `owned` sai hiện "chỉ chủ sở hữu được sửa" kèm liên kết về trang chi tiết và không gửi yêu cầu ghi nào.
- Mọi yêu cầu ghi của một quy trình đi qua một hàng đợi tuần tự, vì máy chủ cũng ghi tuần tự theo từng quy trình.
- Bảng chọn ẩn 24 loại bước chạy trên media worker cùng `document.read` và bốn bước xuất tệp khi `/capabilities` báo `mediaEnabled` sai (còn 26 trên 55 loại), vì lượt chạy chúng bị từ chối từ đầu. Bước đã có trong quy trình không bị ẩn. Cờ `productVideoEnabled` không ẩn loại bước nào.

## UC-WB-02 — Soạn quy trình trên canvas

- **Tác nhân** — Chủ sở hữu quy trình, như UC-WB-01.
- **Điều kiện trước** — Đang ở trang `/workflows/:id/edit` và `owned` đúng. Công tắc "Danh sách" và "Canvas" (`aria-pressed`) dùng chung một trạng thái quy trình. Từ 768 px mặc định là Canvas và danh sách thu gọn thành một dòng tóm tắt; dưới 768 px mặc định là Danh sách. Mã `@xyflow/react` chỉ được tải khi Canvas hiện lần đầu.
- **Luồng chính** — Canvas vẽ mỗi bước thành một nút theo thứ tự từ trái sang phải và mỗi cạnh của `getWorkflowGraph` thành một đường: bước kế tiếp là nét liền, "đọc" là nét đứt có nhãn, "đầu ra" là nét chấm có nhãn, kèm chú giải bên dưới. Chủ sở hữu bấm một nút để mở cùng bảng bước với danh sách, kéo nút sang phải hoặc trái của nút bên cạnh để đổi thứ tự (một `PUT` khi thả, không gửi gì nếu thả trong nửa khoảng cách), kéo từ chốt ra của một bước tới chốt vào của bước đứng sau, hoặc chọn "Đọc từ" ở bảng bước, để ghi `inputRef` dạng `{step:N}`. Mỗi lần ghi thành công đồ thị được tải lại.
- **Luồng thay thế** — Nối ngược (nguồn không đứng trước đích) bị chặn trên máy khách, không gửi yêu cầu và thông báo "Một bước chỉ đọc được kết quả của bước đứng trước nó" trong vùng trạng thái. Bước đang chọn bị xóa ở nơi khác thì bỏ chọn và đưa tiêu điểm về tiêu đề canvas.
- **Ngoại lệ** — Máy chủ từ chối tham chiếu (`422`) thì cạnh không được vẽ và dòng từ chối hiện phía trên canvas; sắp xếp bị từ chối thì nút trở về chỗ cũ (hoặc nhảy về ngay khi bật giảm chuyển động); đọc đồ thị lỗi `500` hiện khối lỗi có "Thử lại" trong khi danh sách và bảng bước vẫn dùng được.
- **Vấn đề trong đồ thị** — Nút có vấn đề mang huy hiệu (biểu tượng, số lượng và chữ ẩn cho từng loại `MALFORMED`, `UNKNOWN_STEP`, `AMBIGUOUS_NAME`, `NOT_EARLIER`). Dòng tóm tắt "N vấn đề ở M bước" có liên kết tới nút đầu tiên; khi hết vấn đề dòng này trống và vùng trạng thái ẩn đọc "Không có vấn đề".
- **Tên nút** — Mỗi nút là nút bấm có `aria-label` dựng theo ngôn ngữ hiện tại, ví dụ "Step 2 of 5: Greet, Translate, remote, reads from step 1, 1 problem: …" hoặc "Bước 2 trên 5: …". Bước chưa đặt tên dùng nhãn loại bước. Cạnh và biểu tượng trang trí là `aria-hidden`.
- **Thu phóng** — Phóng to, Thu nhỏ và Vừa khung có tên truy cập; Phóng to và Thu nhỏ dùng `aria-disabled` ở giới hạn. Khi người dùng bật giảm chuyển động, mọi thay đổi khung nhìn có thời lượng 0.
- **Kết quả** — Quy trình có thứ tự và các tham chiếu đúng, nhìn thấy được trên canvas mà không phải đọc JSON.
- **Kiểm thử** — [WB-FE-14](testing.md#wb-fe-14) đến [WB-FE-18](testing.md#wb-fe-18) · [WB-FE-22](testing.md#wb-fe-22) · [WB-FE-42](testing.md#wb-fe-42) · [WB-IT-01](testing.md#wb-it-01)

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

- **Tác nhân** — Chủ sở hữu quy trình.
- **Điều kiện trước** — Đang mở quy trình thuộc quyền sở hữu trên trang `/workflows/:id/edit`.
- **Luồng chính** — Thực hiện hoàn tác/làm lại (tối đa 50 thao tác trong bộ nhớ), nhân bản bước, điều khiển bằng phím tắt vùng soạn và tự lưu bảng bước sau 1500 ms debounce.
- **Luồng thay thế** — Phím `Ctrl/Cmd+S`, rời ô hoặc chuyển bước gửi ngay thay đổi đang chờ; đóng/tải lại trang khi còn thay đổi chưa lưu bật cảnh báo của trình duyệt.
- **Ngoại lệ** — Hoàn tác bị máy chủ từ chối thì giữ nguyên ngăn xếp lịch sử (`409` vì bước khác đang đọc mở hộp thoại danh sách bước đọc); JSON sai hoặc trường lỗi không bao giờ được tự lưu; lưu lỗi tạm dừng tự lưu tới lần đổi kế tiếp hoặc khi bấm Thử lại.
- **Kết quả** — Chủ sở hữu thao tác nhanh, hạn chế mất dữ liệu và khôi phục được thao tác nhầm trong phiên.
- **Kiểm thử** — [WB-FE-19](testing.md#wb-fe-19) · [WB-FE-20](testing.md#wb-fe-20) · [WB-FE-21](testing.md#wb-fe-21) · [WB-FE-23](testing.md#wb-fe-23) · [WB-FE-28](testing.md#wb-fe-28)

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

- **Tác nhân** — Chủ sở hữu quy trình.
- **Điều kiện trước** — Chủ sở hữu đang mở trang soạn quy trình.
- **Luồng chính** — Trang gọi `GET /api/v1/workflows/{id}/readiness` để hiển thị danh sách việc cần sửa hoặc `"Ready to run"`. Khi `ready` đúng, chủ sở hữu mở hộp thoại Xuất bản (xem chế độ hiển thị, phiên bản phục vụ và ước tính chi phí), xác nhận để flush các thay đổi đang chờ rồi gửi `PATCH {"status":"published"}`. Quy trình đã xuất bản có nút "Hủy xuất bản" gửi `{"status":"draft"}`.
- **Luồng thay thế** — Lỗi thuộc bước có nút "Đi tới bước"; lỗi cả quy trình có nút "Thêm bước"; loại trong `unavailableTypes` hiện `aria-disabled` trong bảng chọn.
- **Ngoại lệ** — `401` chưa đăng nhập, `403` không sở hữu, `404` không thấy quy trình; `ready` sai hoặc đọc readiness lỗi làm khóa nút Xuất bản (`aria-disabled`); lưu thay đổi đang chờ thất bại thì chặn xuất bản; `position` không phải số nguyên JSON (`1.5`, `"2"`, `2.0`) trả `400`.
- **Kết quả** — Chỉ quy trình hợp lệ mới được xuất bản; mỗi lần ghi thành công làm mới trạng thái sẵn sàng một lần.
- **Kiểm thử** — [WB-FE-24](testing.md#wb-fe-24) · [WB-FE-25](testing.md#wb-fe-25) · [WB-FE-26](testing.md#wb-fe-26) · [WB-FE-27](testing.md#wb-fe-27) · [WB-FE-29](testing.md#wb-fe-29) · [WB-FE-30](testing.md#wb-fe-30) · [WB-IT-01](testing.md#wb-it-01)

### Đọc mức sẵn sàng

- `GET /api/v1/workflows/{id}/readiness` (`getWorkflowReadiness`) chỉ dành cho chủ sở hữu: `403` cho người xem được nhưng không sở hữu, `404` cho người không thấy hoặc mã không có, `401` khi chưa đăng nhập. Máy chủ đọc bản nháp đang sống, không đọc phiên bản đã lưu.
- Phản hồi có `ready`, `faults` và `unavailableTypes`. Mỗi lỗi có `stepOrder` (0 cho cả quy trình, khi đó `stepId` rỗng), `stepId`, `kind` và `message` theo ngôn ngữ của người gọi. `INCOMPLETE` là lỗi mà lúc bắt đầu chạy cũng sẽ báo, ví dụ quy trình không có bước; `UNAVAILABLE` là bước mà loại của nó (hoặc loại con của `iterate`) không chạy được trên máy chủ lúc này. `ready` đúng khi `faults` rỗng. `unavailableTypes` liệt kê các loại bước máy chủ chưa chạy được, kể cả khi chưa có bước nào dùng chúng.
- Đọc mức sẵn sàng không ghi gì và không tính phí.

### Trên trang soạn

- Khối "Sẵn sàng chạy chưa?" dưới dòng trạng thái hiện "Ready to run" hoặc "N việc cần sửa" kèm một dòng cho mỗi lỗi ("Bước 2 Greet: ..." hoặc "Quy trình: ..."). Nút "Đi tới bước" chọn bước đó; lỗi cho cả quy trình có nút "Thêm bước". Đọc lại đúng một lần sau mỗi lần ghi thành công, không thăm dò theo giờ; số lỗi đổi thì vùng `polite` thông báo.
- Đang tải hiện vùng bận có Skeleton và chữ ẩn "Đang kiểm tra quy trình có chạy được không". Đọc lỗi hiện khối lỗi có "Thử lại".
- Bảng chọn loại bước vẫn liệt kê loại nằm trong `unavailableTypes` nhưng đặt `aria-disabled` và chữ "Không có trên máy chủ lúc này"; chọn nó không gửi gì. Khác với việc ẩn 24 loại media khi `mediaEnabled` sai. Chưa có câu trả lời mức sẵn sàng thì chưa khóa loại nào.
- Nút "Xuất bản" chỉ dùng được khi `ready` đúng; không thì `aria-disabled` kèm mô tả "N việc cần sửa trước" hoặc "Chưa rõ trạng thái sẵn sàng" khi đọc lỗi. Cạnh lý do có nút "Xem việc cần sửa" đưa tiêu điểm tới khối kiểm tra sẵn sàng. Hộp thoại ghi chế độ hiển thị bằng chữ (Riêng tư, Không công khai, Công khai), phiên bản thành viên sẽ chạy ("phiên bản N" khi quy trình có `servedVersion`, không thì "bản nháp đúng như hiện tại") và dòng chi phí mỗi lần chạy lấy từ cùng ước tính với tổng ở trang soạn (`GET /api/v1/workflows/{id}/estimate`, xem UC-WB-06; đang đọc hoặc đọc lỗi thì dùng tạm `estimatedCredits`, tắt tín dụng thì không hiện); xác nhận gửi một `PATCH` chỉ có `{"status":"published"}`. Ấn đúp chỉ gửi một yêu cầu. Quy trình đã xuất bản có nút "Hủy xuất bản" (có xác nhận) gửi `{"status":"draft"}`.
- Trước khi xuất bản, thay đổi đang chờ trong bảng bước được gửi và phải được máy chủ trả lời xong; yêu cầu xuất bản đi qua cùng hàng đợi ghi tuần tự nên không vượt trước ghi nào đang chờ. Nếu lần lưu đó bị từ chối hoặc lỗi, hộp thoại báo "Chưa lưu được chỉnh sửa mới nhất nên chưa xuất bản" và không gửi yêu cầu xuất bản.
- `position` của yêu cầu thêm bước chỉ nhận số nguyên JSON: `1.5`, `"2"` và `2.0` bị `400` ở khóa `position` thay vì bị làm tròn. Chèn một bước trước bước media đầu tiên khiến bước media sau đó không còn đứng sau bước media nào, nên bị `400` ở khóa `steps[1].type` và danh sách giữ nguyên.
- Chưa có: lưu phiên bản, "Xuất bản phiên bản N như đã lưu" và "Lưu bản nháp rồi xuất bản"; chúng chờ hook `useSaveVersion` của nhóm member-ui.

## UC-WB-05 — Cài đặt bước bằng biểu mẫu và tham chiếu tệp

- **Tác nhân** — Chủ sở hữu quy trình.
- **Điều kiện trước** — Trình soạn đã tải quy trình và gọi `GET /api/v1/step-types`.
- **Luồng chính** — Chọn loại có trường bắt buộc hoặc khe đầu vào tệp mở hộp thoại "Add step: <loại>"; trong bảng bước, cấu hình hiển thị bằng biểu mẫu sinh từ schema song song với khối "Tệp từ các bước trước" (khi có `files.inputs`) và mục JSON "Advanced" đóng sẵn.
- **Luồng thay thế** — Loại không có trường bắt buộc lẫn khe tệp thêm ngay không gửi `config`; khóa lạ ở schema mở được giữ trong "Other settings"; loại không khai báo schema hoặc khi lỗi đọc `step-types` rơi về ô JSON dự phòng kèm thông báo.
- **Ngoại lệ** — Thiếu nguồn tệp phù hợp khóa nút xác nhận kèm mô tả; vi phạm luật tham số phía client bị chặn tại ô và không gửi; lỗi `steps[i].config` và `outputInputs` từ máy chủ được dịch sang ngôn ngữ giao diện và gắn vào đúng ô/dòng.
- **Kết quả** — Chủ sở hữu cấu hình tham số và nối tệp giữa các bước mà không phải viết tay JSON.
- **Kiểm thử** — [WB-FE-31](testing.md#wb-fe-31) đến [WB-FE-44](testing.md#wb-fe-44) · [WB-FE-47](testing.md#wb-fe-47)

- **Nguồn danh sách loại** — Trình soạn đọc `GET /api/v1/step-types` (`getStepTypes`) một lần mỗi lần tải trang; bảng chọn liệt kê 55 loại khi `mediaEnabled` bật (gồm `llm.text`, `image.gen` và 11 thao tác video đọc tệp: `caption_burn`, `clean_overlay`, `concat_video`, `contact_sheet`, `derive`, `detect_shots`, `flip`, `grade_match`, `inspect`, `reframe`, `still`) và 15 trên 39 loại khi `mediaEnabled` tắt (ẩn 24 loại chạy trên media worker). Đọc lỗi thì bảng chọn hiện dòng lỗi có "Thử lại" và vẫn liệt kê các loại trong bảng hiển thị.
- **Thêm bước có trường bắt buộc hoặc đầu vào tệp** — Chọn loại có trường bắt buộc (trừ `outputInputs`) hoặc có khe đầu vào tệp (`files.inputs`) mở hộp thoại "Add step: <loại>" chỉ gồm các trường bắt buộc và khối "Tệp từ các bước trước" (khi có khe tệp). Nếu một khe bắt buộc không có nguồn phù hợp ở các bước trước, nút xác nhận bị khóa kèm mô tả chỉ loại bước cần thêm trước. Thiếu trường hoặc khe bắt buộc thì chặn, báo lỗi và đưa tiêu điểm tới ô đầu tiên bị lỗi. Máy chủ từ chối thì hộp thoại giữ nguyên chữ đã nhập, hiện lý do của chính bước mới dưới ô tương ứng, còn từ chối thuộc bước khác hiện phía trên biểu mẫu kèm số bước và tên trường. Loại không có trường bắt buộc lẫn khe tệp thêm ngay, không gửi khóa `config`.
- **Biểu mẫu và tham chiếu tệp trong bảng bước** — Cài đặt hiện thành các ô sinh từ schema (chữ, số, bật tắt, lựa chọn, danh sách, bản đồ, JSON). Mặc định chỉ để hiển thị, không ghi vào bước. Luật kiểm tra phía client giống máy chủ (xem [Lược đồ tham số của bước workflow](../workflow-step-params/README.md), mục «Kiểm tra tham số khi lưu bước»); giá trị sai (bao gồm phần tử không phải đối tượng trong danh sách đối tượng và khóa rỗng trong bản đồ) báo lỗi tại chỗ và không bao giờ được gửi. Khóa đã lưu mà schema không khai báo nằm ở "Other settings" và được giữ khi lưu. Với loại có `files.inputs`, khối "Tệp từ các bước trước" nằm song song với biểu mẫu để chọn nguồn tệp theo từng khe (tự chọn sẵn khi chỉ có một nguồn phù hợp, cho phép "Tệp tải lên khi chạy" ở khe `runUpload`, thêm/xóa dòng đánh số liền mạch từ 1, giữ tham chiếu cũ/lạ ở chế độ chỉ đọc và xóa khóa `outputInputs` khi danh sách rỗng). Sau khi chèn, xóa hoặc đổi thứ tự bước, quy trình được tải lại để số bước hiển thị luôn khớp với máy chủ.
- **JSON dự phòng** — Ô JSON chỉ còn trong mục "Advanced" (đóng sẵn). Với loại máy chủ không khai báo schema, hoặc khi không đọc được danh sách loại, ô JSON là giao diện chính kèm thông báo.
- **Lỗi từ chối của máy chủ** — Dòng `steps[i].config` dạng `<path>: <CODE> <chi tiết>` và các câu từ chối `outputInputs` (đọc bước sau, trùng khóa, tệp không khai báo, cần tệp từ bước trước, bước inline đọc `outputInputs`) được dịch sang ngôn ngữ giao diện và gắn vào đúng ô/dòng (hoặc phía trên khối khi không khớp dòng nào), không để lộ câu tiếng Anh gốc của máy chủ; dòng tham số không đọc được giữ câu chung kèm dòng gốc.

## UC-WB-06 — Ghim model và giá ước tính

- **Tác nhân** — Chủ sở hữu quy trình.
- **Điều kiện trước** — Đang mở bảng bước của loại có `pin.models` không rỗng hoặc xem trang soạn khi tín dụng bật.
- **Luồng chính** — Chọn chế độ ghim (Mặc định, Theo hạng `tier` hoặc Model cụ thể `model` cho `llm.text`; bắt buộc model cho `image.gen`), tự lưu một `PATCH` chỉ mang tối đa một khóa ghim. Trang đọc `GET /api/v1/workflows/{id}/estimate` sau mỗi lần ghi thành công để hiển thị giá từng bước và tổng mỗi lượt chạy.
- **Luồng thay thế** — Model hoặc hạng đã lưu nhưng bị tắt vẫn hiển thị kèm "(đã tắt)" và được giữ khi sửa khóa khác; ghim thừa trên loại không hỗ trợ có nút "Gỡ bỏ"; bước chưa định được giá hiện `"Chưa có giá ước tính"` thay vì `0`.
- **Ngoại lệ** — `503` (tắt tín dụng) ẩn mọi dòng giá mà không báo lỗi; lỗi đọc khác hiển thị dấu `"–"` và không chặn thao tác soạn.
- **Kết quả** — Chủ sở hữu chọn model/tier hợp lệ và biết chi phí ước tính thống nhất với lớp chặn lúc bắt đầu chạy.
- **Kiểm thử** — [WB-FE-45](testing.md#wb-fe-45) · [WB-FE-46](testing.md#wb-fe-46) · [WB-FE-47](testing.md#wb-fe-47) · [WB-IT-02](testing.md#wb-it-02)

- **Điều khiển ghim** — Bảng bước hiện điều khiển "Chọn model" khi `pin.models` của loại bước không rỗng: `llm.text` có ba lựa chọn Mặc định (không khóa `model`/`tier`), Theo hạng (danh sách `pin.tiers`) và Model cụ thể (danh sách `pin.models`); `image.gen` (`pin.required`) chỉ có danh sách model bắt buộc, không có Mặc định. Loại không có tùy chọn ghim thì không có điều khiển. Mỗi lần đổi ghim ghi một cấu hình có tối đa một trong `model`/`tier` (chọn hạng xóa `model`, chọn model xóa `tier`, Mặc định xóa cả hai), giữ nguyên các khóa khác, và đi qua tự lưu nên chỉ gửi một `PATCH`. Model hoặc hạng đã lưu mà danh mục không còn cung cấp vẫn hiện kèm "(đã tắt)" và được giữ khi lưu các thay đổi khác. Loại không dùng ghim mà cấu hình còn `model`/`tier` thì bảng bước báo "Model đã ghim không được dùng cho loại bước này" kèm nút "Gỡ bỏ" (một `PATCH` bỏ cả hai khóa).
- **Giá từng bước và tổng** — Số liệu lấy từ `GET /api/v1/workflows/{id}/estimate`: `totalCredits`, `complete` (bắt buộc) và `steps[].credits` (`null` khi bước chưa định được giá, ví dụ model ghim chưa có giá hoặc loại không có giá mỗi lượt). Máy chủ tính theo đúng luật của bước kiểm tra tín dụng lúc bắt đầu chạy (một bộ định giá chung): `llm.text` theo model mà `model`/`tier` (hoặc mặc định) phân giải ra với số token ước tính cấu hình sẵn, `image.gen` theo model đã ghim, `iterate` bằng bước con nhân `maxItems`, loại khác theo giá mỗi lượt của loại. Khi `complete` đúng, `totalCredits` bằng số tiền bước kiểm tra lúc chạy đòi hỏi và bằng `estimatedCredits` của quy trình; khi sai, `totalCredits` là tổng các bước đã có giá. Bảng bước hiện "Khoảng N tín dụng mỗi lượt" (thêm ghi chú tính theo token thực tế với `llm.text`) hoặc "Chưa có giá ước tính", không bao giờ hiện 0 cho bước chưa có giá; cạnh khối sẵn sàng hiện "Ước tính mỗi lượt chạy: khoảng N tín dụng" hoặc, khi chưa đủ giá, "ít nhất N tín dụng + k bước chưa rõ giá". Vùng `aria-live="polite"` đọc lại khi số đổi. Ước tính được đọc lại sau mỗi lần ghi thành công (khóa `['workflows', id, 'estimate']`, không thăm dò) nên đổi ghim cập nhật giá không cần tải lại trang; tổng ẩn khi quy trình không có bước. `503` (tắt tín dụng) thì không hiện chữ giá nào và không báo lỗi; đọc lỗi khác thì dòng giá của bước là dấu "–" và không chặn thao tác nào.

## UC-WB-07 — Tín dụng từng bước trên trang chạy

- **Tác nhân** — Thành viên xem trang tiến độ/kết quả lượt chạy.
- **Điều kiện trước** — Lượt chạy tồn tại thuộc quyền xem của người gọi.
- **Luồng chính** — Mọi phản hồi trả về lượt chạy mang `chargedCredits` và `estimatedCredits` trên từng bước qua `RunStepCredits` và `RunResponse.from`. Trang chạy hiển thị `"Đã tính N / ước tính M Credit"` (tiếng Anh `"Charged N / estimate M credits"`) và tự làm mới theo chu kỳ đọc lại của trang.
- **Luồng thay thế** — Khi `estimatedCredits` là `null`, hiển thị `"Đã tính N Credit · chưa có ước tính"`; bước `iterate` cộng cả khoản của bước con; bước chưa ghi sổ trả `0`.
- **Ngoại lệ** — Khi tắt tín dụng, cả hai trường là `null` và giao diện không hiện dòng tín dụng nào; bước chưa định được giá vẫn trả `200 OK` với `estimatedCredits: null`.
- **Kết quả** — Thành viên đối chiếu trực tiếp chi phí thực trừ với chi phí ước tính trên từng bước của lượt chạy.
- **Kiểm thử** — [WB-FE-48](testing.md#wb-fe-48) · [WB-IT-03](testing.md#wb-it-03)

- **Hai số mỗi bước** — Mọi phản hồi trả về một lượt chạy (`GET /api/v1/runs/{id}`, dừng, thử lại, đặt lại bước, thực hiện bước, sửa và duyệt, bắt đầu chạy, chạy ngay theo lịch, các endpoint ad-video) đều có thêm hai số cho mỗi bước ở cấp trên cùng: `chargedCredits` và `estimatedCredits` (số nguyên, cho phép `null`). `chargedCredits` là tổng ghi nợ trừ hoàn trả của bước trong sổ tín dụng qua mọi lần thử; bước `iterate` cộng cả khoản của các bước con; bước chưa có dòng sổ nào là `0`. Khi mọi dòng sổ của lượt chạy đều gắn với một bước, tổng `chargedCredits` các bước bằng `chargedCredits` của lượt chạy. `estimatedCredits` là giá của bước theo cấu hình đã lưu cùng lượt chạy (không phải cấu hình hiện tại của quy trình), tính bằng cùng bộ định giá với ước tính của quy trình và bước kiểm tra lúc bắt đầu chạy, theo giá hiện hành; bước không định được giá (ví dụ model ghim chưa có giá) thì `null` và phản hồi vẫn `200`. Tắt tín dụng thì cả hai là `null`.
- **Cách đọc** — Cổng `RunStepCredits` (module workflow) gọi `CreditAccounts.chargedForRunSteps(runId)` (một truy vấn nhóm theo `run_step_id`) và đọc các dòng bước của lượt chạy một lần để định giá; `RunResponse.from` ghép hai số vào từng bước.

## Sơ đồ use case

![Use case trình soạn quy trình](diagrams/images/use-case.svg)

Các thao tác của chủ sở hữu nằm trong ranh giới tính năng. [Nguồn PlantUML](diagrams/source/use-case.puml)

## Sơ đồ hoạt động

![Activity trình soạn quy trình](diagrams/images/activity.svg)

Vòng lặp soạn bước (biểu mẫu, cổng tệp, ghim, tự lưu tuần tự), kiểm tra sẵn sàng và xuất bản. [Nguồn PlantUML](diagrams/source/activity.puml)

## Sơ đồ tuần tự

![Sequence tải trình soạn, tự lưu bước và xuất bản quy trình](diagrams/images/sequence.svg)

Tương tác giữa trình soạn, backend, bộ kiểm tra sẵn sàng và bộ ước tính giá. [Nguồn PlantUML](diagrams/source/sequence.puml)

## Sơ đồ lớp miền

![Các lớp miền của quy trình và bước](diagrams/images/domain-class.svg)

Sơ đồ mô tả thực thể lõi `Workflow`, danh sách bước `WorkflowStep` và ba enum trạng thái `WorkflowStatus`, `WorkflowVisibility`, `WorkflowModerationStatus`. [Nguồn PlantUML](diagrams/source/domain-class.puml)

## Kiểm thử

Danh mục chi tiết các ca kiểm thử nằm tại [testing.md](testing.md).

**Ca tự động tiêu biểu** — [Nối bước trên canvas](../../../frontend/src/features/workflowBuilder/CanvasEdits.test.tsx#L44) · [Xuất bản khi sẵn sàng](../../../frontend/src/features/workflowBuilder/PublishDialog.test.tsx#L26) · [Dựng quy trình 3 bước không mở JSON](../../../frontend/src/features/workflowBuilder/WorkflowBuilderFlow.test.tsx) · [Chứng minh tín dụng từng bước](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/RunStepCreditsProofIT.java).
