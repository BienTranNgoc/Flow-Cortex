# Kiểm thử lịch sử chạy và mục chờ duyệt

Danh mục ca tiêu biểu cho [UC-RUNHIST-01](README.md#uc-runhist-01--xem-lọc-lịch-sử-lượt-chạy-và-tóm-tắt-kết-quả), [UC-RUNHIST-02](README.md#uc-runhist-02--đổi-tên-gắn-sao-xóa-mềm-và-xuất-csv-lịch-sử-chạy) và [UC-RUNHIST-03](README.md#uc-runhist-03--duyệt-hoặc-từ-chối-tác-vụ-đang-chờ-duyệt).

## Component test

### RH-CT-01

- **Use case:** UC-RUNHIST-01
- **Mục tiêu:** Tính tỉ lệ thành công từ `completed / runs` trong cùng một phản hồi `usage-summary` (không gọi thêm truy vấn đếm riêng) và hiển thị dấu `—` khi phản hồi cũ thiếu trường `completed`.
- **Điều kiện & dữ liệu:** `RunHistoryPage` với `usage-summary` có `runs: 4, completed: 3` và trường hợp thiếu `completed`.
- **Bước:** Render `RunHistoryPage` cho từng dữ liệu và kiểm tra các URL `fetch` được gọi.
- **Kết quả mong đợi:** Hiển thị `75%` mà không gọi `status=completed`; thiếu `completed` hiển thị `—`.
- **Bằng chứng:** [Tỉ lệ thành công từ usage-summary](../../../frontend/src/features/runHistory/RunHistoryPage.test.tsx#L178) · [Hiển thị dấu gạch ngang khi thiếu completed](../../../frontend/src/features/runHistory/RunHistoryPage.test.tsx#L193).

### RH-CT-02

- **Use case:** UC-RUNHIST-01
- **Mục tiêu:** Đổi nhịp làm mới số lượt chờ duyệt chính xác: 60 giây khi số đếm bằng 0 và 15 giây khi số đếm dương.
- **Điều kiện & dữ liệu:** Fake timers và bộ đếm `waiting_approval` thay đổi từ `0 → 3 → 0` trên `RunHistoryPage`.
- **Bước:** Tua đồng hồ lần lượt 15s và 45s qua các mốc số đếm 0 và 3.
- **Kết quả mong đợi:** Chỉ gửi yêu cầu sau 15 giây khi số đếm dương; trở về 60 giây ngay khi số đếm về 0.
- **Bằng chứng:** [Đổi nhịp làm mới 15s / 60s](../../../frontend/src/features/runHistory/RunHistoryPage.test.tsx#L201).

### RH-CT-03

- **Use case:** UC-RUNHIST-01
- **Mục tiêu:** Hiển thị số tệp và ảnh thu nhỏ của lượt đã đăng ký; hiển thị «Saving files…» rồi tự cập nhật không cần tải lại trang; chỉ poll riêng lượt `pending` mà không làm đổi URL ảnh của lượt `done`; đọc lại tóm tắt khi lượt chạy xong; giữ nguyên các dòng lịch sử nếu API tóm tắt lỗi `503`.
- **Điều kiện & dữ liệu:** Phản hồi `GET /api/v1/assets/run-results` với các trạng thái `done`, `pending` và `503`.
- **Bước:** Chạy các ca trong nhóm `result summary` của `RunHistoryPage.test.tsx`.
- **Kết quả mong đợi:** Từng trạng thái cập nhật chính xác và lỗi `503` không làm hỏng bảng lịch sử.
- **Bằng chứng:** [Hiện số tệp và ảnh thu nhỏ](../../../frontend/src/features/runHistory/RunHistoryPage.test.tsx#L256) · [Hiện số tệp sau khi lưu](../../../frontend/src/features/runHistory/RunHistoryPage.test.tsx#L277) · [Chỉ poll lượt pending](../../../frontend/src/features/runHistory/RunHistoryPage.test.tsx#L300) · [Đọc lại khi lượt chạy xong](../../../frontend/src/features/runHistory/RunHistoryPage.test.tsx#L358) · [Giữ dữ liệu khi lỗi 503](../../../frontend/src/features/runHistory/RunHistoryPage.test.tsx#L381).

### RH-CT-04

- **Use case:** UC-RUNHIST-02
- **Mục tiêu:** Điều khiển menu thao tác của lượt chạy (Đổi tên, Xóa) hoàn toàn bằng bàn phím (`Enter`, `ArrowDown`, `ArrowUp`, `Escape`) và trả focus về nút kích hoạt khi đóng.
- **Điều kiện & dữ liệu:** Bảng lịch sử có một lượt đã hoàn tất trên `RunHistoryPage`.
- **Bước:** Focus nút thao tác, bấm `Enter`, di chuyển mũi tên xuống/lên rồi bấm `Escape`.
- **Kết quả mong đợi:** Focus di chuyển đúng từng `menuitem` và quay về nút mở menu khi bấm `Escape`.
- **Bằng chứng:** [Điều khiển menu bằng bàn phím](../../../frontend/src/features/runHistory/RunHistoryPage.test.tsx#L396).

### RH-CT-05

- **Use case:** UC-RUNHIST-03
- **Mục tiêu:** Chặn gửi bản sửa chỉ có khoảng trắng trên `ApprovalPanel`, hiển thị lỗi tại trường khi máy chủ trả `422`, và phân biệt rõ thông báo thiếu quyền (`403`), lượt đang dừng (`422 RUN_STOPPING`) và xung đột quyết định đã thắng trước (`409`).
- **Điều kiện & dữ liệu:** `ApprovalPanel` với các phản hồi từ chối 422, 403, 409 giả lập.
- **Bước:** Nhập chuỗi khoảng trắng rồi bấm Approve; thử các phản hồi lỗi từ máy chủ.
- **Kết quả mong đợi:** Không gọi API khi chỉ có khoảng trắng; hiển thị đúng thông báo lỗi và trạng thái `aria-invalid`/`aria-busy` theo từng mã lỗi.
- **Bằng chứng:** [Không gửi bản sửa chỉ có khoảng trắng](../../../frontend/src/features/workflow/ApprovalPanel.test.tsx#L122) · [Hiện lỗi tại trường](../../../frontend/src/features/workflow/ApprovalPanel.test.tsx#L139) · [Thiếu quyền 403](../../../frontend/src/features/workflow/ApprovalPanel.test.tsx#L155) · [Lượt đang dừng](../../../frontend/src/features/workflow/ApprovalPanel.test.tsx#L165) · [Quyết định khác đã thắng 409](../../../frontend/src/features/workflow/ApprovalPanel.test.tsx#L176).

## Integration test

### RH-IT-01

- **Use case:** UC-RUNHIST-01
- **Mục tiêu:** Tuyến `GET /api/v1/runs/workflows` trả danh sách tên quy trình không trùng theo thứ tự chữ cái và giữ nguyên cả quy trình đã bị xóa mềm để phục vụ lọc lịch sử.
- **Điều kiện & dữ liệu:** Thành viên có nhiều lượt chạy trên 2 workflow, trong đó 1 workflow đã đặt `deleted_at`.
- **Bước:** Gọi `GET /api/v1/runs/workflows`.
- **Kết quả mong đợi:** Trả đúng `["Ads", "Dub"]` không trùng lặp.
- **Bằng chứng:** [workflowChoicesAreDistinctByNameAndKeepADeletedWorkflow](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/RunHistoryEndpointsIT.java#L147).

### RH-IT-02

- **Use case:** UC-RUNHIST-02
- **Mục tiêu:** `PATCH /api/v1/runs/{id}` đổi tên (cắt khoảng trắng, cho xóa về `null`), gắn/bỏ sao, giữ nguyên trường không gửi, từ chối dữ liệu sai (`400`) và từ chối lượt của thành viên khác (`404`).
- **Điều kiện & dữ liệu:** Lượt chạy của thành viên A và tài khoản thành viên B.
- **Bước:** Gửi lần lượt các yêu cầu `PATCH` hợp lệ, sai định dạng và từ người khác.
- **Kết quả mong đợi:** Cập nhật chính xác từng trường, trả `400` cho 4 mẫu lỗi và `404` cho thành viên khác.
- **Bằng chứng:** [patchRenamesAndStarsAndRefusesAnotherMembersRun](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/RunHistoryEndpointsIT.java#L163).

### RH-IT-03

- **Use case:** UC-RUNHIST-02
- **Mục tiêu:** `DELETE /api/v1/runs/{id}` xóa mềm lượt đã kết thúc (`204`), ẩn khỏi danh sách/chi tiết/liên kết tệp (`404`) trong khi vẫn giữ bản ghi `deleted_at` trong DB; từ chối xóa lượt đang hoạt động (`running`, `waiting_approval`, `cancelling`) với `409 Conflict`; chặn người khác (`404`) và chưa đăng nhập (`401`).
- **Điều kiện & dữ liệu:** Các lượt chạy ở trạng thái `completed`, `running`, `waiting_approval` và `cancelling`.
- **Bước:** Gọi `DELETE` trên từng trạng thái và kiểm tra các tuyến đọc/sửa sau khi xóa.
- **Kết quả mong đợi:** Xóa mềm thành công cho lượt kết thúc và từ chối `409` cho cả 3 trạng thái đang hoạt động.
- **Bằng chứng:** [Xóa mềm lượt đã kết thúc](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/RunHistoryEndpointsIT.java#L198) · [Từ chối xóa lượt đang hoạt động 409](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/RunHistoryEndpointsIT.java#L223).

### RH-IT-04

- **Use case:** UC-RUNHIST-02
- **Mục tiêu:** `GET /api/v1/runs/export` xuất CSV mã hóa UTF-8 có BOM, giới hạn 1.000 lượt mới nhất, gửi header `X-Total-Count` bằng tổng thật, chống formula injection (`'=HYPERLINK(...)`) và tôn trọng bộ lọc truy vấn.
- **Điều kiện & dữ liệu:** 1.201 lượt chạy gồm tên tiếng Việt có dấu phẩy và tiêu đề bắt đầu bằng `=HYPERLINK(...)`.
- **Bước:** Gọi xuất CSV không lọc và có lọc `?status=error`.
- **Kết quả mong đợi:** Tệp đúng BOM, 1.001 dòng (header + 1.000 lượt), `X-Total-Count: 1201`, vô hiệu hóa công thức và lọc chính xác.
- **Bằng chứng:** [exportCapsAtAThousandWithTotalHeader](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/RunHistoryEndpointsIT.java#L240).

### RH-IT-05

- **Use case:** UC-RUNHIST-01
- **Mục tiêu:** `GET /api/v1/runs/usage-summary` tính cả lượt đã xóa mềm trong khoảng ngày, loại trừ lượt ngoài khoảng ngày và của người khác, đồng thời kẹp biên `days` trong `[1, 365]`.
- **Điều kiện & dữ liệu:** 4 lượt trong 30 ngày (có 1 lượt đã xóa mềm và 1 lượt lỗi), 1 lượt cách 60 ngày và 1 lượt của người khác.
- **Bước:** Gọi `GET /api/v1/runs/usage-summary` mặc định, với `days=0` và `days=400`.
- **Kết quả mong đợi:** `runs=4`, `completed=3`, `failed=1`, `failureRate=25.0`, và `series` kẹp đúng `1..365`.
- **Bằng chứng:** [usageSummaryCountsADeletedRun](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/RunHistoryEndpointsIT.java#L287).

## Nghiệm thu thủ công

### RH-AC-01

- **Use case:** UC-RUNHIST-01, UC-RUNHIST-02, UC-RUNHIST-03
- **Trạng thái:** Chưa tự động hóa (nghiệm thu đầu cuối mở tệp CSV xuất ra trong Excel/Google Sheets và quy trình duyệt nhiều tab).
- **Mục tiêu:** Xác nhận tệp CSV tải từ `/runs` mở đúng tiếng Việt có dấu trên Excel (nhờ UTF-8 BOM), ô công thức không tự thực thi, và duyệt trên tab A khiến tab B nhận phản hồi rõ ràng khi bấm duyệt lại.
- **Điều kiện & dữ liệu:** Tài khoản thành viên có nhiều lượt chạy và một lượt đang ở trạng thái `waiting_approval`.
- **Bước:** Mở `/runs`, lọc tab **Cần duyệt**, tải CSV mở trên Excel, sau đó mở cùng tác vụ duyệt ở hai tab trình duyệt và bấm duyệt lần lượt.
- **Kết quả mong đợi:** CSV hiển thị đúng chữ tiếng Việt không lỗi mã hóa; tab thứ hai nhận thông báo bước không còn chờ duyệt.
