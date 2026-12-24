-- The Vietnamese names of the packages on sale say «Điểm», as the member app does. Payments already opened keep the
-- description they were opened with.
--
-- To undo: the same three updates with «credit» in place of «Điểm».
UPDATE topup_package SET name = 'Nạp 10.000 Điểm',
    description = 'Đang chạy dở mà hết Điểm. Nạp xong dùng được ngay.', updated_at = now()
WHERE id = 'a1000000-0000-4000-8000-000000000009' AND name = 'Nạp 10.000 credit';

UPDATE topup_package SET name = 'Nạp 50.000 Điểm', updated_at = now()
WHERE id = 'a1000000-0000-4000-8000-000000000010' AND name = 'Nạp 50.000 credit';

UPDATE topup_package SET name = 'Nạp 100.000 Điểm', updated_at = now()
WHERE id = 'a1000000-0000-4000-8000-000000000011' AND name = 'Nạp 100.000 credit';
