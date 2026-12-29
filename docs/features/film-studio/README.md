# Xưởng Phim

Thành viên viết một câu chuyện, xem bảng phân cảnh, đồng ý giá rồi nhận một phim ngắn có lời thoại, theo phong cách và khung hình đã chọn. Tính năng nằm sau công tắc `filmStudio` (`FLOWCORTEX_FILM_ENABLED`), mặc định tắt.

## Sơ đồ

![Use case Xưởng Phim](diagrams/images/use-case.svg)

[Nguồn PlantUML](diagrams/source/use-case.puml)

![Activity Xưởng Phim](diagrams/images/activity.svg)

[Nguồn PlantUML](diagrams/source/activity.puml)

## UC-FS-01 — Từ câu chuyện tới phim

- **Tác nhân** — Thành viên đã đăng nhập.
- **Điều kiện trước** — Công tắc bật. Khi tắt, menu không có mục, địa chỉ `/films` và `/films/{id}` chỉ hiện một câu, mọi API phim từ chối và không tạo gì. Việc đang làm dở vẫn chạy tiếp.
- **Luồng chính** — Ở `/films` thành viên viết câu chuyện (hoặc chọn một trong bốn truyện gợi ý) và bấm nút có giá ước tính. Hệ thống viết kịch bản, vẽ nhân vật, bối cảnh, hình các cảnh và đọc lời thoại. Trang `/films/{id}` hiện bảng phân cảnh kèm giá phần còn lại và số dư. Thành viên bấm quay. Các clip được quay song song, sau đó được hoàn thiện thành một phim có phụ đề để xem và tải.
- **Phong cách** — Hoạt hình 3D (mặc định), minh hoạ 2D, tranh dân gian và người đóng; hai phong cách sau ghi «Thử nghiệm». Lời mô tả của phong cách đứng đầu mỗi lời dựng ảnh nhân vật, bối cảnh và hình cảnh, và người viết kịch bản được cho biết phong cách. Ô chọn mở ra các hình nhỏ; phím mũi tên chuyển giữa các hình, Enter chọn, Escape đóng. Chưa đo được tranh dân gian và người đóng ra hình thế nào, hay nhà cung cấp ảnh từ chối người thật thường xuyên đến đâu.
- **Khung hình** — Ngang 16:9 (mặc định) hoặc dọc 9:16. Phim dọc có bối cảnh, hình cảnh, clip, phim ghép và phụ đề theo khung dọc; ảnh mẫu nhân vật luôn là 16:9. Phong cách và khung hình không đổi giá. Trên trang phim, trình phát dọc cao nhất 70% màn hình và dải cảnh hiện ảnh dọc.
- **Lời của thành viên trong lời dựng** — Câu chuyện, ghi chú và lời yêu cầu đổi hình nằm giữa `<<<` và `>>>`. Khi dựng lời gửi mô hình, mọi dãy ba dấu `<` hoặc `>` trở lên trong các lời đó được thay bằng một dấu cách; lời đã lưu giữ nguyên.
- **Ảnh tham khảo** — Tối đa 6 ảnh JPEG, PNG hoặc WebP. Trang thu ảnh về cạnh dài 1.536 px và tải lên ngay khi chọn; tên file của thành viên không được gửi đi. Máy chủ kiểm tra từng ảnh (tối đa 25 triệu điểm ảnh) và nhận tối đa 12 MB cộng lại. Người viết kịch bản nhận các ảnh có đánh số và nêu nhân vật hoặc bối cảnh nào vẽ theo ảnh nào; số không có thật bị bỏ và phần đó được vẽ từ lời. Bước duyệt kịch bản không nhận ảnh và không đổi được lựa chọn này. Ảnh chỉ đi vào ảnh mẫu nhân vật và bối cảnh, không vào hình cảnh; làm lại vẫn dùng đúng ảnh đó. Ảnh không đổi giá.
- **Nhân vật đã lưu** — Thành viên có ít nhất một nhân vật kèm ảnh chân dung trong thư viện thấy nút «Nhân vật đã lưu» cạnh «Ảnh tham khảo» và chọn tối đa 4. Trang chỉ đưa ra 100 nhân vật được sửa gần nhất. Ảnh chân dung đầu tiên còn dùng được là ảnh của nhân vật; giới hạn 12 MB tính chung với ảnh tham khảo, và ảnh chân dung không được thu nhỏ. Chỉ nhận nhân vật trong không gian cá nhân của chính thành viên: của người khác, của không gian chung, đã xóa hay không có ảnh dùng được đều bị từ chối bằng cùng một câu nêu số thứ tự, trước khi có bản sao nào. Người viết kịch bản nhận tên và mô tả như lời của thành viên và phải cho từng nhân vật vào ít nhất một cảnh, vẽ theo ảnh của nhân vật; bước duyệt không được bỏ nhân vật đó. Thiếu một nhân vật thì kịch bản được viết lại một lần, vẫn thiếu thì phim báo lỗi kịch bản. Nhân vật không đổi giá. Sửa hay xóa nhân vật sau đó không làm đổi phim.
- **Người thật** — Có ảnh hoặc nhân vật đã lưu thì phải trả lời «Có ảnh nào chụp người thật không?». Trả lời «Có» thì chọn các ảnh đó và xác nhận được phép dùng hình ảnh, người trong ảnh đã đủ 18 tuổi. Thiếu câu trả lời hoặc xác nhận thì bị từ chối (422) trước khi có bản sao nào. Thêm ảnh hoặc nhân vật thì phải trả lời lại. **Không ai kiểm tra câu trả lời «Không có» có đúng hay không:** hệ thống chỉ hỏi và lưu lời xác nhận, không nhận diện người trong ảnh. Lời xác nhận được giữ cả khi phim đã xóa vĩnh viễn; hiện chưa có chức năng xóa tài khoản nào xóa nó.
- **Bản sao của phim** — Phim giữ bản sao riêng của từng ảnh, kể cả ảnh của nhân vật đã lưu, nên thành viên xóa ảnh gốc cũng không ảnh hưởng. Bản sao được ghi trước khi lưu phim ở dạng tự hết hạn sau một ngày, và chỉ được giữ lâu dài khi phim đã lưu, trước khi viết kịch bản. Kho file không trả lời thì hệ thống thử lại; bản sao đã mất thì phim báo lỗi `pictures_gone`.
- **Nhạc của thành viên** — Nút «Nhạc của bạn» nhận một file MP3, WAV hoặc M4A, tối đa bằng giới hạn âm thanh của mọi lần tải lên; chọn file khác thì thay file cũ. File được tải lên ngay khi chọn, nút bắt đầu chờ tới khi tải xong, bỏ file giữa chừng thì dừng tải. Trang hiện tên file và câu «Bạn cần có quyền dùng bản nhạc này.»; tên file không được gửi đi, lưu hay ghi log. Máy chủ xem loại, cỡ và những byte đầu của file trước khi sao bất cứ thứ gì, rồi xem lại bản sao: không phải âm thanh, đã mất hoặc của người khác thì từ chối (422 `FILM_MUSIC`) và không có phim. Phim giữ bản sao riêng như với ảnh. Nhạc này thắng bộ nhạc của sản phẩm: phim không được gán bản nào, kể cả khi file bị mất sau đó. Nhạc không đổi giá.
- **Câu chuyện, ảnh và nhân vật được gửi ra ngoài** — Kịch bản và hình do nhà cung cấp mô hình bên ngoài thực hiện. Trang bắt đầu nói rõ điều này.
- **Giá** — Nút bắt đầu ghi giá dự kiến của bảng phân cảnh và gửi kèm mức cao nhất làm trần. Phim chỉ quay khi thành viên bấm đúng giá đang hiện. Giá đổi thì trang hiện giá mới và chờ bấm lại. Chưa biết giá thì nút quay không bấm được và nói lý do.
- **Bấm một lần** — Mỗi lần gửi có một khóa. Khi mất phản hồi của lệnh tạo phim, trang tự gửi lại đúng một lần với cùng nội dung và khóa: máy chủ trả về phim đầu tiên nên không tạo và không tính điểm lần hai. Nếu vẫn mất, trang mới báo lỗi. Câu chuyện, phong cách hoặc khung hình đã đổi sau đó không làm mất phim đầu: trang gửi lại lần bấm cũ trước, có phim thì mở phim đó. Ảnh, nhân vật đã lưu, câu trả lời về người thật hoặc nhạc đã đổi thì trang chỉ hỏi phim của khóa cũ, không gửi lại ảnh, nhân vật hay nhạc đã rút. Khóa mới sau khi thành công hoặc khi câu chuyện, phong cách, khung hình, ảnh, nhân vật, câu trả lời về người thật hay nhạc đổi. Trang không tự gửi lại lệnh tốn điểm trên trang phim; khi mất phản hồi của lệnh đó, trang đọc lại phim rồi mới báo lỗi.
- **Bảng giá** — Trước khi quay, giá làm tiếp bảng phân cảnh được gọi đúng là phần còn lại của bảng phân cảnh, giá quay tính riêng. Giá quay được tách thành phần clip (số cảnh, số giây) và phần hoàn thiện khi máy chủ cho biết cả hai. Chỉ nói «hơn mức đã đồng ý» khi có mức trần và giá vượt mức đó.
- **Phát bảng phân cảnh** — Miễn phí, không bắt đầu lượt chạy nào. Mỗi câu phát theo độ dài của nó: câu đầu sau 0,25 giây, các câu cách nhau 0,2 giây, cảnh còn 0,4 giây sau câu cuối và kéo dài đủ cho các câu, nên bảng phân cảnh có thể dài hơn phim (phim đọc nhanh hơn, tối đa 1,2 lần, và giữ độ dài cảnh). Câu chưa có tiếng hiện trong 1,5 giây hoặc số ký tự chia 14, lấy số lớn hơn. Khi có tiếng, tiếng của câu dẫn thời gian: tiếng tải chậm thì hình và chữ chờ, tối đa 3 giây. Một câu khác được đọc lại trong lúc phát thì bảng vẫn ở đúng chỗ đang nghe; chính câu đang phát được đọc lại thì phát lại từ đầu câu.
- **Chữ trên bảng phân cảnh** — Hiện phần đang được đọc, tối đa 8 âm tiết, sau tên người nói; cách chia giống phụ đề của phim (phim chỉ chứa 7 âm tiết, phim dọc 5). Phần cuối ở lại tới câu sau. Trình đọc màn hình nhận cả câu một lần.
- **Nhạc trên bảng phân cảnh** — Trường `musicUrl` của phim là liên kết trong ngày tới bản nhạc của bộ hoặc nhạc của thành viên; không có nhạc hay không ký được thì để trống và phim vẫn đọc được. Phim mẫu và danh sách phim không có liên kết này. Khi phát cả bảng, nhạc lặp lại, nhỏ hơn lời 16 dB, đi theo thanh tua và tắt dần trong 0,5 giây cuối. Xem riêng một cảnh thì không có nhạc; file không tải được thì im lặng; trình duyệt không cho trang đặt âm lượng (iPhone) thì bỏ nhạc để không lấn lời.
- **Một nguồn tiếng** — Bảng phân cảnh, clip và câu nghe riêng dừng lẫn nhau, kể cả khi bảng được bật tiếng lại lúc đang phát; lời và nhạc của bảng thì phát cùng nhau. Bảng đang có tiếng cũng dừng khi trang bị ẩn.
- **Làm song song** — Mỗi phần được bắt đầu khi nguồn của nó đã xong: mỗi phim cùng lúc tối đa 4 nhân vật, 4 bối cảnh, 8 hình cảnh, 3 lời thoại và 6 clip.
- **Lỗi** — Một phần lỗi không dừng các phần khác. Phần của bảng phân cảnh được tự làm lại một lần; clip không bao giờ tự quay lại. Phần dựng từ phần lỗi thì chờ. Thiếu điểm, giá tăng hoặc không khởi động được lượt chạy thì không bắt đầu thêm phần mới. Khi phim nghỉ vì lỗi, trang nêu lý do một lần phía trên trình phát, giữ mọi phần đã làm và cho làm tiếp mọi phần lỗi trong một lần bấm, với giá phần còn lại. Cảnh lỗi có màu và biểu tượng lỗi trong dải cảnh; trang mở sẵn cảnh lỗi đầu tiên nếu thành viên chưa chọn cảnh khác.
- **Hoàn thiện phim** — Bốn bước, mỗi bước một lượt chạy và một lần trừ điểm: đặt lời thoại lên một rãnh tiếng và nối các clip đã cắt đúng độ dài cảnh, bỏ tiếng của clip (hai bước này chạy song song), rồi trộn rãnh tiếng vào phim đã nối, rồi ghi phụ đề. Bước lỗi được hoàn điểm; làm tiếp chỉ trả cho bước lỗi và bước chưa chạy. Giọng đọc được đưa về -16 LUFS (chỉnh trong khoảng -20 đến +12 dB), cả khi không có nhạc. Phụ đề luôn có: chữ của lần đọc đang dùng, thời gian chia theo âm tiết trong từng câu (không nghe lại tiếng), chữ trắng đậm, viền tối, nhỏ, ở đáy với lề lớn, tối đa 7 âm tiết một dòng (phim dọc: 5 âm tiết, cỡ chữ 3,1% chiều cao), không tô từng chữ; không dòng nào chứa lời của hai câu. Phim bắt đầu trước khi có bốn bước giữ hai bước (rãnh tiếng và ghép), giá cũ và không có phụ đề.
- **Nhạc nền** — Kịch bản nêu một trong sáu tâm trạng (vui tươi, ấm áp, êm dịu, hồi hộp, buồn, phiêu lưu); thiếu hoặc lạ thì tính là êm dịu. Khi lưu kịch bản, phim có bốn bước được gán một lần một bản nhạc của tâm trạng đó trong bộ nhạc của sản phẩm, chọn theo mã phim; làm tiếp hay bộ nhạc thêm bài đều không đổi bản đã gán. Nhạc lặp lại cho đủ phim, nhỏ đi khi có giọng đọc và tắt dần trong 2 giây cuối. Trước khi trộn, máy chủ kiểm tra file còn trong kho: file không còn (hoặc kho từ chối cho đọc) hay bản đã bị bỏ khỏi bộ thì phim bỏ nhạc và làm tiếp; kho tạm thời không liên lạc được thì thử lại. Nhạc của thành viên được lặp, giảm âm lượng, kiểm tra và bỏ theo đúng cách đó; đã bỏ thì không hỏi lại. Nhạc không đọc được độ dài hoặc độ to thì phim chỉ có giọng đọc. Nhạc không tốn điểm và không đổi giá hoàn thiện. Phim bắt đầu trước đó không có nhạc. Trước khi bấm quay, bảng giá nói tâm trạng nhạc, «nhạc của bạn» hoặc «Phim này sẽ không có nhạc nền.». Bộ nhạc hiện còn trống. Mỗi mục trong `film/music-tracks.json` phải ghi mô hình, phiên bản, giấy phép, ngày và mô tả đã dùng để tạo; file nằm ở `content/film-music/` của kho.
- **Giới hạn độ dài** — Tổng số giây theo kịch bản trên 170 thì lệnh quay bị từ chối (409 `FILM_TOO_LONG`, nêu số giây và giới hạn) trước khi hỏi giá.
- **Quay lại một cảnh lỗi** — Được ngay cả khi cảnh khác đang quay, với giá của riêng clip đó; tổng giá đã đồng ý không đổi vì lần lỗi đã được hoàn điểm. Khi không còn thiếu clip nào, phim tự ghép trong mức đã đồng ý.
- **Chờ lượt** — Giới hạn chung của mọi phim hết chỗ thì phim chờ và tự chạy tiếp; phim chờ lâu nhất được trước, mỗi lượt một hình hoặc một clip.
- **Máy chủ khởi động lại** — Trong 120 giây đầu sau khi một máy chủ khởi động, hệ thống không đóng bước nào vì im lặng, để kết quả đang chờ được đọc trước.
- **Ảnh chờ của video** — Trước khi phát, phim hoàn chỉnh hiện hình cảnh đầu, clip hiện hình của cảnh đó.
- **Cập nhật** — Trang đọc lại phim mỗi 4 giây trong khi phim chưa xong, còn phần đang làm hoặc còn câu đang được nghe thử, không đọc khi tab bị ẩn, và ngừng khi phim đã xong hoặc đã lỗi. Đọc lại không làm video hay tiếng đang phát bắt đầu lại.

