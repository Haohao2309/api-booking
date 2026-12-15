-- BỘ DỮ LIỆU TEST LỚN (api-booking, PostgreSQL). Chỉ dùng cho database local/test.
-- KHÔNG chạy trên database thật.
--
-- Điều kiện: backend đã khởi động ít nhất một lần để Flyway áp dụng đến V17.
-- Chạy (PowerShell, tên database lấy từ DB_URL trong .env, ví dụ booking):
--   $env:PGCLIENTENCODING = 'UTF8'
--   & 'C:\Program Files\PostgreSQL\18\bin\psql.exe' -h localhost -p 5432 -U postgres -d booking -v ON_ERROR_STOP=1 -f scripts/dev/seed-test-data.sql
-- Xóa:   cùng lệnh với -f scripts/dev/remove-seed-test-data.sql
-- PGCLIENTENCODING=UTF8 bắt buộc trên Windows, nếu không tiếng Việt bị lỗi mã hóa.
-- Chạy lại an toàn: đã có dữ liệu test thì không thêm gì (xóa trước nếu muốn nạp lại).
-- Kết quả cố định giữa các lần nạp (setseed), ngày tháng tính theo hôm nay.
--
-- Dấu nhận diện: khách sạn "[TEST] ...", mã phòng "TST-...", email "@seed.test",
-- mã đơn "TST-...", mã thanh toán "WBOTTQ...", mã số thuế đối tác "TST...".
--
-- TÀI KHOẢN (mật khẩu chung: Test@12345)
--   admin1@seed.test, admin2@seed.test                 ADMIN
--   letan1@seed.test … letan4@seed.test                RECEPTIONIST
--   khach01@seed.test … khach60@seed.test              CUSTOMER (khach58–60 bị khóa)
--
-- NỘI DUNG
--   30 khách sạn ở 15 thành phố; 3–5 loại phòng mỗi khách sạn (một số loại ngừng bán);
--   2–6 phòng mỗi loại (một số phòng ngừng bán); tiện ích, dịch vụ thêm, gợi ý lân cận.
--   Đơn từ 75 ngày trước tới 120 ngày sau, đủ trạng thái:
--     COMPLETED / CANCELLED / EXPIRED trong quá khứ; CHECKED_IN hoặc CONFIRMED (chờ nhận phòng) hôm nay;
--     CONFIRMED / PENDING / CANCELLED / EXPIRED trong tương lai.
--   PENDING: phần lớn không có hạn giữ (chờ lễ tân xác nhận); một số giữ thêm 2 giờ kể từ lúc nạp
--   kèm yêu cầu chuyển khoản đang mở (thử màn thanh toán QR); một số bị chuyển sai số tiền.
--   Thanh toán VietQR toàn bộ hoặc cọc 30%; tiền tới muộn chờ đối soát; hoàn tiền đang xử lý và đã hoàn.
--   15 đối tác liên kết với phòng.
--   Không tạo email trong hàng đợi (không gửi thư thật dù MAIL_ENABLED=true).

BEGIN;

