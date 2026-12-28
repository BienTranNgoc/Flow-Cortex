# Kiến trúc Flow-Cortex

## Ngữ cảnh

```mermaid
flowchart LR
    Member["Thành viên"] --> System["Flow-Cortex"]
    Admin["Quản trị viên"] --> System
    System --> Provider["Nhà cung cấp AI và media"]
    System --> External["Dịch vụ email và thanh toán"]
```

## Thành phần và triển khai

```mermaid
flowchart LR
    Web["Frontend React"] -->|HTTP| API["API Spring Boot"]
    Admin["Admin React"] -->|HTTP| API
    API --> Data[("PostgreSQL")]
    API --> Queue["RabbitMQ"]
    Queue --> Worker["Worker Python"]
    Worker --> Queue
    API --> Storage[("Kho đối tượng tương thích S3")]
    Worker --> Storage
    Worker --> Provider["Nhà cung cấp bên ngoài"]
```

Backend tổ chức theo mô-đun nghiệp vụ. Các mô-đun trao đổi qua cổng công khai `api`. Frontend và admin dùng hợp đồng [OpenAPI](openapi.yaml). Các thông điệp giữa backend và worker có [schema trong contracts](../contracts/README.md). Cách chạy dịch vụ và cấu hình phát triển nằm trong [LOCAL_SETUP.md](../LOCAL_SETUP.md), còn cấu hình ghép dịch vụ nằm trong [Docker Compose](../docker-compose.yml). Các quyết định về Spring Modulith, RabbitMQ và SSE được ghi trong [ADR](ADR.md).

## Cơ chế thực thi workflow

```mermaid
sequenceDiagram
    actor U as Người dùng
    participant A as Backend
    participant B as RabbitMQ
    participant W as Worker
    U->>A: Khởi chạy workflow
    A-->>U: Định danh lượt chạy
    A->>B: Gửi công việc của bước cần worker
    B->>W: Chuyển công việc
    W->>B: Báo tiến độ hoặc kết quả
    B->>A: Chuyển thông điệp
    A-->>U: Cập nhật trạng thái qua SSE
```

Backend quản lý lượt chạy và từng bước. Các bước có thể xử lý tại backend, gửi công việc cho worker hoặc chờ đầu vào tùy định nghĩa. Các quan hệ sau là mô hình khái niệm. Tra khóa vật lý và dữ liệu lưu trữ trong [ERD](ERD.md).

```mermaid
classDiagram
    Workflow "1" --> "*" WorkflowStep : định nghĩa
    Workflow "1" --> "*" WorkflowRun : thực thi
    WorkflowRun "1" --> "*" RunStep : theo dõi
```

Xem [Tạo video quảng cáo](features/product-video/README.md) để theo dõi một ví dụ có các bước tạo clip song song.

### Cờ `schedules`

Lịch chạy workflow có cờ `schedules` ở cuối thân `GET /api/v1/features`. Cờ chỉ đọc từ cấu hình máy chủ (`flowcortex.workflow.schedules.enabled`, biến `FLOWCORTEX_WORKFLOW_SCHEDULES_ENABLED`) lúc khởi động, nên admin thấy hàng chỉ đọc và đổi cần khởi động lại. Khi cờ tắt, mọi tuyến lịch trả `503` `feature.turnedOff`, kể cả `GET /api/v1/schedules` của người chưa có lịch. Ở frontend, `useFeatures` đọc cờ và giữ kết quả 30 giây; mọi hook, bảng lịch, liên kết và tuyến `/runs/schedules` đều tắt khi cờ chưa đọc xong hoặc tắt, và một `503` làm giao diện đọc lại cờ. Chi tiết nằm trong [Lịch chạy workflow](features/workflow-schedules/README.md).

### Quy tắc đọc lại 5 giây của lượt chạy hàng loạt

Backend không có luồng sự kiện (SSE) cho lượt chạy hàng loạt, nên trang `/runs/batches/:batchId` đọc lại bằng `refetchInterval` của TanStack Query. Lượt chạy `['batches', id]` và trang dòng đang hiện đọc lại mỗi 5000 ms chỉ khi trạng thái là `running` hoặc `paused`; `refetchInterval` trả `false` khi lượt chạy đã kết thúc (`completed`, `completed_with_errors`, `cancelled`) và tab bị ẩn thì không đọc (`refetchIntervalInBackground` mặc định `false`). Mỗi thao tác ghi (pause, resume, cancel, retry) ghi câu trả lời vào bộ nhớ đệm của lượt chạy nên trang không phải chờ nhịp kế tiếp. Test dùng đồng hồ giả và khẳng định số lần đọc ở 4999 ms và 5000 ms. Chi tiết nằm trong [Chạy hàng loạt](features/batch-runs/README.md).