### Sửa bảng phân cảnh

Trước khi bấm quay, chủ phim làm lại được từng hình cảnh hoặc từng lời thoại, sửa lời một câu và đổi giọng một người nói.

- **Làm lại** — Hình cảnh nhận thêm ghi chú tối đa 300 ký tự; không gửi ghi chú thì giữ ghi chú đang dùng, gửi ghi chú trống thì về mô tả đầu tiên. Lời thoại không nhận ghi chú (422). «Đọc lại» với lời không đổi luôn được mời.
- **Sửa lời** — Lời được làm sạch như lời của kịch bản (bỏ ngoặc vuông, một dòng, tối đa 240 ký tự). Lời trống hoặc chỉ khác hoa thường và khoảng trắng thừa bị từ chối (422).
- **Đổi giọng** — Mọi câu của người nói đang có giọng khác được đọc lại trong một lần bấm, một giá.
- **Giá và chống bấm lặp** — Giá của phần được làm lại nằm ở `retryCredits` của hình hoặc tiếng. Mỗi lệnh làm lại và sửa lời gửi số lần làm trang đang thấy (`tries`); số khác thì 409, nên bấm lại sau khi mất phản hồi không tốn thêm điểm. Phần đang làm: `FILM_ITEM_RUNNING`; không được mời: `FILM_ACTION_NOT_OFFERED`; giá đổi: `FILM_PRICE_CHANGED` kèm giá; sau 5 lần ghi trượt vì phim vừa đổi: `FILM_BUSY`.
- **Kết quả cũ** — Kết quả mới thay kết quả cũ. Làm lại bị lỗi thì kết quả cũ vẫn dùng, lý do nằm ở phần đó (`failureCode` trên phần `DONE`) và phim vẫn quay được. Thiếu điểm, giá tăng hoặc không khởi động được thì các phần đã có kết quả đang chờ làm lại cũng được bỏ, không tốn điểm.
- **Trong lúc làm lại** — Phim giữ trạng thái `STORYBOARD`, chưa mời quay. Lệnh quay và lệnh sửa chỉ được lưu khi phim còn đúng như lúc đọc, nên không có clip nào mở trên hình đang bị thay.
- **Sau khi bấm quay** — Khi việc quay đang nghỉ, vẫn vẽ lại được hình của cảnh chưa có clip và làm lại, sửa lời, đổi giọng được câu thoại khi phim chưa có rãnh tiếng. Nhân vật, bối cảnh và diện mạo thì không. Phần sửa được làm trước, tính vào giá bảng phân cảnh; trong lúc đó không clip nào bắt đầu và phim ở trạng thái `STORYBOARD`. Xong thì phim mời đúng những gì đã mời trước đó, tổng giá quay giữ nguyên. Đang quay hoặc đang ghép thì mọi lệnh sửa bị từ chối. Phim đã xong thì theo mục dưới.

