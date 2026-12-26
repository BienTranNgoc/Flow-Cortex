# Chọn tầng kiểm thử

| Thay đổi | Bằng chứng tối thiểu cần tìm | Dấu hiệu cần mở rộng |
|---|---|---|
| Quy tắc nghiệp vụ | Unit test cho đầu vào hợp lệ, ranh giới và lỗi | Có transaction, phân quyền hoặc dữ liệu lưu → integration test |
| Màn hình | Test component cho tải, lỗi, thành công và thao tác bàn phím | Đổi route hoặc phiên → thử trình duyệt thật |
| HTTP | Test endpoint theo vai trò, snapshot và client | Thay schema lưu trữ → kiểm tra [migration](../../scripts/check-migration-version.sh) |
| Tin nhắn | Fixture hợp lệ và sai ở hai đầu theo [contracts-ci](../../.github/workflows/contracts-ci.yml) | Đổi routing hoặc timeout → chạy broker trong môi trường thử |
| Triển khai | [Smoke](../../.github/workflows/compose-smoke.yml) với stack biệt lập | Đổi đường mạng hoặc tải → [kiểm thử xuyên hệ thống](end-to-end.md) |

**Tự động** nghĩa là có mã test. Chỉ ghi đạt khi có log thực thi kèm SHA. **Thủ công** cần điều kiện và kết quả quan sát. **Chờ tự động hóa** có kịch bản nhưng thiếu mã. **Chưa xác minh** dùng khi chưa kiểm tra được môi trường hoặc bằng chứng. Giữ riêng ca skipped và ca lỗi.

Với CV, đối chiếu [hồ sơ kiểm thử](cvcheck-btl-artifacts.md) và [dữ liệu ca](cvcheck-test-cases.csv) với phiên bản đang chạy. Không dùng kết quả cũ để chứng nhận phiên bản mới.
