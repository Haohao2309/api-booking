-- Dữ liệu THỬ cho catalog nhiều khách sạn (api-booking, PostgreSQL).
-- Chỉ dùng cho database local/test. KHÔNG chạy trên database thật.
--
-- Điều kiện: backend đã khởi động ít nhất một lần để Flyway áp dụng V1–V14 (V14 thêm hotels.city).
-- Chạy:   psql -h localhost -p 5432 -U postgres -d wbo -v ON_ERROR_STOP=1 -f scripts/dev/seed-catalog.sql
-- Xóa:    psql ... -f scripts/dev/remove-seed-catalog.sql
--
-- Script chạy lại an toàn: nếu đã có khách sạn thử thì không thêm gì.
-- Mọi dữ liệu có dấu nhận diện: tên khách sạn "[THỬ] ...", mã phòng "THU-...".
--
-- 4 khách sạn, 3 thành phố:
--   Hà Nội  · [THỬ] An Hòa Hotel          Standard/Deluxe/Family/Suite + loại ngừng bán, phòng khóa
--   Đà Nẵng · [THỬ] Sơn Trà Beach Resort  Standard/Deluxe/Family
--   Đà Nẵng · [THỬ] Ngũ Hành Sơn Homestay Phòng đôi
--   Đà Lạt  · [THỬ] Dalat Pine Hill       Standard/Family
-- Một đơn ĐÃ XÁC NHẬN giữ An Hòa Phòng 201 (Deluxe duy nhất còn bán) đêm hôm nay+7 và +8.

BEGIN;

DO $$
DECLARE
  v_anhoa   BIGINT;
  v_sontra  BIGINT;
  v_nhs     BIGINT;
  v_dalat   BIGINT;
  v_type    BIGINT;
  v_retired BIGINT;
  v_guest   BIGINT;
  v_room    BIGINT;
  v_booking BIGINT;
  v_line    BIGINT;