### Nghe thử lời đọc

Mỗi câu vừa đọc xong được máy nghe lại một lần, miễn phí, để tìm câu thừa hoặc thiếu chữ. Kết quả nằm ở `check` của câu. Không hình, clip, bước hoàn thiện, giá hay lệnh bấm nào chờ việc này.

- **Khi nào** — Ngay khi có tiếng, song song với mọi việc khác, mỗi phim tối đa 3 câu cùng lúc. Chỉ nghe tiếng đang dùng của câu. Kết quả ở lại với tiếng đó; câu được đọc lại thì tiếng mới được nghe.
- **So sánh** — Không kể hoa thường, dấu câu và cách đặt dấu; một bên viết số bằng chữ số thì số đó là một từ ở cả hai bên. Hai bên cùng viết chữ thì so từng chữ, vì «không», «ba», «năm» cũng là từ thường. Thừa cộng thiếu từ 2 chữ là `BAD`. Không nghe thấy gì, nghe được dưới nửa số chữ, hoặc câu một, hai chữ mà có khác thì `UNKNOWN`. Một chữ hoặc một thanh bị đọc sai không được phát hiện.
- **Câu nghe chưa ổn** — Chỉ được đánh dấu, tại câu và trong dải cảnh. Máy chủ không tự đọc lại, không bớt chữ, giá quay không đổi. Chủ phim nghe thử rồi dùng «Đọc lại» hoặc «Sửa lời» có sẵn. Trong lúc đọc lại, dấu cũ không hiện; đọc lại bị lỗi thì tiếng cũ trở lại cùng kết quả của nó.
- **Không nghe được** — Quá 10 phút, bị lỗi, hoặc không có máy nghe thì `UNKNOWN`, không bao giờ là `GOOD`. Khi một câu của phim đã quá giờ, các câu còn chờ quá 10 phút cũng là `UNKNOWN` và không được thử nữa.
- **Giới hạn** — Máy chủ dừng đúng lúc phim vừa nghỉ mà câu cuối chưa kịp xếp hàng thì câu đó không nói gì cho tới lần phim chạy tiếp.
- **Phim đã xong** — Dấu không làm phim thành bản cũ và không mời dựng lại. Phim xong trước khi có tính năng này chỉ nghe câu được đọc sau đó; các câu khác không nói gì. Phim xong trong lúc các câu đang được nghe thì nghe nốt.
- **Thùng rác** — Không bắt đầu nghe câu nào; câu đang nghe thì kết thúc và không chặn xóa vĩnh viễn.
- **Tắt đi** — `FLOWCORTEX_FILM_HEAR_LINES=false` cho máy nhỏ: mô hình nghe chiếm khoảng 700 MB trong lúc chạy ở `audio-worker`. Khi tắt, câu mới không được nghe và không nói gì; phim vẫn được làm như thường.
- **Triển khai** — `audio-worker` cần năng lực `hear_speech` trước máy chủ; worker cũ từ chối thì câu là `UNKNOWN`.
- **Riêng tư** — Các từ nghe được chỉ nằm trong cơ sở dữ liệu, không ra trang, nhật ký hay phim mẫu.

### Quay thêm và chọn lần quay

Khi phim đã xong, chủ phim quay thêm được từng cảnh hoặc nhiều cảnh trong một lần bấm. Mọi lần quay đã xong của một cảnh đều được giữ và xem lại được.

- **Quay thêm** — `POST /api/v1/films/{id}/scenes/reshoot` nhận danh sách cảnh, mỗi cảnh kèm `after` là số lần làm trang đang thấy (`clip.tries`) và chỉ dẫn, cùng giá của tất cả. Mỗi cảnh là một lượt chạy và một lần trừ điểm. Một cảnh lạ, chưa quay, bị nêu hai lần hoặc có `after` cũ thì cả lệnh bị từ chối và không trừ điểm; danh sách trống cũng vậy. Cảnh đang quay thì 409 `FILM_ITEM_RUNNING`, cảnh khác vẫn quay được.
- **Chỉ dẫn** — Tối đa 300 ký tự. Không gửi thì giữ chỉ dẫn của clip đang dùng, gửi trống thì bỏ. Clip mới mở từ đúng hình mà clip đang dùng đã mở.
- **Clip đang dùng** — Clip mới tự được dùng khi quay xong, cả khi không ai mở trang. Khi có nhiều lần quay, lần được yêu cầu sau cùng được dùng, không phải lần xong sau cùng.
- **Chọn lại** — `PUT /api/v1/films/{id}/scenes/{sceneId}/take` đặt một lần quay đã xong làm clip đang dùng, không trừ điểm. Lần quay đang chờ hoặc đang chạy lúc đó không tự thay lựa chọn; clip đang quay vẫn quay xong và được tính điểm. Bị từ chối khi phim ở Thùng rác hoặc khi một bước hoàn thiện đang chờ hay đang chạy.
- **Lỗi** — Clip lỗi được hoàn điểm, clip đang dùng ở lại, `clip.failureCode` giữ lý do và cảnh được mời quay lại.
- **Làm cùng lúc** — Clip và câu thoại của phim đã xong được làm song song, mỗi loại trong tổng giá đã đồng ý của nó. Clip đang dùng khác với clip trong phim thì phim được mời dựng lại; đặt lại đúng clip của phim thì không mời gì.
- **Phim dừng khi hoàn thiện** — Phim đã quay đủ cảnh và dừng vì một bước hoàn thiện lỗi vẫn chọn lại lần quay được. Quay thêm được khi phần còn lại nằm trong giá đã đồng ý. Bấm làm tiếp thì phim được ghép với clip đang dùng, theo giá đang hiện. Phim dừng vì lý do khác thì phải bấm làm tiếp trước.
- **Thùng rác** — Xóa phim bỏ các lần quay chưa bắt đầu và giá đã đồng ý, giữ các lần quay và lựa chọn. Khôi phục không tự chạy gì.
- **Triển khai** — Mọi máy chủ phải chạy phiên bản này trước khi bật công tắc `filmStudio`. Máy chủ cũ không đọc `film_take.chosen_over` nên sẽ dùng clip mới nhất thay cho clip được chọn.

