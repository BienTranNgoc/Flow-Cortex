# Documentation rules

## Feature specifications and tests

- Use the [documentation index](README.md) to find the feature. Keep its specification in `features/<slug>/README.md` and add new specifications to the index. Document user flows and admin actions for the same business capability together.
- Write explanatory text and diagram labels in Vietnamese. Preserve technical identifiers. Verify described behavior against code, configuration, or tests, and mark proposed designs as planned.
- Keep representative test cases in a separate `testing.md` next to each feature README. Link automated cases to the test method that verifies the behavior, and mark cases awaiting automation according to the [testing guide](TESTING.md).

## Workflow diagrams

- The first PR that makes a new business workflow usable must include a **Use Case** diagram of actor goals, an **Activity** diagram of steps, branches and wait points, and a **Sequence** diagram of actual interactions.
- Add or update a **Class** diagram when domain relationships need explanation. For existing workflows, update the diagrams affected by the behavior change in the same PR.
- Follow the [Ad Video example](features/ad-video/README.md). Store PlantUML sources in `diagrams/source/` and matching SVGs in `diagrams/images/` under the feature directory. When a source changes, regenerate its same-named SVG, review the rendered diagram against the implementation, and verify the feature README links to both files.

## Quy ước đặc tả và review

- Đặt tên tính năng ở tiêu đề chính. Mỗi mục `## UC-XXX-01 — Động từ + đối tượng` ghi tác nhân, điều kiện trước, luồng chính, luồng thay thế, ngoại lệ, kết quả và liên kết ca kiểm thử. Tách mục tiêu độc lập, giữ mã ổn định. Ghi quy tắc nghiệp vụ và điều kiện cấu hình trước phần sơ đồ.
- Trình bày lần lượt sơ đồ use case, hoạt động, tuần tự, lớp miền nếu cần, rồi đến mục kiểm thử. Mỗi sơ đồ có mô tả, liên kết nguồn PlantUML, ảnh SVG cùng tên và bằng chứng đối chiếu. Có thể dùng hậu tố riêng cho từng luồng.
- Dùng danh từ cho tác nhân ngoài hệ thống, thành phần, lớp và thuộc tính. Dùng động từ kèm đối tượng cho mục tiêu, hành động và lời gọi. Thông điệp trả về nêu kết quả. Giữ nguyên tên lớp, phương thức và API thật.
- Kiểm tra hướng include và extend, người chịu trách nhiệm từng bước, điều kiện phân nhánh, điểm chờ, đồng bộ và xử lý song song. Đặt lỗi vào nhánh ngoại lệ. Đối chiếu bội số và vòng đời quan hệ lớp với mã nguồn.
- Mỗi ca trong testing.md có mã riêng, use case liên quan, mục tiêu, điều kiện, dữ liệu, thao tác và kết quả mong đợi. Gắn bằng chứng tới assertion hoặc ghi trạng thái thủ công, chờ tự động hóa. Xem [hướng dẫn](TESTING.md).
