# Kiểm thử Xưởng Phim

Danh mục ca tiêu biểu cho [UC-FS-01](README.md#uc-fs-01--từ-câu-chuyện-tới-phim). Ghi kết quả đạt, thất bại hoặc bỏ qua từ lần chạy cụ thể theo [hướng dẫn kiểm thử](../../TESTING.md).

## Backend

| Mã | Điều kiện và thao tác, kết quả mong đợi | Test |
|---|---|---|
| FS-IT-01 | Câu chuyện thành phim dài bằng các cảnh; một clip lỗi được làm lại | [FilmRoundTripIT](../../../backend/boot/app/src/test/java/com/flowcortex/app/film/FilmRoundTripIT.java#L162) |
| FS-IT-02 | Không có giá đã đồng ý thì không trừ điểm cho tới khi bấm làm bảng phân cảnh | [FilmRoundTripIT](../../../backend/boot/app/src/test/java/com/flowcortex/app/film/FilmRoundTripIT.java#L246) |
| FS-IT-03 | Một khóa yêu cầu chỉ tạo một phim cho một chủ | [FilmStoreIT](../../../backend/boot/app/src/test/java/com/flowcortex/app/film/FilmStoreIT.java#L223) |
| FS-IT-04 | Cùng khóa cho một lượt chạy và một lần trừ điểm | [SystemRunsIT](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/SystemRunsIT.java#L108) |
| FS-IT-05 | Hai lệnh quay cùng lúc: một lượt quay, mỗi cảnh một lần trừ điểm | [FilmRoundTripIT](../../../backend/boot/app/src/test/java/com/flowcortex/app/film/FilmRoundTripIT.java#L264) |
| FS-IT-06 | Máy chủ dừng giữa chừng: phim tự đi tiếp, không cần bấm lại | [FilmRoundTripIT](../../../backend/boot/app/src/test/java/com/flowcortex/app/film/FilmRoundTripIT.java#L293) |
| FS-IT-07 | Hết điểm giữa chừng: giữ clip đã quay, nạp điểm rồi quay tiếp | [FilmRoundTripIT](../../../backend/boot/app/src/test/java/com/flowcortex/app/film/FilmRoundTripIT.java#L318) |
| FS-IT-08 | Giới hạn kịch bản viết cùng lúc và trong ngày | [FilmStoreIT](../../../backend/boot/app/src/test/java/com/flowcortex/app/film/FilmStoreIT.java#L119) |
| FS-IT-09 | Mọi phim dùng chung một giới hạn clip | [FilmStoreIT](../../../backend/boot/app/src/test/java/com/flowcortex/app/film/FilmStoreIT.java#L136) |
| FS-UT-01 | Công tắc tắt: không đọc, không tạo | [FilmServiceTest](../../../backend/modules/film/src/test/java/com/flowcortex/film/application/FilmServiceTest.java#L84) |
| FS-UT-02 | Phim của người khác được trả lời như không tồn tại | [FilmServiceTest](../../../backend/modules/film/src/test/java/com/flowcortex/film/application/FilmServiceTest.java#L92) |
| FS-UT-03 | Lệnh quay kiểm tra giá, số dư, vùng rồi đánh dấu một lần | [FilmActionsTest](../../../backend/modules/film/src/test/java/com/flowcortex/film/application/FilmActionsTest.java#L74) |
| FS-UT-04 | Không phần nào bắt đầu khi vượt giá đã đồng ý hoặc chưa có giá | [FilmSituationTest](../../../backend/modules/film/src/test/java/com/flowcortex/film/domain/FilmSituationTest.java#L59) |

## Worker

| Mã | Kết quả mong đợi | Test |
|---|---|---|
| FS-WK-01 | Ghép được 21 clip ngắn | [test_21_short_clips_join_into_one_film](../../../worker/tests/test_concat_video.py#L779) |
| FS-WK-02 | `fit: cover` lấp đầy khung, không có viền | [test_cover_fills_the_frame_without_bars](../../../worker/tests/test_concat_video.py#L792) |
| FS-WK-03 | Phim dài đúng bằng số giây yêu cầu | [test_a_film_is_exactly_as_long_as_the_asked_seconds](../../../worker/tests/test_concat_video.py#L819) |

## Giao diện

| Mã | Điều kiện và thao tác, kết quả mong đợi | Test |
|---|---|---|
| FS-CT-01 | Công tắc tắt: một câu, không có nút | [FilmFeatureGate.test](../../../frontend/src/features/film/FilmFeatureGate.test.tsx#L17) |
| FS-CT-02 | Câu chuyện trống: nút tắt, không gửi gì | [FilmStartPage.test](../../../frontend/src/features/film/FilmStartPage.test.tsx#L34) |
| FS-CT-03 | Câu chuyện quá dài: báo số ký tự cần bớt | [FilmStartPage.test](../../../frontend/src/features/film/FilmStartPage.test.tsx#L77) |
| FS-CT-04 | Bấm đúp chỉ tạo một phim | [FilmStartPage.test](../../../frontend/src/features/film/FilmStartPage.test.tsx#L88) |
| FS-CT-05 | Mất phản hồi: tự gửi lại một lần; câu chuyện đã sửa vẫn mở phim đầu | [FilmStartPage.test](../../../frontend/src/features/film/FilmStartPage.test.tsx#L125) |
| FS-CT-06 | Không đủ điểm: thông báo và liên kết nạp điểm | [FilmStartPage.test](../../../frontend/src/features/film/FilmStartPage.test.tsx#L169) |
| FS-CT-07 | Đang làm bảng phân cảnh: chỉ tiến độ | [FilmPage.test](../../../frontend/src/features/film/FilmPage.test.tsx#L23) |
| FS-CT-08 | Bảng phân cảnh: cảnh, lời thoại, giá và nút quay | [FilmPage.test](../../../frontend/src/features/film/FilmPage.test.tsx#L30) |
| FS-CT-09 | Đang quay và đang ghép | [FilmPage.test](../../../frontend/src/features/film/FilmPage.test.tsx#L53) |
| FS-CT-10 | Phim xong: phát và tải bằng liên kết mới | [FilmPage.test](../../../frontend/src/features/film/FilmPage.test.tsx#L75) |
| FS-CT-11 | Kịch bản lỗi: lý do và nút viết lại | [FilmPage.test](../../../frontend/src/features/film/FilmPage.test.tsx#L102) |
| FS-CT-12 | Nhịp đọc lại theo trạng thái | [FilmPage.test](../../../frontend/src/features/film/FilmPage.test.tsx#L138) |
| FS-CT-13 | Bấm đúp nút quay chỉ gửi một lần; giá đổi chờ bấm lại | [FilmPagePress.test](../../../frontend/src/features/film/FilmPagePress.test.tsx#L42) |
| FS-CT-14 | Mất phản hồi: đọc lại phim trước khi báo lỗi | [FilmPagePress.test](../../../frontend/src/features/film/FilmPagePress.test.tsx#L75) |
| FS-CT-23 | Thông báo mất phản hồi tự mất khi lần đọc sau cho thấy phim đã quay; không đọc được thì báo chưa rõ, không báo lỗi; phim đang nghỉ vẫn được đọc lại | [FilmPagePress.test](../../../frontend/src/features/film/FilmPagePress.test.tsx#L102), [chưa rõ](../../../frontend/src/features/film/FilmPagePress.test.tsx#L114), [phim nghỉ](../../../frontend/src/features/film/FilmPagePress.test.tsx#L135) |
| FS-CT-24 | Lệnh bấm kết thúc sau 60 giây, không tự gửi lại | [FilmPagePress.test](../../../frontend/src/features/film/FilmPagePress.test.tsx#L159) |
| FS-CT-25 | Giá bị từ chối: nút hiện giá mới ngay và lần bấm sau đồng ý giá đó; giá chưa biết thì chờ; giá đọc được dùng lại khi phim đổi hoặc sau một phút | [FilmPagePress.test](../../../frontend/src/features/film/FilmPagePress.test.tsx#L186), [chưa biết](../../../frontend/src/features/film/FilmPagePress.test.tsx#L203), [phim đổi](../../../frontend/src/features/film/FilmPagePress.test.tsx#L215), [sau một phút](../../../frontend/src/features/film/FilmPagePress.test.tsx#L228) |
| FS-CT-28 | Phim đang nghỉ được đọc lại khi giá giữ lại hết hạn hoặc khi chưa biết giá | [FilmPagePress.test](../../../frontend/src/features/film/FilmPagePress.test.tsx#L261), [chưa biết giá](../../../frontend/src/features/film/FilmPagePress.test.tsx#L270) |
| FS-CT-29 | Mất phản hồi nhưng phim đã đổi (phần việc lại lỗi): không báo lỗi lệnh bấm | [FilmPagePress.test](../../../frontend/src/features/film/FilmPagePress.test.tsx#L280) |
| FS-CT-26 | Cảnh chưa quay vì hết điểm hiện là đang chờ, không đánh dấu lỗi | [FilmRest.test](../../../frontend/src/features/film/FilmRest.test.tsx#L105) |
| FS-CT-27 | Phim dừng vì giá tăng có câu riêng | [FilmRest.test](../../../frontend/src/features/film/FilmRest.test.tsx#L121) |
| FS-CT-15 | Đọc lại không đổi địa chỉ đang phát; bàn phím trên thanh tua | [FilmPlayer.test](../../../frontend/src/features/film/FilmPlayer.test.tsx#L7) |
| FS-CT-16 | Quy tắc bố cục ở 375 px (đọc từ CSS, chưa đo trên trình duyệt) | [filmNarrow.test](../../../frontend/src/features/film/filmNarrow.test.ts#L9) |
| FS-CT-17 | Giá chưa biết (máy chủ gửi `null`): không hiện giá; nút của từng đề nghị không bấm được | [FilmRest.test](../../../frontend/src/features/film/FilmRest.test.tsx#L38), [FilmStartPage.test](../../../frontend/src/features/film/FilmStartPage.test.tsx#L45) |
| FS-CT-20 | Bảng giá theo từng đề nghị, các phần của giá quay, câu ghi chú về mức trần | [FilmPrice.test](../../../frontend/src/features/film/FilmPrice.test.tsx#L15) |
| FS-CT-21 | Bảng phân cảnh phát theo độ dài câu và dừng khi có âm thanh khác | [FilmBoard.test](../../../frontend/src/features/film/FilmBoard.test.tsx#L30) |
| FS-CT-22 | Đọc lại số dư khi phim tiêu thêm; tiêu điểm chỉ chuyển khi phần tử đã rời trang | [FilmLive.test](../../../frontend/src/features/film/FilmLive.test.tsx#L26) |
| FS-CT-18 | Phim nghỉ vì lỗi: lý do hiện một lần phía trên trình phát, cảnh lỗi được đánh dấu và mở sẵn | [FilmRest.test](../../../frontend/src/features/film/FilmRest.test.tsx#L57) |
| FS-CT-19 | Ảnh chờ của video phim và clip | [FilmRest.test](../../../frontend/src/features/film/FilmRest.test.tsx#L144) |

**Chưa tự động hóa:** kiểm tra bằng mắt ở 375 px và hai giao diện sáng, tối; một phim thật từ đầu tới cuối với công tắc bật.