### Soát cảnh

Chủ phim của một phim đã xong bấm để một mô hình AI xem 4 khung hình của mỗi clip đang dùng và nói clip nào có thể có lỗi. Miễn phí với thành viên; công ty trả tiền gọi mô hình. **Hiện mới có phần máy chủ,** trang phim chưa có nút.

- **Khi nào** — Chỉ khi chủ phim bấm (`POST /api/v1/films/{id}/checks`, trả 202 và phim). Không gì tự soát, kể cả clip vừa quay lại. Phim chưa xong thì 409 `FILM_ACTION_NOT_OFFERED`; mô hình không gọi được thì 503. `checkable` là số clip mà lần bấm sẽ soát; bằng 0 thì bấm không làm gì. Cảnh chữ không có clip nên không được soát.
- **Cách soát** — Lấy khung hình ở 10, 35, 60 và 85% của cảnh, rồi hỏi mô hình một lần kèm hình mở đầu của clip. Mô hình chỉ trả lời có hoặc không cho từng câu hỏi; máy chủ kết luận.
- **Kết quả** — Nằm ở `check` của từng lần quay: `CHECKING`, `CLEAR` (không thấy lỗi trong 4 khung hình), `PROBLEM` (có thể có lỗi), `UNKNOWN` (chưa soát được). `findings`: `EXTRA_PEOPLE` thừa người, `PANELS_OR_CUT` khung bị chia hoặc cảnh bị cắt, `PHOTOREAL_PERSON` người như ảnh chụp trong phim vẽ (không hỏi với phim người đóng), `DRAWN_TEXT` có chữ, `NO_PICTURE` clip không có hình. Chỉ câu trả lời đọc được và đủ của mô hình mới cho `CLEAR`; mọi trục trặc, và khung hình đen hoặc nhòe tới mức không nhìn ra gì, là `UNKNOWN`. `NO_PICTURE` do worker kết luận, không gọi mô hình.
- **Một clip soát một lần** — Kết quả ở lại với clip đó, kể cả khi clip được thay rồi dùng lại. Clip `UNKNOWN` được soát lại khi bấm, tối đa 3 lần tất cả. Hai lần bấm, hai trang hay hai máy chủ cùng lúc vẫn chỉ hỏi mô hình một lần; máy chủ dừng giữa chừng thì hỏi thêm nhiều nhất một lần. Quá 10 phút thì `UNKNOWN`.
- **Không đổi phim** — Soát không ghi vào phim hay lần làm nào, không giữ hay trừ điểm, không đổi giá, lời mời hay lần bấm đang chờ. Lượt chạy lấy khung hình được đồng ý ở giá 0: có giá thì bị từ chối.
- **Quay lại** — Clip đang dùng có thể có lỗi thì `direction` là chỉ dẫn viết sẵn cho lần quay sau: chỉ dẫn cũ của clip (khi đủ chỗ) và một câu cho mỗi lỗi. Câu do máy chủ viết theo ngôn ngữ của lời thoại, tối đa 300 ký tự, chỉ tả điều cần thấy và không nêu lỗi, vì mô hình quay vẽ cả điều được nhắc tới. Gửi đúng chữ đó ở lệnh quay thêm một lần, giá như thường. Không gì tự quay lại.
- **Giới hạn** — Mỗi phim 3 clip cùng lúc, mọi phim cộng lại 4 lần hỏi mô hình cùng lúc, mỗi thành viên 100 clip mỗi ngày theo giờ Việt Nam (cài đặt `film.check.per_day`, thấp nhất 21 là số cảnh nhiều nhất của một phim). Lần bấm vượt giới hạn ngày thì 429 `FILM_CHECKS_PER_DAY` kèm `limit` và `reopensAt`, không clip nào được soát. Mô hình: `FLOWCORTEX_FILM_SCENE_CHECK_MODELS`.
- **Thùng rác** — Phim trong Thùng rác không được soát; lượt đang soát mất, kết quả đã có thì ở lại. Khôi phục không tự soát, các clip đang soát dở coi như chưa từng hỏi. Số token đã trả vẫn được đếm, kể cả sau khi xóa vĩnh viễn. Token của câu trả lời bị nhà cung cấp chặn hoặc bị cổng gọi mô hình loại vì không dùng được thì không có trong `film_check_usage`, vì cổng này không trả về số đó.
- **Riêng tư** — Gửi tới nhà cung cấp mô hình: hình mở đầu, 4 khung hình, phong cách, diện mạo nhân vật, mô tả và chỉ dẫn của cảnh. Nhật ký chỉ có mã clip, mã kết quả và tên mô hình. Phim mẫu không nói gì về việc soát.
- **Triển khai** — `worker` cần năng lực `clip_frames` trước máy chủ; worker cũ từ chối thì clip là `UNKNOWN`. Chưa đo tỉ lệ báo nhầm trên clip thật.

### Trợ lý phim

Chủ phim hỏi về phim bằng lời của mình. Trợ lý trả lời và, khi điều mong muốn phải viết thành lời, đề xuất đúng lệnh bấm đang có trên trang. Miễn phí với thành viên; công ty trả tiền gọi mô hình.