DO $$
DECLARE
  pw CONSTANT TEXT := '$2a$10$49b5gcYnrYRP2jbLh73JHOZ5k62CH6HUMgMXWbsw0ylQqMbdspJNy';
  tz CONSTANT TEXT := 'Asia/Ho_Chi_Minh';
  today DATE := (now() AT TIME ZONE 'Asia/Ho_Chi_Minh')::date;
  cities TEXT[][] := ARRAY[
    ['Hà Nội','21.0285','105.8542'], ['TP. Hồ Chí Minh','10.7769','106.7009'], ['Đà Nẵng','16.0544','108.2022'],
    ['Hội An','15.8801','108.3380'], ['Nha Trang','12.2388','109.1967'], ['Đà Lạt','11.9404','108.4583'],
    ['Phú Quốc','10.2899','103.9840'], ['Huế','16.4637','107.5909'], ['Sa Pa','22.3364','103.8438'],
    ['Hạ Long','20.9101','107.1839'], ['Vũng Tàu','10.3460','107.0843'], ['Quy Nhơn','13.7820','109.2197'],
    ['Cần Thơ','10.0452','105.7469'], ['Ninh Bình','20.2506','105.9745'], ['Mũi Né','10.9333','108.2833']];
  kinds TEXT[] := ARRAY['Khách sạn','Resort','Homestay','Boutique Hotel','Villa','Hotel & Spa'];
  names TEXT[] := ARRAY['Bình Minh','Hoa Sen','Ngọc Lan','Sao Mai','Biển Ngọc','Mây Trắng','Phố Cổ',
    'Thông Xanh','Hướng Dương','Trúc Lâm','Cát Vàng','Ánh Dương','Hải Âu','Lá Phong','Sông Hương',
    'Đồi Cỏ','Gió Biển','Hoàng Gia','Thiên Đường','An Nhiên','Tre Xanh','Hồng Hạc','Vịnh Ngọc',
    'Phù Sa','Mộc Miên','Sen Hồng','Đá Xanh','Sương Mai','Nắng Vàng','Bến Thuyền'];
  streets TEXT[] := ARRAY['Trần Phú','Lê Lợi','Nguyễn Huệ','Hai Bà Trưng','Lý Thường Kiệt','Phan Chu Trinh',
    'Bạch Đằng','Hùng Vương','Quang Trung','Nguyễn Trãi'];
  -- name, description, capacity, price multiplier
  tmpl TEXT[][] := ARRAY[
    ['Standard','18 m² · 1 giường đôi','2','1.0'], ['Superior','22 m² · 1 giường đôi hoặc 2 giường đơn','2','1.25'],
    ['Deluxe','28 m² · giường king · cửa sổ lớn','2','1.6'], ['Executive','32 m² · khu làm việc riêng','2','2.0'],
    ['Family','40 m² · 2 giường đôi','4','2.1'], ['Bungalow','Nhà gỗ riêng · sân vườn','3','2.4'],
    ['Suite','55 m² · phòng khách riêng · bồn tắm','3','3.0'], ['Dorm','Giường tầng · tủ khóa riêng','1','0.45']];
  amen TEXT[] := ARRAY['Wi-Fi','Điều hòa','Bàn làm việc','Ban công','Phòng tắm riêng','Bồn tắm','Minibar',
    'Hướng biển','Lò sưởi','TV màn hình phẳng','Két an toàn','Máy pha cà phê','Bếp nhỏ','Hồ bơi riêng'];
  svc TEXT[][] := ARRAY[
    ['Bữa sáng buffet','Phục vụ 6:30–10:00','80000','250000','người'],
    ['Đưa đón sân bay','Xe riêng, đặt trước 24 giờ','200000','450000','chuyến'],
    ['Giặt là','Trả trong ngày nếu gửi trước 10:00','40000','60000','kg'],
    ['Spa thư giãn','Massage 60 phút','350000','800000','lượt'],
    ['Thuê xe máy','Kèm 2 mũ bảo hiểm','120000','180000','ngày'],
    ['Tour trong ngày','Hướng dẫn viên tiếng Việt','300000','900000','người'],
    ['Trả phòng muộn','Đến 16:00','200000','500000','lượt']];
  sug TEXT[][] := ARRAY[['Chợ đêm','Mua sắm','Đặc sản và đồ lưu niệm'],['Quảng trường trung tâm','Tham quan','Đi bộ buổi tối'],
    ['Bảo tàng thành phố','Tham quan','Mở cửa 8:00–17:00'],['Quán phở gia truyền','Ăn uống','Mở từ 6:00'],
    ['Cà phê view đẹp','Ăn uống','Không gian rộng, có chỗ đậu xe'],['Công viên nước','Giải trí','Phù hợp gia đình'],
    ['Nhà hàng hải sản','Ăn uống','Đặt bàn trước cuối tuần']];
  ho TEXT[] := ARRAY['Nguyễn','Trần','Lê','Phạm','Hoàng','Huỳnh','Phan','Vũ','Võ','Đặng','Bùi','Đỗ','Hồ','Ngô','Dương'];
  dem TEXT[] := ARRAY['Văn','Thị','Minh','Thanh','Ngọc','Hoài','Quốc','Gia','Bảo','Thu','Đức','Khánh'];
  ten TEXT[] := ARRAY['An','Bình','Chi','Dũng','Giang','Hà','Hải','Hằng','Hiếu','Hoa','Huy','Khoa','Lan',
    'Linh','Long','Mai','Nam','Nga','Phúc','Phương','Quân','Quyên','Sơn','Tâm','Thảo','Trang','Tú','Uyên','Vy','Yến'];
  admins BIGINT[] := '{}'; desk BIGINT[] := '{}'; guests BIGINT[] := '{}';
  v_hotel BIGINT; v_type BIGINT; v_room BIGINT; v_user BIGINT; v_booking BIGINT; v_line BIGINT;
  v_pay BIGINT; v_partner BIGINT;
  i INT; j INT; k INT; n_types INT; n_rooms INT; tier NUMERIC; base NUMERIC; city INT;
  first_tmpl INT; cin_time TIME; r RECORD; d DATE; nights INT; st TEXT; cin DATE; cout DATE;
  guest BIGINT; gname TEXT; gemail TEXT; total NUMERIC; svc_total NUMERIC; created TIMESTAMPTZ;
  arrival TIMESTAMPTZ; hold TIMESTAMPTZ; staff BIGINT; opt TEXT; amount NUMERIC; nb INT := 0; np INT := 0;
  paid BOOLEAN; s RECORD; qty NUMERIC; refnum TEXT;
