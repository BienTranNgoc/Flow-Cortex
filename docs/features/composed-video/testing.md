# Kiểm thử video theo kịch bản cảnh

Danh mục ca tiêu biểu cho [composed video](README.md). Ghi kết quả theo [hướng dẫn kiểm thử](../../TESTING.md).

## Unit

- **CV-UT-01 · Giới hạn kịch bản.** 0, 1, 6 và 7 cảnh; 300 và 301 ký tự lời; ảnh cùng mô tả; thiếu cả hai; lời trống khi có và không có giọng; một ảnh ở hai cảnh. [ComposedVideoPlanTest](../../../backend/modules/workflow/src/test/java/com/flowcortex/workflow/api/ComposedVideoPlanTest.java)
- **CV-UT-02 · Dịch kịch bản thành bước.** Ba cảnh có ảnh ở cảnh 2, chỉ ảnh và không giọng, một cảnh, một ảnh hai cảnh, thời lượng cảnh, và tham số job trùng với `contracts/examples/composed-video-jobs.json`. [ComposedVideoCompilerTest](../../../backend/modules/workflow/src/test/java/com/flowcortex/workflow/application/ComposedVideoCompilerTest.java)
- **CV-UT-03 · Báo giá và bắt đầu.** Tổng bằng tổng các dòng, bước chưa có giá, 503, model sai, thứ tự kiểm tra, giá đổi, request key đã dùng, thua cuộc đua. [ComposedVideoServiceTest](../../../backend/modules/workflow/src/test/java/com/flowcortex/workflow/application/ComposedVideoServiceTest.java)
- **CV-UT-04 · Đầu vào lưu trên bước.** [aPhotoSceneOfAComposedRunReadsOnlyItsOwnPhotoAsImage, aGeneratedSceneAndTheJoinOfAComposedRunReadNoUpload, anyOtherRunKeepsTheUploadRuleWhateverItsConfigSays](../../../backend/modules/workflow/src/test/java/com/flowcortex/workflow/application/RunInputShapeTest.java) · [runInputStaysOutOfTheParams](../../../backend/modules/workflow/src/test/java/com/flowcortex/workflow/application/RemoteStepExecutorTest.java)
- **CV-UT-05 · Giới hạn lời đọc.** [speechLongerThanTenSecondsCompletesInAComposedVideoRun, speechLongerThanTenSecondsStillFailsEveryOtherRun](../../../backend/modules/workflow/src/test/java/com/flowcortex/workflow/application/RunAdvancerTest.java)
- **CV-UT-06 · Thử lại.** Cảnh có ảnh, cảnh vẽ ảnh, thử lại cả lượt chạy, người khác 404, workflow thường không còn thấy vẫn 404. [ComposedVideoRetryTest](../../../backend/modules/workflow/src/test/java/com/flowcortex/workflow/application/ComposedVideoRetryTest.java)

## Integration (chạy trong CI)

- **CV-IT-01.** Ba cảnh, ảnh ở cảnh 2, ảnh vẽ PNG và WebP, lời đọc 24 giây, hai lần bắt đầu cùng lúc: đầu vào và tham số của từng job, `video.mp4`, tiêu đề, sổ tín dụng bằng báo giá, danh sách workflow không đổi, người khác 404. [threeScenesWithAPhotoBecomeOneVideoChargedAtTheQuote](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/ComposedVideoRoundTripIT.java)
- **CV-IT-02.** Workflow hệ thống riêng tư, không bước, vắng trong danh sách; chạy, sao chép, đặt lịch theo id là 404. [theSeededWorkflowIsPrivateEmptyAndAnswersAsUnknown](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/ComposedVideoRoundTripIT.java)
- **CV-IT-03.** Thử lại bước chuyển động đọc đúng ảnh của cảnh; thử lại cả lượt chạy từ bước ghép dùng lại tệp cũ; công tắc tắt giữa chừng không dừng lượt chạy. [aRetriedMotionStepReadsItsOwnPhotoAndARetriedRunReusesTheEarlierFiles](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/ComposedVideoRoundTripIT.java)
- **CV-IT-04.** Bước vẽ ảnh lỗi do hệ thống được hoàn phí, bước sau không bị trừ. [aPictureStepThatFailsForASystemReasonIsRefundedAndNothingLaterIsCharged](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/ComposedVideoRoundTripIT.java)
- **CV-IT-05.** Ảnh của người khác, ảnh không còn, giá đổi, thiếu tín dụng: không có lượt chạy, không trừ gì. [aRefusedStartCreatesNoRunAndChargesNothing](../../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/ComposedVideoRoundTripIT.java)

## Worker (ffmpeg thật, chạy trong CI)

- **CV-WK-01.** Ảnh PNG dọc, JPEG ngang, WebP vuông và WAV 24 giây ra một MP4 720 × 1280 có tiếng. [test_three_pictures_and_a_voice_become_one_vertical_video](../../../worker/tests/test_composed_video.py)
- **CV-WK-02.** Bước ghép nhận một clip, có và không có lời đọc; không clip nào thì bị từ chối. [test_one_clip_is_normalised_and_shipped, test_one_clip_takes_a_narration, test_no_clip_is_refused_by_the_bounds](../../../worker/tests/test_concat_video.py)

Xem [cách chạy và ghi kết quả](../../TESTING.md).
