# Kiểm thử giao diện đăng nhập theo mùa

Ca tự động liên kết tới dòng test kiểm hành vi; chúng chạy trong CI của pull request.

| Ca | Kết quả mong đợi | Test |
|---|---|---|
| ALOOK-T01 | Đợt chạy từ giờ bắt đầu tới ngay trước giờ kết thúc | [AuthLookServiceTest](../../../backend/modules/settings/src/test/java/com/flowcortex/settings/application/AuthLookServiceTest.java#L59) |
| ALOOK-T02 | Đọc ẩn danh chỉ có giao diện và giờ kết thúc, `no-store` | [AuthLookControllerTest](../../../backend/modules/settings/src/test/java/com/flowcortex/settings/web/AuthLookControllerTest.java#L49) |
| ALOOK-T03 | Người chưa biết đợt sắp tới; admin cần token và quyền | [AuthLookEndpointsIT](../../../backend/boot/app/src/test/java/com/flowcortex/app/settings/AuthLookEndpointsIT.java#L84) |
| ALOOK-T04 | Trùng đợt bị từ chối, đợt nối tiếp được nhận | [AuthLookServiceTest](../../../backend/modules/settings/src/test/java/com/flowcortex/settings/application/AuthLookServiceTest.java#L101) |
| ALOOK-T05 | Hai lần lưu chồng nhau cùng lúc: một lần thắng | [AuthLookStoreIT](../../../backend/boot/app/src/test/java/com/flowcortex/app/settings/AuthLookStoreIT.java#L60) |
| ALOOK-T06 | Đọc lỗi hoặc quá hạn thì giữ giao diện an toàn | [useAuthLook.test](../../../frontend/src/features/auth/useAuthLook.test.tsx#L76) |
| ALOOK-T07 | Không tải được hình thì dùng Mặc định | [useAuthLook.test](../../../frontend/src/features/auth/useAuthLook.test.tsx#L89) |
| ALOOK-T08 | Giao diện mùa có lời chúc và không có ưu đãi | [seasonalLook.test](../../../frontend/src/features/auth/looks/seasonalLook.test.tsx#L39) |
| ALOOK-T09 | Bật ngay đè đợt đang chạy chỉ sau cảnh báo | [AuthLookPage.test](../../../admin/src/features/authLook/AuthLookPage.test.tsx#L153) |
| ALOOK-T10 | Sai giờ: lỗi ở ô, không gửi, giữ dữ liệu | [AuthLookPage.test](../../../admin/src/features/authLook/AuthLookPage.test.tsx#L205) |
| ALOOK-T11 | Bản đọc cũ: nêu người sửa và giá trị mới | [AuthLookPage.test](../../../admin/src/features/authLook/AuthLookPage.test.tsx#L235) |
| ALOOK-T12 | Mất kết nối thì không báo đã lưu | [AuthLookPage.test](../../../admin/src/features/authLook/AuthLookPage.test.tsx#L261) |
| ALOOK-T13 | Phiên hết hạn thì giữ giờ đã chọn | [AuthLookPage.test](../../../admin/src/features/authLook/AuthLookPage.test.tsx#L276) |
| ALOOK-T16 | Enter trong ô giờ hoặc giữ Enter không lưu khi một đợt đang chạy sẽ bị kết thúc | [AuthLookPage.test](../../../admin/src/features/authLook/AuthLookPage.test.tsx#L175) |
| ALOOK-T17 | Gửi biểu mẫu hai lần chỉ tạo một yêu cầu | [AuthLookPage.test](../../../admin/src/features/authLook/AuthLookPage.test.tsx#L189) |
| ALOOK-T14 | Người chỉ xem không có điều khiển thay đổi | [AuthLookPage.test](../../../admin/src/features/authLook/AuthLookPage.test.tsx#L120) |
| ALOOK-T15 | Giờ nhập là giờ Việt Nam khi trình duyệt ở Tokyo | [schedule.test](../../../admin/src/features/authLook/schedule.test.ts#L20) |

Chờ tự động hóa: hình học thẻ giống nhau ở ba giao diện (đo trong trình duyệt ở các cỡ cửa sổ của đặc tả), và ảnh xem thử khớp hình mùa hiện tại (chụp lại bằng [capture.mjs](../../../admin/src/features/authLook/previews/capture.mjs)).
