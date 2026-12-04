-- Stay lifecycle: PENDING -> CONFIRMED -> CHECKED_IN -> COMPLETED (checked out), or CANCELLED.
-- V7 named the status check ck_booking_lifecycle_status; only CHECKED_IN is new.
ALTER TABLE bookings DROP CONSTRAINT ck_booking_lifecycle_status;
ALTER TABLE bookings ADD CONSTRAINT ck_booking_lifecycle_status CHECK(status IN ('PENDING','CONFIRMED','CHECKED_IN','COMPLETED','CANCELLED','EXPIRED'));
-- Who did what, for staff actions and the customer's own cancel.
ALTER TABLE bookings ADD COLUMN cancelled_by BIGINT REFERENCES app_users(id);
ALTER TABLE bookings ADD COLUMN checked_in_at TIMESTAMP WITH TIME ZONE;
ALTER TABLE bookings ADD COLUMN checked_in_by BIGINT REFERENCES app_users(id);
ALTER TABLE bookings ADD COLUMN checked_out_at TIMESTAMP WITH TIME ZONE;
ALTER TABLE bookings ADD COLUMN checked_out_by BIGINT REFERENCES app_users(id);
-- Booking by room type: N rooms of one type; the server picks the physical rooms.
ALTER TABLE bookings ADD COLUMN room_type_id BIGINT REFERENCES room_types(id);
ALTER TABLE bookings ADD COLUMN room_count INT;
ALTER TABLE bookings ADD CONSTRAINT ck_booking_room_count CHECK(room_count IS NULL OR room_count BETWEEN 1 AND 10);
ALTER TABLE bookings ADD COLUMN note VARCHAR(500);
CREATE INDEX ix_booking_hotel_status ON bookings(hotel_id,status,check_in);