- **Hỏi** — `POST /api/v1/films/{id}/assistant` nhận `question` (dài quá 600 ký tự thì cắt), `sceneId` nếu thành viên chọn một cảnh (cảnh lạ bị bỏ qua) và `earlier`, các lượt nói trước (8 lượt cuối, mỗi lượt 300 ký tự). Trả 200 với `reply` (tối đa 600 ký tự, chữ thường không liên kết), `proposals` (tối đa 3) và `dropped` khi có đề xuất bị bỏ. Máy chủ không lưu câu hỏi hay câu trả lời.
- **Đề xuất** — Có sáu loại: vẽ lại hình cảnh `PICTURE`, đổi diện mạo `LOOK` (không có `id` là mọi hình cảnh), sửa lời một câu `LINE`, thử một thay đổi trên cảnh đã quay `TRY`, quay lại một cảnh `CLIP`, đổi chữ trên cảnh chữ `CARD`. Mô hình chỉ chọn tên trong danh sách mà máy chủ lập từ đúng các trường trang phim dùng để vẽ nút; mã, số lần làm và giới hạn chữ do máy chủ điền. Mô hình được cho biết danh sách đó, không được cho biết giá.
- **Chữ của đề xuất** — `words` thay toàn bộ ghi chú đang dùng, nên mô hình được dặn viết lại cả phần cũ. Chữ trả về đã được làm sạch và cắt như lệnh bấm sẽ gửi; `null` là giữ ghi chú đang dùng. Cảnh lỗi của lần quay đầu không nhận chỉ dẫn.
- **Không gì tự chạy** — Hỏi không đổi phim, giá, sổ điểm hay `updated_at`. Đề xuất chỉ chạy khi thành viên bấm, qua cùng route, giá và lời từ chối như nút của trang.
- **Bị bỏ** — `NOT_OFFERED` ngoài danh sách, `NO_WORDS` thiếu chữ hoặc chữ không dùng được, `WORDS_LEFT_OUT` nút vẫn có nhưng không nhận chữ đã viết, `SAME_WORDS` trùng chữ đang dùng, `SAME_ITEM` trùng mục, `TOO_MANY` quá 3. Trang chỉ được biết là có phần bị bỏ; mã nằm trong nhật ký.
- **Giới hạn** — Mỗi thành viên 20 câu mỗi phút trên mọi máy chủ (429 `FILM_ASKS_PER_MINUTE`) và 100 câu mỗi ngày theo giờ Việt Nam (cài đặt `film.assistant.per_day`, 429 `FILM_ASKS_PER_DAY`), kèm `limit` và `reopensAt`. Câu hỏi được đếm trước khi gọi mô hình và vẫn tính khi không có trả lời; không đếm được thì không gọi.
- **Khi lỗi** — Câu trống thì 422 `FILM_QUESTION`. Mô hình chưa cấu hình được, chậm quá 20 giây, từ chối hoặc trả lời không đọc được thì 503 `FILM_ASSISTANT_UNAVAILABLE`, không tự hỏi lại. Mô hình: `FLOWCORTEX_FILM_ASSISTANT_MODELS`.
- **Riêng tư** — Gửi tới nhà cung cấp mô hình: câu hỏi, các lượt trước, tên phim, phong cách, tên nhân vật và bối cảnh, tóm tắt cảnh, lời thoại, ghi chú đang dùng và trạng thái từng phần. Không gửi câu chuyện gốc, ảnh, liên kết, số dư hay thông tin tài khoản. Mọi chữ nằm giữa các dấu mà chính nó không đóng được. Nhật ký chỉ có mã phim, tên mô hình, số token, loại đề xuất, mã bị bỏ và loại lỗi.
- **Trên trang** — Từ 1.180 px là một cột riêng, hẹp hơn là thẻ thứ tư «Trợ lý»; mỗi lúc chỉ ở một nơi, cuộc trò chuyện và câu đang gõ ở lại khi đổi nơi. Không có trong lúc làm bảng phân cảnh lần đầu và trên trang phim mẫu. Cảnh đang chọn được gửi kèm; chưa chọn cảnh nào thì hỏi về cả phim. Enter gửi, Shift+Enter xuống dòng, mỗi lúc một câu, chờ tối đa 30 giây.
- **Nút của đề xuất** — Trang tự vẽ nút từ phim đang hiện: cùng nhãn, giá, lệnh gửi và lời từ chối như nút có sẵn của trang; chữ sẽ gửi hiện đủ. Đổi chữ trên cảnh chữ ghi «Miễn phí». Đổi diện mạo của phim đã xong nói trước rằng hình vẽ thử đang có bị thay. Đề xuất không mang giá riêng.
- **Đề xuất được giữ** — `kind`, `id`, `words`, `after` và điều trang thấy lúc có trả lời: `finished` (phim đã xong chưa), tổng số lần vẽ mọi hình cảnh làm `after` của đổi mọi cảnh, và với đề xuất không có chữ thì ghi chú đang dùng làm `words` cùng dấu `kept`. Lệnh gửi đúng ghi chú đã hiện, trừ clip lỗi của lần quay đầu, vốn không nhận chỉ dẫn. Không giữ giá. Mục cũ thiếu `finished` hiện là đã đổi.
- **Trạng thái của đề xuất** — Tính từ phim mỗi lần hiện, không lưu. Cùng số lần làm và có giá: nút bấm được. Đang làm với đúng chữ đó: «Đang làm». Đã làm với đúng chữ đó: «Đã làm xong.» Đã làm với chữ khác, hoặc bị lỗi: «Mục này đã đổi từ lúc hỏi.» Còn lại: «Hiện chưa làm được.» Cảnh chữ không đếm số lần nên xét theo chữ; đổi mọi cảnh xét theo các hình chưa mang thay đổi đó và là đã đổi khi có hình được vẽ lại từ lúc hỏi. Đổi diện mạo đề xuất trước khi quay mà chưa bấm thì là đã đổi khi phim xong, vì lúc đó là lệnh khác với giá khác. Vẽ lại hình mà giữ ghi chú thì không còn ghi «Đã làm xong.» khi phim đã xong, vì lúc đó số lần vẽ tính cả hình vẽ thử. Trước khi quay, vẽ lại một cảnh vì lý do khác làm diện mạo đã đổi xong ghi «Đang làm» trong lúc vẽ.
- **Câu chưa có trả lời** — Ở lại trong cuộc trò chuyện với lý do và nút «Hỏi lại», cả sau khi tải lại trang; không tự hỏi lại. Hết lượt thì trang nói lúc nào hỏi lại được.
- **Giữ cuộc trò chuyện** — 60 mục cuối trong bộ nhớ của thẻ trình duyệt, theo tài khoản và phim. Mất khi đóng thẻ, đăng xuất hoặc tài khoản khác đăng nhập; mục hỏng bị bỏ.
- **Chưa đo** — Mô hình có chọn đúng nút và có giữ ghi chú cũ hay không.

### Vẽ thử một thay đổi

Khi phim đã xong, chủ phim xem một thay đổi trên hình của cảnh trước, ưng rồi mới quay lại cảnh từ hình đó.

- **Vẽ thử** — `POST /api/v1/films/{id}/scenes/{sceneId}/change` nhận thay đổi (tối đa 300 ký tự), `after` là số lần vẽ trang đang thấy (`picture.tries`) và giá một hình. Mỗi lần bấm vẽ đúng một hình, trừ điểm một lần, không quay clip nào; hai lần bấm cùng lúc chỉ có một hình. Ô trống bị từ chối (422). Phim chưa xong, cảnh lạ, cảnh đang vẽ hoặc đang quay, hoặc phim đang ghép thì từ chối (409), không trừ điểm.
- **Hình vẽ thử không tự được dùng** — Nó là một lần vẽ của hình cảnh có `made_with.preview`. Nó không làm gì thành bản cũ, không mời dựng lại, không thay hình của cảnh trên trang, trong danh sách phim hay trong phim mẫu. Thay đổi khác vẽ xong thì thay nó.
- **Vẽ từ đâu** — Từ hình mà clip đang dùng đã mở, rồi tới từng ảnh mẫu nhân vật và bối cảnh đang dùng mà hình đó chưa được vẽ theo. Tối đa 8 ảnh; khi công tắc bật, máy chủ không khởi động với mô hình ảnh nhận ít hơn.
- **Quay lại từ hình mới** — Lệnh quay thêm với `preview` là id của hình vẽ thử: đúng một clip, mở từ đúng hình đó. Hình không còn là hình vẽ thử hiện tại của cảnh, hoặc hình khác đang được vẽ, thì 409. Lần quay thêm sau đó giữ hình của clip đang dùng; đã đặt lại lần quay trước thì mở từ hình của lần đó. Hình hiện cho một cảnh đã quay luôn là hình của clip đang dùng.
- **Lỗi** — Hình vẽ thử lỗi được hoàn điểm, `preview.drawing.failureCode` giữ lý do và `preview.failedChange` giữ thay đổi đã lỗi để bấm lại; hình vẽ thử trước đó và hình đang dùng ở lại. Cảnh có clip mới hơn thì không báo lần lỗi đó nữa.
- **Diện mạo sau khi quay** — Lệnh đổi diện mạo của một nhân vật hoặc bối cảnh, một giá gồm ảnh mẫu và một hình vẽ thử cho mỗi cảnh có nó (`lookCredits`). Ảnh mẫu được vẽ trước; ảnh mẫu lỗi thì không trừ điểm và không vẽ gì sau nó. Không clip nào được quay; clip theo diện mạo cũ vẫn dùng. `newLooks` của một cảnh nêu các nhân vật và bối cảnh mà hình của cảnh chưa theo diện mạo đang dùng: hình vẽ thử sau đó ở cảnh này cũng theo diện mạo mới, và trang nói trước khi bấm. Cảnh chưa kịp vẽ (hết điểm giữa chừng) được nêu ở thẻ Vai và bối cảnh, và vẽ tiếp ở ô của chính cảnh đó. Phim mẫu cho xem diện mạo mà hình của phim đang theo, không cho xem diện mạo chỉ mới vẽ thử. Đổi cho mọi cảnh thì không còn sau khi quay.
- **Thùng rác** — Xóa phim bỏ các hình vẽ thử chưa bắt đầu và giữ các hình đã vẽ. Khôi phục không tự vẽ gì.
- **Triển khai** — Mọi máy chủ phải chạy phiên bản này trước khi bật công tắc `filmStudio`. Máy chủ cũ không đọc được phim đã có hình vẽ thử; phim chưa có thì vẫn đọc được.