BEGIN
  IF EXISTS (SELECT 1 FROM hotels WHERE name LIKE '[TEST]%') THEN
    RAISE NOTICE 'Dữ liệu test đã có, bỏ qua. Chạy remove-seed-test-data.sql nếu muốn nạp lại.';
    RETURN;
  END IF;
  PERFORM setseed(0.4242);

  -- 1. Tài khoản
  FOR i IN 1..2 LOOP
    INSERT INTO app_users(email,password_hash,role,enabled,full_name,phone)
    VALUES ('admin'||i||'@seed.test', pw, 'ADMIN', TRUE, '[TEST] Quản trị '||i, '0977000'||lpad(i::text,3,'0'))
    RETURNING id INTO v_user;
    INSERT INTO user_roles(user_id,role_id) SELECT v_user, id FROM roles WHERE name='ADMIN';
    admins := admins || v_user;
  END LOOP;
  FOR i IN 1..4 LOOP
    INSERT INTO app_users(email,password_hash,role,enabled,full_name,phone)
    VALUES ('letan'||i||'@seed.test', pw, 'RECEPTIONIST', TRUE, '[TEST] Lễ tân '||i, '0977100'||lpad(i::text,3,'0'))
    RETURNING id INTO v_user;
    INSERT INTO user_roles(user_id,role_id) SELECT v_user, id FROM roles WHERE name='RECEPTIONIST';
    desk := desk || v_user;
  END LOOP;
  FOR i IN 1..60 LOOP
    INSERT INTO app_users(email,password_hash,role,enabled,full_name,phone,last_login)
    VALUES ('khach'||lpad(i::text,2,'0')||'@seed.test', pw, 'CUSTOMER', i <= 57,
            ho[1+floor(random()*15)]||' '||dem[1+floor(random()*12)]||' '||ten[1+floor(random()*30)],
            '0977200'||lpad(i::text,3,'0'),
            CASE WHEN random() < 0.7 THEN now() - (random()*30)*interval '1 day' END)
    RETURNING id INTO v_user;
    INSERT INTO user_roles(user_id,role_id) SELECT v_user, id FROM roles WHERE name='CUSTOMER';
    IF i <= 57 THEN guests := guests || v_user; END IF;
  END LOOP;

  -- 2. Tiện ích dùng chung
  INSERT INTO amenities(name, active) SELECT a, TRUE FROM unnest(amen) a ON CONFLICT (name) DO NOTHING;

  -- 3. Khách sạn, loại phòng, phòng, dịch vụ, gợi ý
  FOR i IN 1..30 LOOP
    city := 1 + ((i - 1) % 15);
    tier := CASE WHEN i % 3 = 0 THEN 2.6 WHEN i % 3 = 1 THEN 1.0 ELSE 0.6 END;
    base := round((600000 + random()*500000) * tier / 50000) * 50000;
    cin_time := (ARRAY[TIME '13:00', TIME '14:00', TIME '14:00', TIME '15:00'])[1+floor(random()*4)];
    INSERT INTO hotels(name,address,city,contact_email,phone,latitude,longitude,timezone,check_in_time,check_out_time,cancellation_policy)
    VALUES ('[TEST] '||kinds[1+((i*7) % 6)]||' '||names[i], (10+floor(random()*190))::int||' '||streets[1+floor(random()*10)],
            cities[city][1], 'lienhe'||i||'@seed.test', '0298'||lpad((100000+i)::text,6,'0'),
            cities[city][2]::numeric + (random()-0.5)/50, cities[city][3]::numeric + (random()-0.5)/50, tz,
            cin_time, (ARRAY[TIME '11:00', TIME '12:00'])[1+floor(random()*2)], 'FULL_REFUND_24H_V1')
    RETURNING id INTO v_hotel;

    n_types := 3 + floor(random()*3);
    first_tmpl := CASE WHEN kinds[1+((i*7) % 6)] = 'Homestay' THEN 8 ELSE 1 + floor(random()*2) END;
    FOR j IN 0..n_types-1 LOOP
      k := 1 + ((first_tmpl - 1 + j * CASE WHEN n_types <= 4 THEN 1 + (i % 2) ELSE 1 END) % 8);
      INSERT INTO room_types(hotel_id,name,description,capacity,base_price,active)
      VALUES (v_hotel, tmpl[k][1], tmpl[k][2], tmpl[k][3]::int,
              greatest(150000, round(base * tmpl[k][4]::numeric / 10000) * 10000),
              NOT (j = n_types-1 AND random() < 0.25))
      RETURNING id INTO v_type;
      INSERT INTO room_type_amenities(room_type_id, amenity_id)
      SELECT v_type, id FROM amenities WHERE name = ANY(amen) ORDER BY random() LIMIT 3 + floor(random()*4);
      n_rooms := 2 + floor(random()*5);
      FOR k IN 1..n_rooms LOOP
        INSERT INTO rooms(code,name,type,price,capacity,locked,room_type_id,floor_number)
        SELECT 'TST-'||lpad(i::text,2,'0')||'-'||(j+1)||lpad(k::text,2,'0'), 'Phòng '||(j+1)||lpad(k::text,2,'0'),
               t.name, t.base_price, t.capacity, random() < 0.06, t.id, j+1
        FROM room_types t WHERE t.id = v_type;
      END LOOP;
    END LOOP;

    FOR j IN 1..7 LOOP
      CONTINUE WHEN random() < 0.35;
      INSERT INTO hotel_services(hotel_id,name,description,unit_price,unit,active)
      VALUES (v_hotel, svc[j][1], svc[j][2],
              round((svc[j][3]::numeric + random()*(svc[j][4]::numeric - svc[j][3]::numeric)) / 10000) * 10000,
              svc[j][5], random() > 0.1);
    END LOOP;
    FOR j IN 1..7 LOOP
      CONTINUE WHEN random() < 0.5;
      INSERT INTO nearby_suggestions(hotel_id,name,category,description,address,latitude,longitude,active)
      VALUES (v_hotel, sug[j][1]||' '||cities[city][1], sug[j][2], sug[j][3], cities[city][1],
              cities[city][2]::numeric + (random()-0.5)/30, cities[city][3]::numeric + (random()-0.5)/30, random() > 0.1);
    END LOOP;
  END LOOP;

  -- 4. Đơn đặt phòng theo dòng thời gian của từng phòng (không chồng đêm)
  FOR r IN
    SELECT ro.id room_id, ro.code, t.id type_id, t.name type_name, t.capacity, t.base_price,
           h.id hotel_id, h.check_in_time
    FROM rooms ro JOIN room_types t ON t.id = ro.room_type_id JOIN hotels h ON h.id = t.hotel_id
    WHERE ro.code LIKE 'TST-%' AND NOT ro.locked AND t.active ORDER BY ro.id
  LOOP
    CONTINUE WHEN random() < 0.35;
    d := today - 75 + floor(random()*8)::int;
    WHILE d < today + 120 LOOP
      nights := 1 + floor(random()*4)::int + CASE WHEN random() < 0.1 THEN 4 ELSE 0 END;
      cin := d; cout := d + nights;
      IF cout <= today THEN
        st := CASE WHEN random() < 0.72 THEN 'COMPLETED' WHEN random() < 0.7 THEN 'CANCELLED' ELSE 'EXPIRED' END;
      ELSIF cin <= today THEN
        st := CASE WHEN random() < 0.8 THEN 'CHECKED_IN' ELSE 'CONFIRMED' END;
      ELSE
        st := CASE WHEN random() < 0.55 THEN 'CONFIRMED' WHEN random() < 0.45 THEN 'PENDING'
                   WHEN random() < 0.65 THEN 'CANCELLED' ELSE 'EXPIRED' END;
      END IF;

      guest := guests[1 + floor(random()*array_length(guests,1))];
      SELECT full_name, email INTO gname, gemail FROM app_users WHERE id = guest;
      arrival := (cin + r.check_in_time) AT TIME ZONE tz;
      created := least(now() - interval '5 minutes', arrival - (1 + random()*25) * interval '1 day');
      hold := NULL;
      IF st = 'PENDING' AND random() < 0.4 THEN hold := now() + interval '2 hours'; END IF;
      IF st = 'EXPIRED' THEN
        created := least(created, now() - interval '1 hour' - random() * interval '3 days');
        hold := created + interval '15 minutes';
      END IF;
      total := r.base_price * nights;
      staff := desk[1 + floor(random()*array_length(desk,1))];
      nb := nb + 1;

      INSERT INTO bookings(room_id,customer_id,room_name,customer_name,customer_email,check_in,check_out,guests,
        price_per_night,total_price,status,request_key,created_at,booking_code,hotel_id,room_type_id,room_count,note,
        cancellation_policy_snapshot,check_in_at,free_cancel_until,hotel_timezone_snapshot,hold_expires_at,
        confirmed_at,confirmed_by,checked_in_at,checked_in_by,checked_out_at,checked_out_by,
        cancelled_at,cancelled_by,cancellation_reason)
      VALUES (r.room_id, guest, r.type_name, gname, gemail, cin, cout, 1 + floor(random()*r.capacity)::int,
        r.base_price, total, st, 'seed-'||nb, created, 'TST-'||lpad(nb::text,6,'0'), r.hotel_id, r.type_id, 1,
        CASE WHEN random() < 0.15 THEN (ARRAY['Phòng tầng cao nếu có','Đến muộn khoảng 22:00','Cần nôi cho em bé','Kỷ niệm ngày cưới','Không hút thuốc'])[1+floor(random()*5)] END,
        'FULL_REFUND_24H_V1', arrival, arrival - interval '24 hours', tz, hold,
        CASE WHEN st IN ('CONFIRMED','CHECKED_IN','COMPLETED') THEN created + interval '12 minutes' END,
        CASE WHEN st IN ('CONFIRMED','CHECKED_IN','COMPLETED') AND random() < 0.4 THEN staff END,
        CASE WHEN st IN ('CHECKED_IN','COMPLETED') THEN arrival + random() * interval '5 hours' END,
        CASE WHEN st IN ('CHECKED_IN','COMPLETED') THEN staff END,
        CASE WHEN st = 'COMPLETED' THEN ((cout + TIME '10:30') AT TIME ZONE tz) + random() * interval '90 minutes' END,
        CASE WHEN st = 'COMPLETED' THEN staff END,
        CASE WHEN st = 'CANCELLED' THEN least(now(), created + random() * (arrival - created)) END,
        CASE WHEN st = 'CANCELLED' THEN CASE WHEN random() < 0.7 THEN guest ELSE staff END END,
        CASE WHEN st = 'CANCELLED' THEN (ARRAY['Khách hàng hủy','Đổi kế hoạch','Khách gọi điện hủy','Trùng lịch công tác','Chuyến bay bị hủy'])[1+floor(random()*5)] END)
      RETURNING id INTO v_booking;

      INSERT INTO booking_rooms(booking_id,room_id,room_label_snapshot,price_per_night,number_of_nights,subtotal)
      VALUES (v_booking, r.room_id, r.code||' · '||r.type_name, r.base_price, nights, total)
      RETURNING id INTO v_line;
      IF st IN ('PENDING','CONFIRMED','CHECKED_IN','COMPLETED') THEN
        INSERT INTO room_inventory(room_id,stay_date,state,booking_room_id,hold_expires_at)
        SELECT r.room_id, g::date, CASE WHEN st = 'PENDING' THEN 'HELD' ELSE 'BOOKED' END, v_line,
               CASE WHEN st = 'PENDING' THEN hold END
        FROM generate_series(cin, cout - 1, interval '1 day') g;
      END IF;

      -- Dịch vụ thêm
      svc_total := 0;
      IF random() < 0.25 THEN
        FOR s IN SELECT * FROM hotel_services WHERE hotel_id = r.hotel_id AND active ORDER BY random() LIMIT 1 + floor(random()*2) LOOP
          qty := 1 + floor(random()*4);
          INSERT INTO booking_services(booking_id,service_id,service_name_snapshot,unit_snapshot,quantity,unit_price,subtotal)
          VALUES (v_booking, s.id, s.name, s.unit, qty, s.unit_price, qty * s.unit_price);
          svc_total := svc_total + qty * s.unit_price;
        END LOOP;
        IF svc_total > 0 THEN
          total := total + svc_total;
          UPDATE bookings SET total_price = total WHERE id = v_booking;
        END IF;
      END IF;

      -- Thanh toán và hoàn tiền
      opt := CASE WHEN random() < 0.6 THEN 'FULL' ELSE 'DEPOSIT' END;
      amount := CASE WHEN opt = 'FULL' THEN total ELSE round(total * 0.30 / 1000) * 1000 END;
      paid := (st IN ('CONFIRMED','CHECKED_IN','COMPLETED') AND random() < 0.65) OR (st = 'CANCELLED' AND random() < 0.4);
      v_pay := NULL;
      IF paid THEN
        np := np + 1;
        refnum := 'WBOTTQ'||translate(lpad(to_hex(np),7,'0'),'01','ZY');
        INSERT INTO payments(booking_id,provider,merchant_reference,provider_transaction_id,amount,currency,status,request_key,
          payment_option,expires_at,received_amount,applied_to_booking,confirmed_by,paid_at,created_at,updated_at)
        VALUES (v_booking,'VIETQR',refnum,'FT'||lpad(np::text,10,'0'),amount,'VND','PAID','seed-pay-'||np,opt,
          created + interval '15 minutes', amount, TRUE, CASE WHEN random() < 0.15 THEN admins[1] END,
          created + interval '6 minutes', created + interval '2 minutes', created + interval '6 minutes')
        RETURNING id INTO v_pay;
        IF st = 'CANCELLED' THEN
          INSERT INTO refunds(payment_id,idempotency_key,amount,reason,status,provider_refund_id,refunded_at,requested_by,completed_by,created_at,updated_at)
          SELECT v_pay, 'RF-'||refnum, amount, 'Hủy đơn: '||b.cancellation_reason,
                 CASE WHEN x THEN 'REFUNDED' ELSE 'PENDING' END,
                 CASE WHEN x THEN 'FTR'||lpad(np::text,9,'0') END,
                 CASE WHEN x THEN b.cancelled_at + interval '1 day' END,
                 b.cancelled_by, CASE WHEN x THEN admins[1] END, b.cancelled_at, b.cancelled_at
          FROM bookings b, (SELECT random() < 0.5 AS x) f WHERE b.id = v_booking;
        END IF;
      ELSIF st = 'PENDING' AND hold IS NOT NULL AND random() < 0.6 THEN
        np := np + 1;
        refnum := 'WBOTTQ'||translate(lpad(to_hex(np),7,'0'),'01','ZY');
        INSERT INTO payments(booking_id,provider,merchant_reference,amount,currency,status,request_key,payment_option,
          expires_at,received_amount,review_reason,provider_transaction_id,created_at)
        SELECT v_booking,'VIETQR',refnum,amount,'VND','PENDING','seed-pay-'||np,opt,hold,
          CASE WHEN m THEN amount - 50000 END, CASE WHEN m THEN 'AMOUNT_MISMATCH' END,
          CASE WHEN m THEN 'FT'||lpad(np::text,10,'0') END, now() - interval '3 minutes'
        FROM (SELECT random() < 0.2 AS m) f;
      ELSIF st = 'EXPIRED' AND random() < 0.4 THEN
        np := np + 1;
        refnum := 'WBOTTQ'||translate(lpad(to_hex(np),7,'0'),'01','ZY');
        IF random() < 0.3 THEN
          -- Tiền tới sau khi hết giữ phòng: chờ ADMIN hoàn
          INSERT INTO payments(booking_id,provider,merchant_reference,provider_transaction_id,amount,currency,status,request_key,
            payment_option,expires_at,received_amount,applied_to_booking,review_reason,paid_at,created_at)
          VALUES (v_booking,'VIETQR',refnum,'FT'||lpad(np::text,10,'0'),amount,'VND','PAID','seed-pay-'||np,opt,
            hold, amount, FALSE, 'LATE_PAYMENT', hold + interval '40 minutes', created + interval '1 minute');
        ELSE
          INSERT INTO payments(booking_id,provider,merchant_reference,amount,currency,status,request_key,payment_option,expires_at,created_at)
          VALUES (v_booking,'VIETQR',refnum,amount,'VND','EXPIRED','seed-pay-'||np,opt,hold,created + interval '1 minute');
        END IF;
      END IF;

      d := cout + CASE WHEN cout <= today THEN floor(random()*9)::int ELSE 2 + floor(random()*14)::int END;
    END LOOP;
  END LOOP;

  -- 5. Đối tác
  FOR i IN 1..15 LOOP
    INSERT INTO partners(name,contact,tax_code,address)
    VALUES ('[TEST] '||(ARRAY['Công ty Du lịch','Công ty Lữ hành','Hộ kinh doanh','Công ty Quản lý BĐS','Công ty TNHH Dịch vụ'])[1+(i%5)]||' '||names[31-i],
            '0905'||lpad((300000+i)::text,6,'0')||' · lienhe'||i||'@doitac.seed.test', 'TST'||lpad(i::text,7,'0'),
            cities[1+(i%15)][1])
    RETURNING id INTO v_partner;
    INSERT INTO partner_room(partner_id, room_id)
    SELECT v_partner, id FROM rooms WHERE code LIKE 'TST-%' ORDER BY random() LIMIT 3 + floor(random()*8)
    ON CONFLICT DO NOTHING;
  END LOOP;

  RAISE NOTICE 'Đã nạp: 66 tài khoản, 30 khách sạn, % đơn, % giao dịch thanh toán.', nb, np;
