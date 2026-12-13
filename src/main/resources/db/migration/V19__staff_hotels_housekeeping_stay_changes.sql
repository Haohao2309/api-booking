-- Reception works only for the hotels it is assigned to; ADMIN sees every hotel.
CREATE TABLE staff_hotels (
 user_id BIGINT NOT NULL REFERENCES app_users(id),
 hotel_id BIGINT NOT NULL REFERENCES hotels(id),
 created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
 PRIMARY KEY(user_id, hotel_id)
);
CREATE INDEX ix_staff_hotels_hotel ON staff_hotels(hotel_id);
-- Keep today's behaviour for existing receptionists: assign them to every existing hotel.
INSERT INTO staff_hotels(user_id, hotel_id)
SELECT DISTINCT ur.user_id, h.id FROM user_roles ur JOIN roles r ON r.id=ur.role_id CROSS JOIN hotels h
WHERE r.name='RECEPTIONIST';

-- Housekeeping: a room is CLEAN (ready), DIRTY (after check-out) or CLEANING.
ALTER TABLE rooms ADD COLUMN housekeeping_status VARCHAR(20) NOT NULL DEFAULT 'CLEAN';
ALTER TABLE rooms ADD CONSTRAINT ck_room_housekeeping CHECK(housekeeping_status IN ('CLEAN','DIRTY','CLEANING'));
ALTER TABLE rooms ADD COLUMN housekeeping_note VARCHAR(255);
ALTER TABLE rooms ADD COLUMN housekeeping_updated_at TIMESTAMP WITH TIME ZONE;

-- In-app notifications reuse the email outbox rows; the customer marks them read.
ALTER TABLE notifications ADD COLUMN read_at TIMESTAMP WITH TIME ZONE;
CREATE INDEX ix_notifications_booking ON notifications(booking_id, id);

-- BALANCE: the rest of the stay (after a deposit or a date change that costs more).
ALTER TABLE payments DROP CONSTRAINT ck_payment_option;
ALTER TABLE payments ADD CONSTRAINT ck_payment_option CHECK(payment_option IS NULL OR payment_option IN ('FULL','DEPOSIT','BALANCE'));

INSERT INTO email_templates(template_code,subject_template,body_template) VALUES
 ('BOOKING_CREATED','Đã giữ phòng cho đơn {bookingCode}','Đơn {bookingCode} đã được tạo và phòng đang được giữ. Vui lòng thanh toán trong thời gian giữ phòng để hoàn tất đặt phòng.'),
 ('BOOKING_CHANGED','Đơn {bookingCode} đã đổi ngày lưu trú','Đơn {bookingCode} đã được đổi ngày lưu trú. Tổng tiền mới: {amount}. Xem chi tiết và phần chênh lệch trong mục Đơn của tôi.');