## Kiểm tra kết quả của nhà cung cấp tại biên tin cậy

Backend không tin kết quả `data` mà nhà cung cấp trả về chỉ vì worker đã kiểm tra đầu vào. Adapter dùng fixture không tạo ra các lỗi mà API thật có thể trả, như nội dung rỗng, từ chối chế độ JSON hoặc độ dài vượt giới hạn. Vì vậy `RunAdvancer.applyResult` kiểm tra `data` của các bước nhà cung cấp trước khi đánh dấu bước hoàn thành. [`RunAdvancer.java`](../backend/modules/workflow/src/main/java/com/flowcortex/workflow/application/RunAdvancer.java)

- Các năng lực `generate_script`, `generate_storyboard`, `generate_speech` và `generate_video` được chuyển thành bản ghi có kiểu (`ProviderScriptData`, `ProviderStoryboardData`, `ProviderSpeechData`, `ProviderVideoData`) rồi kiểm tra bằng Bean Validation. Kết quả không khớp làm bước thất bại với `error_code = contract_violation`, không được lưu vào `run_step.output` như dữ liệu hợp lệ. Việc này diễn ra trước khi bước chuyển sang `COMPLETED`.
- Kết quả của `generate_speech` còn phải ghi đúng bản sửa kịch bản mà đầu vào của tác vụ yêu cầu. Lời đọc dài hơn thời lượng video làm bước thất bại với `speech_too_long`, vì bộ kết xuất sẽ cắt cụt lời đọc.
- Các bước media khác (`probe`, `extract_audio`, `render_video` và tương tự) được kiểm tra theo hợp đồng ở [contracts](../contracts/README.md), không đi qua nhánh này.
- Khi bước được đánh dấu thất bại vì lý do này, bộ đếm `media.late_result_discarded` không tăng, vì đây là lỗi thật chứ không phải kết quả đến muộn.

## Kiểm tra ảnh đầu vào bằng AI