END $$;

COMMIT;

-- Tổng quan sau khi nạp
SELECT 'Khách sạn' AS muc, count(*) AS so_luong FROM hotels WHERE name LIKE '[TEST]%'
UNION ALL SELECT 'Loại phòng', count(*) FROM room_types t JOIN hotels h ON h.id=t.hotel_id WHERE h.name LIKE '[TEST]%'
UNION ALL SELECT 'Phòng', count(*) FROM rooms WHERE code LIKE 'TST-%'
UNION ALL SELECT 'Tài khoản', count(*) FROM app_users WHERE email LIKE '%@seed.test'
UNION ALL SELECT 'Đơn · '||status, count(*) FROM bookings WHERE booking_code LIKE 'TST-%' GROUP BY status
UNION ALL SELECT 'Thanh toán · '||p.status||coalesce(' · '||p.review_reason,''), count(*) FROM payments p WHERE p.merchant_reference LIKE 'WBOTTQ%' GROUP BY p.status, p.review_reason
UNION ALL SELECT 'Hoàn tiền · '||r.status, count(*) FROM refunds r JOIN payments p ON p.id=r.payment_id WHERE p.merchant_reference LIKE 'WBOTTQ%' GROUP BY r.status
UNION ALL SELECT 'Đối tác', count(*) FROM partners WHERE tax_code LIKE 'TST%'
ORDER BY 1;
