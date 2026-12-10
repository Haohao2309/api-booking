-- Xóa bộ dữ liệu test do seed-test-data.sql tạo, kể cả đơn/thanh toán/email mà bạn tự tạo thêm
-- trên phòng test hoặc bằng tài khoản test. Chỉ chạm bản ghi có dấu nhận diện:
-- khách sạn "[TEST] ...", phòng "TST-...", email "@seed.test", đối tác mã số thuế "TST...".
-- Chạy (PowerShell):
--   $env:PGCLIENTENCODING = 'UTF8'
--   & 'C:\Program Files\PostgreSQL\18\bin\psql.exe' -h localhost -p 5432 -U postgres -d booking -v ON_ERROR_STOP=1 -f scripts/dev/remove-seed-test-data.sql
-- Tiện ích (Wi-Fi, Điều hòa…) được giữ lại vì có thể dùng chung.

BEGIN;

CREATE TEMP TABLE t_users ON COMMIT DROP AS SELECT id FROM app_users WHERE email LIKE '%@seed.test';
CREATE TEMP TABLE t_hotels ON COMMIT DROP AS SELECT id FROM hotels WHERE name LIKE '[TEST]%';
CREATE TEMP TABLE t_types ON COMMIT DROP AS SELECT id FROM room_types WHERE hotel_id IN (SELECT id FROM t_hotels);
CREATE TEMP TABLE t_rooms ON COMMIT DROP AS SELECT id FROM rooms WHERE code LIKE 'TST-%' OR room_type_id IN (SELECT id FROM t_types);
CREATE TEMP TABLE t_bookings ON COMMIT DROP AS
  SELECT b.id FROM bookings b WHERE b.customer_id IN (SELECT id FROM t_users) OR b.hotel_id IN (SELECT id FROM t_hotels)
     OR b.room_id IN (SELECT id FROM t_rooms)
     OR EXISTS (SELECT 1 FROM booking_rooms br WHERE br.booking_id = b.id AND br.room_id IN (SELECT id FROM t_rooms));
CREATE TEMP TABLE t_payments ON COMMIT DROP AS SELECT id FROM payments WHERE booking_id IN (SELECT id FROM t_bookings);

DELETE FROM refunds WHERE payment_id IN (SELECT id FROM t_payments);
DELETE FROM payment_events WHERE payment_id IN (SELECT id FROM t_payments);
DELETE FROM payments WHERE id IN (SELECT id FROM t_payments);
DELETE FROM notifications WHERE booking_id IN (SELECT id FROM t_bookings);
DELETE FROM booking_documents WHERE booking_id IN (SELECT id FROM t_bookings);
DELETE FROM booking_services WHERE booking_id IN (SELECT id FROM t_bookings);
DELETE FROM room_inventory WHERE room_id IN (SELECT id FROM t_rooms)
  OR booking_room_id IN (SELECT br.id FROM booking_rooms br WHERE br.booking_id IN (SELECT id FROM t_bookings));
DELETE FROM booking_rooms WHERE booking_id IN (SELECT id FROM t_bookings);
DELETE FROM bookings WHERE id IN (SELECT id FROM t_bookings);

-- Thao tác của nhân viên test trên dữ liệu khác: giữ dữ liệu, bỏ tham chiếu.
UPDATE bookings SET confirmed_by = NULL WHERE confirmed_by IN (SELECT id FROM t_users);
UPDATE bookings SET cancelled_by = NULL WHERE cancelled_by IN (SELECT id FROM t_users);
UPDATE bookings SET checked_in_by = NULL WHERE checked_in_by IN (SELECT id FROM t_users);
UPDATE bookings SET checked_out_by = NULL WHERE checked_out_by IN (SELECT id FROM t_users);
UPDATE payments SET confirmed_by = NULL WHERE confirmed_by IN (SELECT id FROM t_users);
UPDATE refunds SET requested_by = NULL WHERE requested_by IN (SELECT id FROM t_users);
UPDATE refunds SET completed_by = NULL WHERE completed_by IN (SELECT id FROM t_users);

DELETE FROM partner_room WHERE room_id IN (SELECT id FROM t_rooms)
  OR partner_id IN (SELECT id FROM partners WHERE tax_code LIKE 'TST%');
DELETE FROM partners WHERE tax_code LIKE 'TST%';
DELETE FROM room_images WHERE room_id IN (SELECT id FROM t_rooms);
DELETE FROM rooms WHERE id IN (SELECT id FROM t_rooms);
DELETE FROM room_type_amenities WHERE room_type_id IN (SELECT id FROM t_types);
DELETE FROM room_types WHERE id IN (SELECT id FROM t_types);
DELETE FROM hotel_services WHERE hotel_id IN (SELECT id FROM t_hotels);
DELETE FROM nearby_suggestions WHERE hotel_id IN (SELECT id FROM t_hotels);
DELETE FROM hotels WHERE id IN (SELECT id FROM t_hotels);

DELETE FROM audit_events WHERE actor_id IN (SELECT id FROM t_users);
DELETE FROM password_reset_codes WHERE user_id IN (SELECT id FROM t_users);
DELETE FROM user_roles WHERE user_id IN (SELECT id FROM t_users);
DELETE FROM app_users WHERE id IN (SELECT id FROM t_users);

COMMIT;