BEGIN
  IF EXISTS (SELECT 1 FROM hotels WHERE name LIKE '[THỬ]%') THEN
    RAISE NOTICE 'Dữ liệu thử đã có, bỏ qua. Chạy remove-seed-catalog.sql nếu muốn nạp lại.';
    RETURN;
  END IF;

  -- 1. Khách sạn
  INSERT INTO hotels(name, address, city, contact_email, phone, latitude, longitude, timezone,
                     check_in_time, check_out_time, cancellation_policy)
  VALUES ('[THỬ] An Hòa Hotel', '12 Tràng Tiền, Hoàn Kiếm', 'Hà Nội', 'lienhe@anhoa.test',
          '0241234567', 21.0245, 105.8570, 'Asia/Ho_Chi_Minh', TIME '14:00', TIME '12:00',
          'FULL_REFUND_24H_V1')
  RETURNING id INTO v_anhoa;
  INSERT INTO hotels(name, address, city, contact_email, phone, latitude, longitude, timezone,
                     check_in_time, check_out_time, cancellation_policy)
  VALUES ('[THỬ] Sơn Trà Beach Resort', '88 Võ Nguyên Giáp, Phước Mỹ, Sơn Trà', 'Đà Nẵng',
          'lienhe@sontra.test', '02363888888', 16.0600, 108.2470, 'Asia/Ho_Chi_Minh',
          TIME '14:00', TIME '12:00', 'FULL_REFUND_24H_V1')
  RETURNING id INTO v_sontra;
  INSERT INTO hotels(name, address, city, contact_email, phone, latitude, longitude, timezone,
                     check_in_time, check_out_time, cancellation_policy)
  VALUES ('[THỬ] Ngũ Hành Sơn Homestay', '21 Huyền Trân Công Chúa, Ngũ Hành Sơn', 'Đà Nẵng',
          'lienhe@nhs.test', '0905111222', 15.9970, 108.2620, 'Asia/Ho_Chi_Minh',
          TIME '13:00', TIME '11:00', 'FULL_REFUND_24H_V1')
  RETURNING id INTO v_nhs;
  INSERT INTO hotels(name, address, city, contact_email, phone, latitude, longitude, timezone,
                     check_in_time, check_out_time, cancellation_policy)
  VALUES ('[THỬ] Dalat Pine Hill', '5 Trần Hưng Đạo, Phường 3', 'Đà Lạt', 'lienhe@pinehill.test',
          '02633555666', 11.9380, 108.4420, 'Asia/Ho_Chi_Minh', TIME '14:00', TIME '12:00',
          'FULL_REFUND_24H_V1')
  RETURNING id INTO v_dalat;

  -- 2. Tiện ích (tên duy nhất toàn hệ thống, dùng lại nếu đã có)
  INSERT INTO amenities(name, active)
  VALUES ('Wi-Fi', TRUE), ('Điều hòa', TRUE), ('Bàn làm việc', TRUE), ('Ban công', TRUE),
         ('Phòng tắm riêng', TRUE), ('Bồn tắm', TRUE), ('Minibar', TRUE), ('Hướng biển', TRUE),
         ('Lò sưởi', TRUE)
  ON CONFLICT (name) DO NOTHING;

  -- 3. Loại phòng + phòng. Cột rooms.type/price/capacity là legacy: giá trị thật lấy từ loại phòng.
  --    An Hòa Hotel (Hà Nội)
  INSERT INTO room_types(hotel_id, name, description, capacity, base_price, active)
  VALUES (v_anhoa, 'Standard', '28 m² · 1 giường đôi · bàn làm việc', 2, 1200000, TRUE) RETURNING id INTO v_type;
  INSERT INTO rooms(code, name, type, price, capacity, locked, room_type_id, floor_number) VALUES
    ('THU-AH-101', 'Phòng 101', 'Standard', 1200000, 2, FALSE, v_type, 1),
    ('THU-AH-102', 'Phòng 102', 'Standard', 1200000, 2, FALSE, v_type, 1),
    ('THU-AH-103', 'Phòng 103', 'Standard', 1200000, 2, FALSE, v_type, 1),
    -- Phòng bị khóa: không được đếm vào phòng mở bán
    ('THU-AH-104', 'Phòng 104 (đang bảo trì)', 'Standard', 1200000, 2, TRUE, v_type, 1);
  INSERT INTO room_type_amenities(room_type_id, amenity_id)
  SELECT v_type, id FROM amenities WHERE name IN ('Wi-Fi', 'Điều hòa', 'Bàn làm việc', 'Phòng tắm riêng');

  INSERT INTO room_types(hotel_id, name, description, capacity, base_price, active)
  VALUES (v_anhoa, 'Deluxe', '34 m² · 1 giường đôi · ban công', 3, 1600000, TRUE) RETURNING id INTO v_type;
  INSERT INTO rooms(code, name, type, price, capacity, locked, room_type_id, floor_number) VALUES
    ('THU-AH-201', 'Phòng 201', 'Deluxe', 1600000, 3, FALSE, v_type, 2);
  INSERT INTO room_type_amenities(room_type_id, amenity_id)
  SELECT v_type, id FROM amenities WHERE name IN ('Wi-Fi', 'Điều hòa', 'Ban công', 'Phòng tắm riêng');

  INSERT INTO room_types(hotel_id, name, description, capacity, base_price, active)
  VALUES (v_anhoa, 'Family', '42 m² · 2 giường đôi', 4, 2000000, TRUE) RETURNING id INTO v_type;
  INSERT INTO rooms(code, name, type, price, capacity, locked, room_type_id, floor_number) VALUES
    ('THU-AH-301', 'Phòng 301', 'Family', 2000000, 4, FALSE, v_type, 3),
    ('THU-AH-302', 'Phòng 302', 'Family', 2000000, 4, FALSE, v_type, 3);
  INSERT INTO room_type_amenities(room_type_id, amenity_id)
  SELECT v_type, id FROM amenities WHERE name IN ('Wi-Fi', 'Điều hòa', 'Phòng tắm riêng');

  INSERT INTO room_types(hotel_id, name, description, capacity, base_price, active)
  VALUES (v_anhoa, 'Suite', '60 m² · phòng khách riêng · bồn tắm', 4, 3500000, TRUE) RETURNING id INTO v_type;
  INSERT INTO rooms(code, name, type, price, capacity, locked, room_type_id, floor_number) VALUES
    ('THU-AH-401', 'Phòng 401 Suite', 'Suite', 3500000, 4, FALSE, v_type, 4);
  INSERT INTO room_type_amenities(room_type_id, amenity_id)
  SELECT v_type, id FROM amenities WHERE name IN ('Wi-Fi', 'Điều hòa', 'Ban công', 'Bồn tắm', 'Minibar');

  -- Loại ngừng bán: không hiện ở catalog
  INSERT INTO room_types(hotel_id, name, description, capacity, base_price, active)
  VALUES (v_anhoa, 'Economy (ngừng bán)', 'Đã ngừng bán', 1, 800000, FALSE) RETURNING id INTO v_retired;
  INSERT INTO rooms(code, name, type, price, capacity, locked, room_type_id, floor_number) VALUES
    ('THU-AH-001', 'Phòng 001 (loại ngừng bán)', 'Economy', 800000, 1, FALSE, v_retired, 0);

  --    Sơn Trà Beach Resort (Đà Nẵng)
  INSERT INTO room_types(hotel_id, name, description, capacity, base_price, active)
  VALUES (v_sontra, 'Standard', '30 m² · 1 giường đôi · nhìn phố', 2, 1600000, TRUE) RETURNING id INTO v_type;
  INSERT INTO rooms(code, name, type, price, capacity, locked, room_type_id, floor_number) VALUES
    ('THU-ST-101', 'Phòng 101', 'Standard', 1600000, 2, FALSE, v_type, 1),
    ('THU-ST-102', 'Phòng 102', 'Standard', 1600000, 2, FALSE, v_type, 1);
  INSERT INTO room_type_amenities(room_type_id, amenity_id)
  SELECT v_type, id FROM amenities WHERE name IN ('Wi-Fi', 'Điều hòa', 'Phòng tắm riêng');

  INSERT INTO room_types(hotel_id, name, description, capacity, base_price, active)
  VALUES (v_sontra, 'Deluxe hướng biển', '36 m² · ban công hướng biển', 3, 2100000, TRUE) RETURNING id INTO v_type;
  INSERT INTO rooms(code, name, type, price, capacity, locked, room_type_id, floor_number) VALUES
    ('THU-ST-201', 'Phòng 201', 'Deluxe', 2100000, 3, FALSE, v_type, 2),
    ('THU-ST-202', 'Phòng 202', 'Deluxe', 2100000, 3, FALSE, v_type, 2);
  INSERT INTO room_type_amenities(room_type_id, amenity_id)
  SELECT v_type, id FROM amenities WHERE name IN ('Wi-Fi', 'Điều hòa', 'Ban công', 'Hướng biển');

  INSERT INTO room_types(hotel_id, name, description, capacity, base_price, active)
  VALUES (v_sontra, 'Family', '45 m² · 2 giường đôi · bồn tắm', 4, 2600000, TRUE) RETURNING id INTO v_type;
  INSERT INTO rooms(code, name, type, price, capacity, locked, room_type_id, floor_number) VALUES
    ('THU-ST-301', 'Phòng 301', 'Family', 2600000, 4, FALSE, v_type, 3);
  INSERT INTO room_type_amenities(room_type_id, amenity_id)
  SELECT v_type, id FROM amenities WHERE name IN ('Wi-Fi', 'Điều hòa', 'Bồn tắm');

  --    Ngũ Hành Sơn Homestay (Đà Nẵng)
  INSERT INTO room_types(hotel_id, name, description, capacity, base_price, active)
  VALUES (v_nhs, 'Phòng đôi', '22 m² · 1 giường đôi · sân vườn', 2, 650000, TRUE) RETURNING id INTO v_type;
  INSERT INTO rooms(code, name, type, price, capacity, locked, room_type_id, floor_number) VALUES
    ('THU-NHS-01', 'Phòng Sen', 'Double', 650000, 2, FALSE, v_type, 1),
    ('THU-NHS-02', 'Phòng Cúc', 'Double', 650000, 2, FALSE, v_type, 1);
  INSERT INTO room_type_amenities(room_type_id, amenity_id)
  SELECT v_type, id FROM amenities WHERE name IN ('Wi-Fi', 'Điều hòa');

  --    Dalat Pine Hill (Đà Lạt)
  INSERT INTO room_types(hotel_id, name, description, capacity, base_price, active)
  VALUES (v_dalat, 'Standard', '26 m² · 1 giường đôi · nhìn đồi thông', 2, 900000, TRUE) RETURNING id INTO v_type;
  INSERT INTO rooms(code, name, type, price, capacity, locked, room_type_id, floor_number) VALUES
    ('THU-DL-101', 'Phòng 101', 'Standard', 900000, 2, FALSE, v_type, 1),
    ('THU-DL-102', 'Phòng 102', 'Standard', 900000, 2, FALSE, v_type, 1);
  INSERT INTO room_type_amenities(room_type_id, amenity_id)
  SELECT v_type, id FROM amenities WHERE name IN ('Wi-Fi', 'Lò sưởi', 'Phòng tắm riêng');

  INSERT INTO room_types(hotel_id, name, description, capacity, base_price, active)
  VALUES (v_dalat, 'Family', '40 m² · 2 giường đôi · lò sưởi', 4, 1500000, TRUE) RETURNING id INTO v_type;
  INSERT INTO rooms(code, name, type, price, capacity, locked, room_type_id, floor_number) VALUES
    ('THU-DL-201', 'Phòng 201', 'Family', 1500000, 4, FALSE, v_type, 2);
  INSERT INTO room_type_amenities(room_type_id, amenity_id)
  SELECT v_type, id FROM amenities WHERE name IN ('Wi-Fi', 'Lò sưởi', 'Ban công');

  -- Ảnh: mặc định không nạp, giao diện hiện khung ảnh tạm. Muốn thử thư viện ảnh, bỏ comment và
  -- thay URL bằng ảnh thật của bạn.
  -- INSERT INTO room_images(room_id, position, url)
  -- SELECT r.id, i.pos, 'https://example.com/anh-phong/' || r.code || '-' || i.pos || '.jpg'
  -- FROM rooms r CROSS JOIN (VALUES (0), (1), (2)) AS i(pos) WHERE r.code LIKE 'THU-%';

  -- 4. Dịch vụ (mỗi khách sạn có dịch vụ riêng; một dịch vụ ngừng bán để kiểm tra lọc)
  INSERT INTO hotel_services(hotel_id, name, description, unit_price, unit, active) VALUES
    (v_anhoa, 'Bữa sáng buffet', 'Phục vụ 6:30–10:00 tại nhà hàng tầng 1', 150000, 'người', TRUE),
    (v_anhoa, 'Đưa đón sân bay Nội Bài', 'Xe 4 chỗ, đặt trước 24 giờ', 350000, 'chuyến', TRUE),
    (v_anhoa, 'Giặt là', 'Trả trong ngày nếu gửi trước 10:00', 50000, 'kg', TRUE),
    (v_anhoa, 'Spa (ngừng bán)', 'Không hiện ở catalog', 500000, 'lượt', FALSE),
    (v_sontra, 'Bữa sáng hướng biển', 'Phục vụ 6:00–10:00', 200000, 'người', TRUE),
    (v_sontra, 'Đưa đón sân bay Đà Nẵng', 'Xe 7 chỗ', 250000, 'chuyến', TRUE),
    (v_sontra, 'Thuê ván lướt sóng', 'Kèm hướng dẫn cơ bản', 300000, 'giờ', TRUE),
    (v_nhs, 'Thuê xe đạp', 'Miễn phí 2 giờ đầu', 50000, 'ngày', TRUE),
    (v_dalat, 'Bữa sáng', 'Bánh mì, phở, cà phê', 90000, 'người', TRUE),
    (v_dalat, 'Thuê xe máy', 'Kèm 2 mũ bảo hiểm', 150000, 'ngày', TRUE);

  -- 5. Điểm đến gần
  INSERT INTO nearby_suggestions(hotel_id, name, category, description, address, latitude, longitude, active) VALUES
    (v_anhoa, 'Hồ Hoàn Kiếm', 'Tham quan', 'Đi bộ 5 phút', 'Hoàn Kiếm, Hà Nội', 21.0287, 105.8524, TRUE),
    (v_anhoa, 'Nhà hát Lớn Hà Nội', 'Tham quan', 'Kiến trúc Pháp, có lịch biểu diễn tối', '1 Tràng Tiền, Hà Nội', 21.0242, 105.8576, TRUE),
    (v_anhoa, 'Phở Thìn Lò Đúc', 'Ăn uống', 'Phở bò tái lăn', '13 Lò Đúc, Hà Nội', 21.0175, 105.8559, TRUE),
    (v_anhoa, 'Quán đã đóng cửa', 'Ăn uống', 'Không hiện ở catalog', NULL, NULL, NULL, FALSE),
    (v_sontra, 'Bán đảo Sơn Trà', 'Tham quan', 'Chùa Linh Ứng, đi xe 20 phút', 'Sơn Trà, Đà Nẵng', 16.1000, 108.2770, TRUE),
    (v_sontra, 'Chợ Hàn', 'Mua sắm', 'Đặc sản Đà Nẵng', '119 Trần Phú, Hải Châu', 16.0680, 108.2240, TRUE),
    (v_nhs, 'Ngũ Hành Sơn', 'Tham quan', 'Động Huyền Không, đi bộ 10 phút', 'Ngũ Hành Sơn, Đà Nẵng', 16.0040, 108.2630, TRUE),
    (v_dalat, 'Hồ Xuân Hương', 'Tham quan', 'Đi bộ 7 phút', 'Phường 1, Đà Lạt', 11.9420, 108.4410, TRUE),
    (v_dalat, 'Chợ đêm Đà Lạt', 'Ăn uống', 'Bánh tráng nướng, sữa đậu nành', 'Nguyễn Thị Minh Khai, Đà Lạt', 11.9430, 108.4370, TRUE);

  -- 6. Một đơn ĐÃ XÁC NHẬN giữ An Hòa Phòng 201 trong 2 đêm (hôm nay + 7 và + 8), để thử lọc phòng trống.
  --    Tìm checkIn = hôm nay + 7: An Hòa không còn Deluxe. Chủ đơn là tài khoản kỹ thuật bị khóa.
  INSERT INTO app_users(email, password_hash, role, enabled, full_name)
  VALUES ('thu-giu-cho@anhoa.test', '!not-a-password', 'CUSTOMER', FALSE, '[THỬ] Khách giữ chỗ')
  RETURNING id INTO v_guest;
  SELECT id INTO v_room FROM rooms WHERE code = 'THU-AH-201';
  INSERT INTO bookings(room_id, customer_id, room_name, customer_name, customer_email, check_in,
                       check_out, guests, price_per_night, total_price, status, request_key,
                       booking_code, hotel_id, confirmed_at)
  VALUES (v_room, v_guest, 'Phòng 201', '[THỬ] Khách giữ chỗ', 'thu-giu-cho@anhoa.test',
          current_date + 7, current_date + 9, 2, 1600000, 3200000, 'CONFIRMED',
          'seed-thu-201', 'THU-BOOKING-201', v_anhoa, now())
  RETURNING id INTO v_booking;
  INSERT INTO booking_rooms(booking_id, room_id, room_label_snapshot, price_per_night,
                            number_of_nights, subtotal)
  VALUES (v_booking, v_room, 'Phòng 201', 1600000, 2, 3200000)
  RETURNING id INTO v_line;
  INSERT INTO room_inventory(room_id, stay_date, state, booking_room_id)
  VALUES (v_room, current_date + 7, 'BOOKED', v_line),
         (v_room, current_date + 8, 'BOOKED', v_line);

  RAISE NOTICE 'Đã nạp 4 khách sạn thử: An Hòa %, Sơn Trà %, Ngũ Hành Sơn %, Dalat Pine Hill %. An Hòa Phòng 201 đã bán đêm % và %.',
    v_anhoa, v_sontra, v_nhs, v_dalat, current_date + 7, current_date + 8;
END $$;

COMMIT;

-- Kiểm tra nhanh sau khi nạp
SELECT h.id AS hotel_id, h.name AS khach_san, h.city AS thanh_pho, t.name AS loai_phong,
       t.base_price, t.capacity, t.active,
       count(r.id) FILTER (WHERE NOT r.locked) AS phong_mo_ban
FROM hotels h
JOIN room_types t ON t.hotel_id = h.id
LEFT JOIN rooms r ON r.room_type_id = t.id
WHERE h.name LIKE '[THỬ]%'
GROUP BY h.id, h.name, h.city, t.id, t.name, t.base_price, t.capacity, t.active
ORDER BY h.id, t.base_price;