`image.inspect` được khai báo trong AI Catalog để Admin bật hoặc tắt. Catalog hợp nhất các capability do dịch vụ và workflow khai báo khi khởi động. Ad Video gọi capability đồng bộ trước khi tạo lượt chạy. Bộ tiêu chí ở tầng LLM định nghĩa prompt, danh sách mã và vai trò hợp lệ. LLM slot phụ trách chọn model và giới hạn thời gian. Giao diện quyết định cách xử lý cảnh báo. [Luồng kiểm tra Ad Video](features/product-video/README.md#kiểm-tra-ảnh-trước-khi-tạo-video)

## Căn chỉnh lời đọc với timeline (`align_audio`)

`align_audio` là năng lực media đã đăng ký ở worker, nhưng chưa có workflow nào được seed dùng nó. Bước này đưa track lời đọc từ `generate_speech` về đúng thời lượng đích `params.targetDurationSeconds`. Nếu không khớp được, bước thất bại thay vì xuất ra video lệch: một track ngắn hơn đích chỉ được đệm im lặng, một track dài hơn đích được tăng tốc, và lời đọc không bao giờ bị cắt đuôi.

`plan_alignment` là hàm thuần nhận hai số thực (thời lượng lời đọc, thời lượng đích) và trả về `(tempo, pad)`. Mọi quy tắc đệm và tăng tốc được quyết định ở hàm này và kiểm thử bằng fixture, không nằm ngầm trong cờ của ffmpeg. `handle` chỉ dựng đồ thị bộ lọc từ cặp kết quả. Đệm nằm ở tham số `apad` và tăng tốc nằm ở `atempo`.

| ID | Quy tắc | Nơi thể hiện |
|---|---|---|
| `R-ALIGN-1` | `align_audio` là năng lực media thuộc tập đóng, có thể bị từ chối như các năng lực khác; năng lực không biết bị từ chối, không được gán mặc định. | [`MediaCapability.ALIGN_AUDIO`](../backend/modules/media/src/main/java/com/flowcortex/media/api/MediaCapability.java), [`registry.py`](../worker/src/flowcortex_worker/handlers/registry.py) |
| `R-ALIGN-2` | Tập năng lực có một nguồn sự thật duy nhất là JSON Schema. Model Python được sinh lại từ schema, không sửa tay. | [`media-job.schema.json`](../contracts/media-job.schema.json), [`gen_contracts.sh`](../worker/scripts/gen_contracts.sh) |
| `R-ALIGN-3` | Quyết định đệm và tempo nằm trong một hàm thuần. | [`align_audio.py`](../worker/src/flowcortex_worker/handlers/align_audio.py) · [`test_align_audio.py`](../worker/tests/test_align_audio.py) |
| `R-ALIGN-4` | Track ngắn hơn đích được đệm im lặng, không được kéo giãn thời gian, vì kéo giãn làm hỏng giọng đọc. `plan_alignment` trả `tempo == 1.0`. | `test_speech_shorter_than_target_is_padded_not_stretched` |
| `R-ALIGN-5` | Track dài hơn đích được tăng tốc trong giới hạn, không bao giờ bị cắt, vì cắt đuôi làm mất một đoạn lời. `tempo = speech / target`. | `test_speech_longer_than_target_is_sped_up_never_truncated` |
| `R-ALIGN-6` | Cần đệm vượt `MAX_PAD_RATIO` hoặc cần tăng tốc vượt `MAX_SPEEDUP` thì bước thất bại vĩnh viễn với mã riêng `audio_alignment_out_of_range`, không xuất video lệch. | `test_padding_beyond_the_relative_cap_is_refused_as_silence`, `test_a_speed_up_beyond_the_limit_is_a_permanent_error` |
| `R-ALIGN-7` | Tổng mức tăng tốc tối đa là 1.5 lần (`MAX_SPEEDUP = 1.5`), vì nói nhanh hơn thì khó nghe. Mức này nằm trong một lần dùng `atempo` (0.5–2.0), nên không cần nối chuỗi bộ lọc. | `test_a_speed_up_up_to_the_limit_is_planned_as_is` |
| `R-ALIGN-8` | Bước xuất `alignment-manifest.json` ghi thời lượng nguồn, thời lượng đích, tempo và phần đệm. Nội dung manifest bằng `data` của kết quả. | `test_padded_speech_meets_the_target_duration` |
| `R-ALIGN-9` | Bước từ chối thiếu thời lượng đích, sai profile (`vi_voice_v1`) hoặc đầu vào khác đúng một khóa `speech` bằng `contract_violation` ngay tại biên hợp đồng. | `test_a_missing_target_duration_is_a_contract_violation`, `test_the_wrong_profile_is_refused`, `test_a_missing_speech_input_is_a_contract_violation` |
| `R-ALIGN-10` | Mã lỗi mới được khai báo ở nguồn trong cùng thay đổi: `ErrorCode` ở Python và `MediaErrorCode` trong `media-result.schema.json`. Nếu chỉ sửa một nơi, worker phát ra kết quả mà hợp đồng của chính nó từ chối. | [`errors.py`](../worker/src/flowcortex_worker/errors.py), [`media-result.schema.json`](../contracts/media-result.schema.json) |

Giới hạn đệm là tương đối, không tuyệt đối. `MAX_PAD_RATIO = 1.25` so với thời lượng lời đọc: phần im lặng được thêm không được vượt 1.25 lần phần lời đọc đứng trước nó. Một ngưỡng tuyệt đối không dùng được. Từng thử giới hạn 0.5 giây, nhưng track 4 giây với đích 6 giây cần đệm 2 giây, nên một quảng cáo ngắn bình thường bị từ chối. Ngoài ra số giây cố định có nghĩa khác nhau giữa clip 15 giây và clip 2 giây. Vượt giới hạn tương đối thì track quá thưa để căn chỉnh, và lượt chạy cần quay lại bước duyệt thay vì xuất video có nhiều giây im lặng.

Đồ thị bộ lọc không dùng `atrim`. `apad` đã đưa đuôi track về đúng thời lượng đích, còn `atrim` cắt phần lời đọc vừa được đệm thêm, làm ra tệp 2 giây thay vì 6 giây. ffmpeg vẫn thoát với mã 0 và ghi tệp WAV hợp lệ nhưng sai độ dài, nên unit test không bắt được. Các test của handler đo tệp đầu ra bằng `ffprobe` thay vì tin mã thoát. Năng lực này được tính giá 50 credit mỗi yêu cầu trong [rate card](../backend/boot/app/src/main/resources/db/migration/V2026.11.10.100__rate_card.sql) (`V2026.11.10.100`; `V2026.11.11.292` ghi lại cùng mức giá khi thêm `separate_audio`).

## Nghe lại một câu thoại (`hear_speech`)

`hear_speech` nghe một file tiếng ngắn bằng tiếng Việt hoặc tiếng Anh và trả về các từ nghe được kèm thời điểm, để máy chủ so với lời đã viết. [Xưởng Phim](features/film-studio/README.md#nghe-thử-lời-đọc) gọi nó cho mỗi câu vừa đọc xong.

| Quy tắc | Nơi thể hiện |
|---|---|
| Đúng một đầu vào `audio`, tham số `language` là `vi` hoặc `en`. Kết quả là `{"words":[{"word","startMs","endMs"}]}`, không ghi file. Không nghe thấy gì vẫn là thành công, danh sách trống. | [`hear_speech.py`](../worker/src/flowcortex_worker/handlers/hear_speech.py) · [`test_hear_speech.py`](../worker/tests/test_hear_speech.py) |
| Bộ nhận dạng lọc phần không có tiếng nói và không bao giờ được cho biết lời đã viết. Không từ nào nghe được nằm trong log hoặc thông báo lỗi. | `hear_speech.py`, [`speech.py`](../worker/src/flowcortex_worker/speech.py) |
| File dài hơn 60 giây bị từ chối trước khi chạy mô hình: một câu thoại có tối đa 240 ký tự. Bộ nhận dạng hỏng thì được thử lại; file không giải mã được thì không. | `hear_speech.py` |
| Miễn phí: giá 0, không ghi sổ điểm, và lượt chạy của một phim vẫn bắt đầu khi thành viên đã hết điểm. Vì vậy chỉ lượt chạy do máy chủ tạo được dùng: trình soạn không liệt kê, và quy trình của thành viên nêu bước này bị từ chối khi lưu, nhập hoặc khôi phục phiên bản. | [`StepTypesView.NEVER_SAVED`](../backend/modules/workflow/src/main/java/com/flowcortex/workflow/application/StepTypesView.java), [`KnownStepTypes`](../backend/modules/workflow/src/main/java/com/flowcortex/workflow/application/KnownStepTypes.java) |
| Chỉ dịch vụ `audio-worker` chạy bước này, tối đa 2 phút (`FLOWCORTEX_MEDIA_MAX_RUNTIME_HEAR_SPEECH`). Triển khai worker trước backend: worker cũ từ chối bước này. | [`docker-compose.yml`](../docker-compose.yml), [`worker/README.md`](../worker/README.md) |

## Xem vài khung hình của một clip (`clip_frames`)

`clip_frames` lấy từ 2 đến 6 khung hình của một clip và xếp chúng thành một hình, để một mô hình xem clip. Xưởng Phim dùng nó khi chủ phim bấm soát cảnh ([Soát cảnh](features/film-studio/README.md#soát-cảnh)).

| Quy tắc | Nơi thể hiện |
|---|---|
| Đúng một đầu vào `video`, tham số `atMs` là 2 đến 6 số nguyên tăng dần (mili giây). Kết quả là `{"frames": n}` và file `frames.jpg`. | [`clip_frames.py`](../worker/src/flowcortex_worker/handlers/clip_frames.py) · [`test_clip_frames.py`](../worker/tests/test_clip_frames.py) |
| Mỗi khung hình bằng nửa cỡ clip, cách nhau bằng dải xám trơn 24 px. Không có chữ, số hay thời điểm nào trên hình, vì mô hình sẽ tưởng đó là lỗi của clip. Clip ngang xếp hai cột, clip dọc xếp một hàng, đọc từ trái sang phải rồi xuống dòng; chỗ trống cuối cùng có màu của dải. | `clip_frames.py` |
| Dưới 2 khung hình vẫn là thành công, không có file: clip hỏng, chỉ có tiếng, hoặc ngắn hơn các thời điểm đã hỏi. Mọi trục trặc khác (file quá lớn, công cụ bị dừng, hết bộ nhớ, hết giờ) làm lượt chạy thất bại. Nhờ vậy «clip không có hình» không lẫn với «chưa xem được». | `clip_frames.py` |
| Miễn phí và chỉ máy chủ được dùng, như `hear_speech`. | [`StepTypesView.NEVER_SAVED`](../backend/modules/workflow/src/main/java/com/flowcortex/workflow/application/StepTypesView.java) |
| Dịch vụ `worker` chạy bước này ở hàng chờ mặc định, tối đa 2 phút (`FLOWCORTEX_MEDIA_MAX_RUNTIME_CLIP_FRAMES`). Triển khai worker trước backend: worker cũ từ chối bước này. | [`docker-compose.yml`](../docker-compose.yml), [`worker/README.md`](../worker/README.md) |