### Cảnh chữ

Cảnh chữ là một hình vẽ phóng chậm với một dòng chữ ở giữa, không có người và không có clip. Mô hình viết kịch bản tự quyết định có dùng hay không; thành viên có thể xin trong ghi chú lúc bắt đầu, và sửa chữ miễn phí cho tới khi quay.

- **Là gì** — Một cảnh có `film_scene.card_text` (tối đa 60 ký tự, không trống). Phim dùng clip của cảnh có người và dùng hình của cảnh chữ.
- **Khi nào có** — Người viết được dặn chỉ dùng khi người xem dễ bỏ lỡ một bước nhảy thời gian hay nơi chốn; phim không cần có cảnh chữ. Trong câu trả lời, một cảnh có `cardText` là cảnh chữ; trường trống hoặc chỉ có khoảng trắng là cảnh có người.
- **Luật của kịch bản** — Tối đa 3 cảnh chữ, không ở đầu, không ở cuối, không liền nhau. Cảnh chữ dài 3 đến 8 giây và không nêu nhân vật nào. Chỉ người dẫn chuyện được đọc trên cảnh chữ, và khi đó cảnh dài ít nhất 4 giây. Người viết, người soát và bước kiểm tra dùng chung các số này; kịch bản sai luật được hỏi lại với tên luật, vẫn sai thì phim lỗi trước khi vẽ.
- **Chữ được kiểm tra trước khi vẽ** — Chữ được lưu đúng như phim sẽ hiện: ghép dấu, gộp khoảng trắng, bỏ ngoặc nhọn, gạch chéo ngược, biểu tượng cảm xúc và ký tự ẩn, theo cùng quy tắc với worker. Chữ bị từ chối khi có xuống dòng, không còn chữ cái hay chữ số nào, dài quá 60 ký tự sau khi làm sạch, hoặc có ký tự ngoài tập cho phép (chữ Việt, chữ cái tiếng Anh, chữ số, dấu câu thường). Tập này nằm trong `ScriptRules` và được đối chiếu với chính tệp phông của cảnh chữ và bảng độ rộng chữ của worker. Nhờ vậy bước ghép, diễn ra sau khi thành viên đã trả tiền clip, không lỗi vì chữ.
- **Giá** — Chỉ trả cho hình, như mọi hình cảnh, nên giá ước tính và giá cao nhất của bảng phân cảnh không đổi. Cảnh chữ không có giá clip, không quay lại, không vẽ thử, không vào hình vẽ thử của diện mạo; lệnh bấm cho nó bị từ chối (409 `FILM_ACTION_NOT_OFFERED`) và không trừ điểm. Số cảnh đã quay và tổng số cảnh phải quay chỉ tính cảnh có người. Bối cảnh chỉ có trong cảnh chữ thì không đổi diện mạo được sau khi quay, vì hình mới không vào được phim.
- **Hình** — Vẽ từ bối cảnh, không có người, con vật hay chữ. Lời gửi mô hình ảnh không chứa chữ của cảnh.
- **Vẽ lại** — Được trước khi phim được ghép, kể cả khi việc quay đang nghỉ, với giá một hình. Trong lúc vẽ lại, bước ghép chờ; các phần khác không thành bản cũ. Phim đã ghép thì hình đóng.
- **Sửa chữ** — `PUT /api/v1/films/{id}/scenes/{sceneId}/card` nhận `text` và trả phim. Được từ khi mọi phần của bảng phân cảnh đã có bản đầu tiên cho tới khi bấm quay, kể cả lúc một hình hay câu đang được làm lại, vì không phần nào trước khi quay chứa chữ này; `cardTextOpen` của cảnh nói lúc này có sửa được không. Không trừ điểm, không chạy gì, không đổi giá và không làm hình thành bản cũ. Chữ qua cùng bước kiểm tra với chữ của kịch bản; sai luật thì 422 `FILM_CARD_TEXT` kèm câu nêu đúng luật, không nhắc lại chữ đã gõ. Chữ giống chữ đang có thì không ghi gì. Cảnh có người, bảng chưa xong hoặc đã bấm quay: 409 `FILM_ACTION_NOT_OFFERED`.
- **Sửa chữ cùng lúc** — Chữ chỉ được ghi khi phim còn đúng như lúc đọc, chưa quay và không ở Thùng rác; phim vừa đổi thì lệnh được xét lại trên phim mới. Hai thẻ cùng lưu thì chữ lưu sau thắng, như khi chọn lại lần quay. Lệnh quay đang được xét mà chữ đổi thì bị từ chối (409 `FILM_BUSY`), trang nói chữ vừa đổi, đọc lại phim và thành viên bấm quay lần nữa. Chữ được lưu ở thẻ trình duyệt khác trước khi lệnh quay tới máy chủ thì phim quay với chữ đó, dù trang này có thể chưa kịp hiện (trang đọc lại mỗi 4 giây).
- **Bước ghép** — `cards` của `concat_video` nêu số thứ tự đầu vào nào là hình và chữ của nó; mọi đầu vào khác vẫn là video. Hình được cắt theo khung, phóng chậm tối đa 12%, dài đúng bằng cảnh; phóng bị lỗi thì hình đứng yên. Chữ nằm trong một hộp tối, tối đa 80% chiều rộng và 3 dòng, chữ dài thì nhỏ lại. Ngoặc nhọn, gạch chéo ngược, xuống dòng và biểu tượng cảm xúc bị bỏ. Chữ mà phông không có thì bước ghép lỗi hẳn, không thử lại. Đưa nhầm video làm cảnh chữ hoặc đưa hình không khai báo cũng lỗi hẳn.
- **Trên trang** — Dải cảnh ghi «Cảnh chữ»; thẻ Cảnh ghi chữ trên hình và nói cảnh này không tốn điểm quay; khi được mời thì có ô sửa chữ với số ký tự và nút «Lưu chữ» ghi «Miễn phí», cùng nút vẽ lại hình. Chữ gõ dở được giữ khi xem cảnh khác hoặc khi máy chủ từ chối; còn chữ chưa lưu thì nút quay chờ và nêu số cảnh, vì bấm quay là đóng chữ hẳn, và có nút «Giữ chữ cũ»; lưu xong thì trình phát hiện chữ mới ngay. Bấm quay rồi thì chỉ còn chữ, không còn ô. Trình phát bảng phân cảnh đặt chữ vào giữa hình; trên màn hình hẹp, chữ dời lên khi phụ đề của người dẫn chuyện cần chỗ, nên hai phần không đè nhau.
- **Triển khai** — Máy chủ trước `V2026.12.28.950` không biết `card_text`, nên sẽ quay và tính điểm một clip cho cảnh chữ. Phiên bản viết cảnh chữ chỉ được chạy khi mọi worker và mọi máy chủ đã có `V2026.12.28.950`. Phim đã có cảnh chữ vẫn chạy tiếp khi quay về phiên bản đọc được cảnh chữ; quay về phiên bản cũ chỉ được khi chưa phim nào có cảnh chữ (câu truy vấn ở đầu `V2026.12.28.950`).

### Dựng lại phim đã xong

Câu thoại của phim đã xong được đọc lại, sửa lời và đổi giọng như trước khi quay. Khi có thay đổi, chủ phim bấm «Dựng lại phim» để ghép thay đổi vào phim.

