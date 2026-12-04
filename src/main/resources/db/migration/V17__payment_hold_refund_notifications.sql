-- Phase 2: VietQR bank transfer, timed room hold, manual refunds and email notifications.
-- A payment request is FULL (whole stay) or DEPOSIT (30%); it shares the booking's hold deadline.
ALTER TABLE payments ADD COLUMN payment_option VARCHAR(10);
ALTER TABLE payments ADD CONSTRAINT ck_payment_option CHECK(payment_option IS NULL OR payment_option IN ('FULL','DEPOSIT'));
ALTER TABLE payments ADD COLUMN expires_at TIMESTAMP WITH TIME ZONE;
-- Amount the bank reported, kept when it does not match so staff can review it.
ALTER TABLE payments ADD COLUMN received_amount NUMERIC(14,2);
-- Set when an ADMIN records the transfer by hand; NULL when the bank webhook confirmed it.
ALTER TABLE payments ADD COLUMN confirmed_by BIGINT REFERENCES app_users(id);
-- Refunds of bank transfers are paid back by hand; record who asked and who paid it back.
ALTER TABLE refunds ADD COLUMN requested_by BIGINT REFERENCES app_users(id);
ALTER TABLE refunds ADD COLUMN completed_by BIGINT REFERENCES app_users(id);
CREATE INDEX ix_booking_hold ON bookings(status,hold_expires_at);
CREATE INDEX ix_refund_status ON refunds(status,id);
-- Plain-text templates; {bookingCode} and {amount} are the only placeholders.
UPDATE email_templates SET subject_template='Đã nhận thanh toán đơn {bookingCode}',
 body_template='Chúng tôi đã nhận {amount} cho đơn {bookingCode}. Đơn đã được xác nhận; xem chi tiết trong mục Đơn của tôi.'
 WHERE template_code='PAYMENT_RECEIVED';
UPDATE email_templates SET body_template='Đơn {bookingCode} đã được khách sạn xác nhận. Xem chi tiết trong mục Đơn của tôi.'
 WHERE template_code='BOOKING_CONFIRMED';
INSERT INTO email_templates(template_code,subject_template,body_template) VALUES
 ('BOOKING_CANCELLED','Đơn {bookingCode} đã hủy','Đơn {bookingCode} đã được hủy và phòng đã được mở bán lại. Nếu đơn đã thanh toán, khoản hoàn tiền được theo dõi trong chi tiết đơn.'),
 ('BOOKING_EXPIRED','Đơn {bookingCode} đã hết hạn giữ phòng','Đơn {bookingCode} chưa được thanh toán trong thời gian giữ phòng nên đã hết hạn. Nếu bạn đã chuyển khoản, chúng tôi sẽ kiểm tra và hoàn tiền.'),
 ('REFUND_REQUESTED','Hoàn tiền đơn {bookingCode} đang xử lý','Khoản hoàn {amount} cho đơn {bookingCode} đang được xử lý. Khách sạn sẽ chuyển lại vào tài khoản đã thanh toán.'),
 ('REFUND_COMPLETED','Đã hoàn tiền đơn {bookingCode}','Khách sạn đã chuyển hoàn {amount} cho đơn {bookingCode}.');
