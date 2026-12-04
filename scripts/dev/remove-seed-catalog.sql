-- Xóa dữ liệu THỬ do seed-catalog.sql tạo. Chỉ xóa bản ghi có dấu nhận diện "[THỬ]" / "THU-".
-- Chạy:   psql -h localhost -p 5432 -U postgres -d wbo -v ON_ERROR_STOP=1 -f scripts/dev/remove-seed-catalog.sql
--
-- Nếu bạn đã tự tạo đơn đặt phòng, thanh toán... trên các phòng thử thì script dừng lại
-- (lỗi khóa ngoại) và không xóa gì, để không làm mất dữ liệu khác.

BEGIN;

CREATE TEMP TABLE seed_hotel ON COMMIT DROP AS
  SELECT id FROM hotels WHERE name LIKE '[THỬ]%';
CREATE TEMP TABLE seed_rooms ON COMMIT DROP AS
  SELECT id FROM rooms WHERE code LIKE 'THU-%';
CREATE TEMP TABLE seed_types ON COMMIT DROP AS
  SELECT id FROM room_types WHERE hotel_id IN (SELECT id FROM seed_hotel);

DELETE FROM room_inventory WHERE booking_room_id IN (
  SELECT br.id FROM booking_rooms br JOIN bookings b ON b.id = br.booking_id
  WHERE b.booking_code = 'THU-BOOKING-201');
DELETE FROM booking_rooms WHERE booking_id IN (
  SELECT id FROM bookings WHERE booking_code = 'THU-BOOKING-201');
DELETE FROM bookings WHERE booking_code = 'THU-BOOKING-201';
DELETE FROM app_users WHERE email = 'thu-giu-cho@anhoa.test';

DELETE FROM room_images WHERE room_id IN (SELECT id FROM seed_rooms);
DELETE FROM partner_room WHERE room_id IN (SELECT id FROM seed_rooms);
DELETE FROM rooms WHERE id IN (SELECT id FROM seed_rooms);
DELETE FROM room_type_amenities WHERE room_type_id IN (SELECT id FROM seed_types);
DELETE FROM room_types WHERE id IN (SELECT id FROM seed_types);
DELETE FROM hotel_services WHERE hotel_id IN (SELECT id FROM seed_hotel);
DELETE FROM nearby_suggestions WHERE hotel_id IN (SELECT id FROM seed_hotel);
DELETE FROM hotels WHERE id IN (SELECT id FROM seed_hotel);
-- Tiện ích (Wi-Fi, Điều hòa...) được giữ lại vì có thể dùng chung với dữ liệu khác.

COMMIT;