- **Trả cho phần phải làm lại** — Mỗi bước hoàn thiện ghi lại các lần làm mà nó được làm từ đó. Chỉ bước có nguồn đã đổi và các bước sau nó được làm và trả điểm: sau khi đổi một câu là rãnh tiếng, trộn và phụ đề, không nối lại clip. Phim hai bước dựng lại đúng hai bước của nó. Phim không có thay đổi thì không có lời mời và không có lượt chạy nào.
- **Lệnh** — `POST /api/v1/films/{id}/rebuild` nhận giá và `after`, là tổng số lần các bước hoàn thiện đã được làm mà trang đang thấy (`rebuild.after`). Số khác thì 409 `FILM_ACTION_NOT_OFFERED`, nên lần bấm cũ tới muộn không tốn điểm. Hai lần bấm cùng lúc chỉ có một lần dựng. Tổng giá quay chỉ tăng khi phim còn đúng như lúc đọc giá.
- **Bản cũ** — Phim cũ xem và tải được trong lúc đọc lại câu, trong lúc dựng và sau khi dựng lỗi.
- **Thứ tự** — Không bước nào được làm từ nguồn đã cũ hoặc đang đổi. Trong lúc dựng, mọi lệnh sửa bị từ chối; trong lúc đọc lại câu hoặc quay thêm cảnh, nút dựng chờ.
- **Bước lỗi** — Bước lỗi được hoàn điểm, các bước còn chờ được bỏ, phim trở lại `DONE` với bản cũ. `rebuild.failureCode` giữ lý do. Lần bấm sau chỉ trả cho bước còn phải làm.
- **Nhạc** — Phim giữ bản nhạc đã có. File nhạc không còn thì bản dựng lại không có nhạc, giá không đổi.
- **Thùng rác** — Xóa trong lúc dựng thì chỉ trả cho bước đang chạy; khôi phục không tự chạy gì, phim mời dựng lại với giá phải đồng ý lại.

#### Nhân vật, bối cảnh và diện mạo

- **Vẽ lại một nhân vật hoặc bối cảnh** — Cùng lệnh làm lại, ghi chú là diện mạo của đối tượng. Chỉ đối tượng đó được vẽ và tính tiền.
- **Đổi diện mạo** — Một lần bấm, một giá: đối tượng được vẽ trước, rồi mọi hình cảnh có nó và đã từng được vẽ. Ô trống hoặc giống diện mạo đang dùng bị từ chối (422).
- **Đổi cho mọi cảnh** — Cùng lệnh, không chọn đối tượng: mọi hình cảnh đã từng được vẽ và chưa mang đúng thay đổi đó. Làm lại riêng một hình sau đó vẫn giữ thay đổi này.
- **Thứ tự** — Không hình cảnh nào được vẽ khi nhân vật hoặc bối cảnh của nó đang được thay. Lệnh sửa làm trộn cũ và mới bị từ chối (`FILM_ITEM_RUNNING`). Vẽ đối tượng bị lỗi thì các hình đang chờ theo nó được bỏ, không tốn điểm; hình khác vẫn chờ.
- **Hình vẽ theo bản cũ** — Hình cảnh vẽ từ bản nhân vật hoặc bối cảnh không còn dùng được đánh dấu `behind`. Dấu này không chặn gì, và không còn khi cảnh đã có clip.

### Trang phim

| Trạng thái | Màn hình |
|---|---|
| `DRAFTING` | Chỉ tiến độ từng loại phần việc |
| `STORYBOARD` | Trình phát bảng phân cảnh, dải cảnh, bảng giá, thẻ Cảnh, Kịch bản, Vai và bối cảnh, nút quay hoặc làm tiếp |
| `SHOOTING` | Số cảnh đã quay, clip đã xong xem được ngay |
| `FINISHING` | Đang ghép phim; khi dựng lại thì bản cũ vẫn phát và tải được |
| `DONE` | Trình phát cả phim, chọn cảnh để xem clip, nút tải; có thay đổi thì nút «Dựng lại phim» kèm giá là nút chính, nút tải ghi «Tải bản cũ» |
| `FAILED` | Lý do và nút làm tiếp |

- **Cảnh lỗi trong thẻ Cảnh** — Lý do đứng tại cảnh, kể cả khi hai cảnh lỗi giống nhau; chỉ ẩn khi phim nghỉ vì đúng một phần lỗi đã được nêu phía trên trình phát. Cảnh được mời quay lại có nút riêng ghi giá của clip, kèm câu nói rằng đủ cảnh thì phim tự ghép trong mức đã đồng ý. Sau khi bấm, cảnh vẫn được chọn và nút giữ tiêu điểm trong lúc clip được làm.
- **Dấu hiệu sống** — Clip đang quay hiện thời điểm có tín hiệu lần cuối trong dải cảnh; chưa có tín hiệu thì hiện đang chờ máy. Cảnh bị đóng vì im lặng nói im từ lúc nào.
- **Đang chờ lượt** — Khi phim chờ tới lượt, phần giá và thẻ đang làm bảng phân cảnh nói phim tự chạy tiếp và có thể đóng trang.
- **Sửa hình và lời thoại** — Thẻ Cảnh có ô ghi chú (300 ký tự, có đếm) và nút vẽ lại hình kèm giá, nói trước rằng hình mới thay hình đang có. Mỗi câu thoại (thẻ Cảnh và Kịch bản) có «Sửa lời» (ô 240 ký tự, lưu và đọc lại, huỷ) và «Đọc lại» kèm giá. Nút và ô đọc được tên cảnh hoặc câu. Ô giữ nguyên chữ cho tới khi máy chủ nhận, kể cả khi bị từ chối. Mở ô thì tiêu điểm vào ô; lưu hoặc huỷ thì về nút đã mở; nút làm lại giữ tiêu điểm trong lúc làm.
- **Đổi giọng** — Thẻ Vai và bối cảnh cho chọn giọng của từng nhân vật và người dẫn chuyện (tên và giới tính), chỉ khi danh sách còn giọng khác. Giá là tổng giá các câu đang có giọng khác giọng được chọn.
- **Trong lúc làm lại** — Bảng phân cảnh không đóng. Nút quay ở lại, không bấm được và nói lý do; giá phim vẫn hiện. Làm lại xong được thông báo một lần. Làm lại bị lỗi thì phần đó nói bản cũ vẫn dùng và lý do.
- **Lời dài hơn cảnh** — Trước khi quay, thẻ Cảnh nói lời sẽ được đọc nhanh hơn, hoặc cần bớt chữ.
- **Diện mạo** — Trước khi quay, thẻ Vai và bối cảnh có ô diện mạo cho từng nhân vật và bối cảnh (300 ký tự, có đếm, điền sẵn diện mạo đang dùng). «Đổi ở N cảnh» ghi giá của ảnh mẫu cộng mọi hình cảnh đã vẽ có nó và nói trước rằng các hình đó được thay. «Chỉ vẽ lại ảnh mẫu» giữ hình cảnh và nói rằng chúng được đánh dấu theo bản cũ.
- **Đổi mọi cảnh** — Một ô và một nút, giá và số hình tính trên các hình đã vẽ chưa mang đúng thay đổi đó (không kể hoa thường và khoảng trắng ở hai đầu). Ô điền sẵn khi mọi hình đang mang cùng một thay đổi.
- **Chưa bấm được** — Giá chỉ hiện khi mọi phần cộng vào đều có giá; chưa đủ, ô trống hoặc không đổi gì thì nút chờ và nói lý do.
- **Hình theo bản cũ** — Dải cảnh và thẻ Cảnh đánh dấu hình vẽ trước khi nhân vật hoặc bối cảnh được vẽ lại. Dấu không chặn gì.
- **Sửa phim đã quay một phần** — Khi máy chủ mời, vẫn vẽ lại, sửa lời, đọc lại và đổi giọng được; trang nói hình mới chỉ được dùng khi cảnh được quay. Trong lúc làm, trang ở lại, nút quay tiếp và quay lại cảnh đứng chờ, có nói lý do.
- **Phim đã xong có thay đổi** — Thẻ dưới dải cảnh nói phim có thay đổi chưa dựng, dựng lại làm gì và phim sẽ có nhạc nào. Trong lúc đọc lại câu, nút dựng ở lại, không bấm được và nói lý do. Dựng lỗi thì trang nói lý do và bản cũ vẫn xem được.
- **Thử một thay đổi** — Thẻ Cảnh của phim đã xong có ô thay đổi (300 ký tự, có đếm) và nút «Vẽ thử lên hình» kèm giá. Vẽ xong thì trang đặt hình đang dùng cạnh hình vẽ thử, với nút «Quay lại từ hình mới» kèm giá của clip. Chữ đã gõ ở lại khi vẽ thử lỗi. Dải cảnh ghi đang vẽ thử, có hình vẽ thử hoặc chưa vẽ thử được. Khi chưa bấm được thì trang nói lý do. Ở thẻ Vai và bối cảnh, nút «Vẽ thử ở N cảnh» nói trước rằng vẽ một ảnh mẫu và N hình cảnh, chưa quay lại clip nào.
- **Các lần quay** — Mỗi lần quay hiện hình mà nó mở và thay đổi của hình đó. Thẻ Cảnh của cảnh đã quay liệt kê từng lần quay với video nhỏ, chỉ dẫn, dấu «Đang dùng» hoặc nút «Dùng lần N». Dưới đó là ô chỉ dẫn (300 ký tự, có đếm, điền sẵn chỉ dẫn đang dùng) và nút «Quay thêm một lần» kèm giá. Khi chưa bấm được thì trang nói lý do: cảnh đang quay, đang chờ, phim đang ghép hoặc chưa biết giá. Trong lúc quay và sau khi lỗi, clip cũ vẫn phát; dải cảnh ghi đang quay lại, chờ quay lại hoặc chưa quay lại được.

### Máy chủ

- `POST /api/v1/films`, `GET /api/v1/films/estimate`, `GET /api/v1/films/{id}`, `POST /api/v1/films/{id}/storyboard`, `/shoot`, `/resume`, `/rebuild`, `/scenes/reshoot`, `/scenes/{sceneId}/change`, `/items/{itemId}/redo`, `/looks`, `/checks`, `/assistant`; `PUT /api/v1/films/{id}/lines/{lineId}`, `/speakers/{who}/voice`, `/scenes/{sceneId}/take`, `/scenes/{sceneId}/card`; `GET /api/v1/films`, `PATCH` và `DELETE /api/v1/films/{id}`, `GET /api/v1/films/samples` và `/samples/{id}`. Hợp đồng: [OpenAPI](../../openapi.yaml). Dữ liệu: [ERD](../../ERD.md).
- Phim của người khác được trả lời như phim không tồn tại.
- `GET /api/v1/admin/films/{id}/people-confirmation` cho quản trị viên có quyền `content.film_confirmation.view` đọc ai đã xác nhận, lúc nào, đúng câu chữ và ngôn ngữ đã hiện, và mã các ảnh. Mỗi lần đọc được ghi vào nhật ký kiểm toán. Quyền này chưa gán sẵn cho vai trò nào. Xác nhận được giữ cả khi phim đã xóa vĩnh viễn; trang phim không hiện nó.
- Địa chỉ file của phim (hình, tiếng, clip, phim hoàn chỉnh) là liên kết ký sẵn giữ nguyên trong một ngày theo giờ Việt Nam, trên mọi máy chủ, và sống 25 giờ tính từ đầu ngày: đọc lại phim trong ngày không làm trình phát tải lại. Đổi lại, ai có được liên kết thì mở được đúng file đó tối đa 25 giờ. Kho file không dùng khóa cố định (quyền theo vai trò) thì trả liên kết ngắn hạn như thường, 15 phút. Các file khác của hệ thống vẫn dùng liên kết 15 phút.
- Giới hạn viết kịch bản cho mỗi thành viên: 2 kịch bản cùng lúc và 20 kịch bản mỗi ngày. Quản trị viên đổi trong cài đặt `film.script.at_once` và `film.script.per_day`.
- Giới hạn chung số clip quay cùng lúc cho mọi phim: `FLOWCORTEX_FILM_CLIPS_AT_ONCE`, mặc định 3; số hình (nhân vật, bối cảnh, hình cảnh) vẽ cùng lúc: `FLOWCORTEX_FILM_PICTURES_AT_ONCE`, mặc định 4; số bước nối, trộn và ghi phụ đề cùng lúc: `FLOWCORTEX_FILM_FINISHING_AT_ONCE`, mặc định 2. Phim vượt giới hạn thì chờ rồi tự chạy tiếp theo lượt.
- Phần việc chạy qua quy trình hệ thống: lượt chạy của phim không hiện trong lịch sử, khay và số liệu sử dụng. Chỉ video hoàn chỉnh vào Kho.

## Danh sách, tên, Thùng rác và phim mẫu

### Danh sách và tên

- Trang bắt đầu hiện 8 phim mới nhất của thành viên (route nhận `limit` 1 đến 24, mặc định 12), mỗi thẻ có hình, tên và trạng thái. Danh sách ẩn khi trống hoặc không đọc được. Phim trong Thùng rác không được liệt kê.
- Phim lấy tên theo kịch bản. Trùng tên với phim khác của cùng chủ thì thêm « (2)» tới « (9)», cắt bớt để vẫn trong 120 ký tự; hết đuôi thì giữ tên gốc.
- Chủ phim đổi tên trong trang phim (một dòng, 1 đến 120 ký tự). Kịch bản viết lại và lần làm lại không đổi tên đó. Video đã vào Kho giữ tên cũ.

### Chuyển vào Thùng rác

- Chuyển phim vào Thùng rác lấy lại giá đã đồng ý, bỏ các lần làm lại chưa bắt đầu và kết thúc kịch bản đang viết. Phần đang chạy vẫn xong và được tính hoặc hoàn điểm như thường, kết quả được giữ. Trong lúc ở Thùng rác, mọi route của phim trả 404.
- Khi Thùng rác của sản phẩm đang tắt, trang phim không có lệnh chuyển vào Thùng rác, vì thành viên sẽ không lấy lại được phim.
- Khôi phục chỉ bỏ dấu xóa: không gì tự chạy. Phim mời làm tiếp với giá phải đồng ý lại.
- Xóa vĩnh viễn bị chặn khi còn lần làm chưa chốt. Phim, kịch bản và các lần làm bị xóa; sổ điểm, lịch sử lượt chạy, video trong Kho và các file đã tạo trong kho file được giữ.

### Phim mẫu

- Quản trị viên có quyền `content.film_sample.manage` đánh dấu hoặc bỏ dấu một phim đã xong bằng `PUT` và `DELETE /api/v1/admin/films/{id}/sample`; cả hai được ghi nhật ký. Phim làm từ ảnh, nhân vật đã lưu hoặc nhạc của thành viên không làm phim mẫu được, vì mọi thành viên đều xem và nghe phim mẫu. Phim mẫu mang tên của phim lúc đánh dấu, chủ đổi tên sau đó không đổi tên mẫu.
- Trang bắt đầu hiện tối đa 4 phim mẫu (đọc 12 phim được đánh dấu lâu nhất, lọc phim đã xong và không ở Thùng rác; máy chủ giữ danh sách 2 phút). Phim mẫu vẫn hiện trong lúc chủ phim sửa câu hoặc dựng lại.
- Mọi thành viên đăng nhập xem được: câu chuyện, vai, bối cảnh, các cảnh, phim và cách phim được làm. Không có giá, ghi chú, địa chỉ tải hay chủ phim; nút duy nhất là dùng cốt truyện (điền sẵn câu chuyện, phong cách và khung hình vào form). Liên kết xem sống tối đa 25 giờ.

## Chưa có

Bài nhạc trong bộ nhạc, hiệu ứng và nơi tạo ra cảnh chữ. Đây là các phần dự kiến. Chưa có màn hình quản trị để đánh dấu phim mẫu.

[Ca kiểm thử](testing.md)
