package com.example.api_booking.business;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.mock.web.MockHttpSession;

/** Booking rules DP-xx: API contract sections 4, 11, 13. */
class BookingBusinessTests extends BusinessTestSupport {
  private MockHttpSession guest;
  private MockHttpSession other;
  private final LocalDate in = today().plusDays(10);

  @BeforeAll
  void people() throws Exception {
    guest = customer();
    other = customer();
  }

  @Test
  @DisplayName("DP-01: Tổng tiền = giá × số đêm × số phòng + đơn giá dịch vụ × số lượng")
  void totalCountsEveryRoomNightAndService() throws Exception {
    long hotel = hotel();
    long type = roomType(hotel, "1000000", 2, 2);
    long breakfast = service(hotel, "150000", true);
    long spa = service(hotel, "500000", true);
    var reply =
        book(guest, key(),
                stay(type, in, in.plusDays(3), 4, 2,
                    ",\"services\":[{\"serviceId\":" + breakfast + ",\"quantity\":4},{\"serviceId\":" + spa
                        + ",\"quantity\":1.5}]"))
            .expect(201);
    // Rooms: 1.000.000 × 3 nights × 2 rooms. Services: 150.000 × 4 + 500.000 × 1,5.
    assertThat(reply.money("$.data.roomsTotal")).isEqualByComparingTo("6000000");
    assertThat(reply.money("$.data.servicesTotal")).isEqualByComparingTo("1350000");
    assertThat(reply.money("$.data.booking.totalPrice")).isEqualByComparingTo("7350000");
    assertThat(reply.<List<Object>>get("$.data.rooms")).hasSize(2);
  }

  @ParameterizedTest(name = "{0} đêm → {1}")
  @CsvSource({"-1,400", "0,400", "1,201", "30,201", "31,400"})
  @DisplayName("DP-02: Kỳ lưu trú từ 1 đến 30 đêm")
  void stayLength(int nights, int status) throws Exception {
    book(guest, roomType(hotel(), "1000000", 2, 1), in, in.plusDays(nights)).expect(status);
  }

  @ParameterizedTest(name = "{0} khách, {1} phòng loại 2 người → {2}")
  @CsvSource({"1,2,400", "2,2,201", "4,2,201", "5,2,400", "2,1,201", "3,1,400"})
  @DisplayName("DP-03: Số khách từ số phòng đến sức chứa × số phòng")
  void guestsFitTheRooms(int guests, int rooms, int status) throws Exception {
    long type = roomType(hotel(), "1000000", 2, 2);
    book(guest, key(), stay(type, in, in.plusDays(1), guests, rooms, "")).expect(status);
  }

  @ParameterizedTest(name = "{0} phòng → {1}")
  @CsvSource({"0,400", "1,201", "10,201", "11,400"})
  @DisplayName("DP-04: Mỗi đơn từ 1 đến 10 phòng")
  void roomsPerBooking(int rooms, int status) throws Exception {
    long type = roomType(hotel(), "1000000", 2, 11);
    book(guest, key(), stay(type, in, in.plusDays(1), Math.max(rooms, 1), rooms, "")).expect(status);
  }

  @ParameterizedTest(name = "hôm nay cộng {0} ngày → {1}")
  @CsvSource({"-1,400", "0,201"})
  @DisplayName("DP-05: Nhận phòng sớm nhất là hôm nay theo giờ khách sạn")
  void earliestArrival(int days, int status) throws Exception {
    LocalDate arrival = today().plusDays(days);
    book(guest, roomType(hotel(), "1000000", 2, 1), arrival, arrival.plusDays(1)).expect(status);
  }

  @ParameterizedTest(name = "số lượng {0} → {1}")
  @CsvSource({"0,400", "0.01,201", "1000,201", "1000.01,400"})
  @DisplayName("DP-06: Số lượng mỗi dịch vụ từ 0,01 đến 1000")
  void serviceQuantity(String quantity, int status) throws Exception {
    long hotel = hotel();
    long type = roomType(hotel, "1000000", 2, 1);
    String chosen =
        ",\"services\":[{\"serviceId\":" + service(hotel, "150000", true) + ",\"quantity\":" + quantity + "}]";
    book(guest, key(), stay(type, in, in.plusDays(1), 1, 1, chosen)).expect(status);
  }

  @Test
  @DisplayName("DP-07: Dịch vụ phải đang bán và không chọn trùng")
  void servicesAreOnSaleAndChosenOnce() throws Exception {
    long hotel = hotel();
    long type = roomType(hotel, "1000000", 2, 1);
    String breakfast = "{\"serviceId\":" + service(hotel, "150000", true) + ",\"quantity\":1}";
    String retired = "{\"serviceId\":" + service(hotel, "150000", false) + ",\"quantity\":1}";
    book(guest, key(), stay(type, in, in.plusDays(1), 1, 1, ",\"services\":[" + breakfast + "," + breakfast + "]"))
        .expect(400);
    book(guest, key(), stay(type, in, in.plusDays(1), 1, 1, ",\"services\":[" + retired + "]")).expect(400);
    // The refused requests kept nothing: the only room is still for sale.
    book(other, type, in, in.plusDays(1)).expect(201);
  }

  @ParameterizedTest(name = "{0} ký tự → {1}")
  @CsvSource({"500,201", "501,400"})
  @DisplayName("DP-08: Ghi chú tối đa 500 ký tự")
  void noteLength(int length, int status) throws Exception {
    long type = roomType(hotel(), "1000000", 2, 1);
    book(guest, key(), stay(type, in, in.plusDays(1), 1, 1, ",\"note\":\"" + "ă".repeat(length) + "\""))
        .expect(status);
  }

  @ParameterizedTest(name = "{0} ký tự → {1}")
  @CsvSource({"7,400", "8,201", "100,201", "101,400"})
  @DisplayName("DP-09: Idempotency-Key dài 8–100 ký tự")
  void idempotencyKeyLength(int length, int status) throws Exception {
    long type = roomType(hotel(), "1000000", 2, 1);
    String unique = String.format("%07d", next());
    String key = unique + "k".repeat(length - unique.length());
    book(guest, key, stay(type, in, in.plusDays(1), 1, 1, "")).expect(status);
  }

  @Test
  @DisplayName("DP-10: Hai khách dùng cùng Idempotency-Key vẫn là hai đơn riêng")
  void keysBelongToTheCustomer() throws Exception {
    long type = roomType(hotel(), "1000000", 2, 2);
    String key = key();
    String body = stay(type, in, in.plusDays(1), 1, 1, "");
    long mine = book(guest, key, body).expect(201).id("$.data.booking.id");
    long theirs = book(other, key, body).expect(201).id("$.data.booking.id");
    assertThat(theirs).isNotEqualTo(mine);
    detail(other, mine).expect(404, "BOOKING_NOT_FOUND");
  }

  @Test
  @DisplayName("DP-11: Không đủ số phòng thì từ chối cả đơn và không giữ phòng nào")
  void allRoomsOrNothing() throws Exception {
    long type = roomType(hotel(), "1000000", 2, 2);
    booked(guest, type, in, in.plusDays(1));
    book(other, key(), stay(type, in, in.plusDays(1), 2, 2, "")).expect(409, "ROOM_NOT_AVAILABLE");
    // The second room was not kept by the refused booking.
    book(other, type, in, in.plusDays(1)).expect(201);
  }

  @Test
  @DisplayName("DP-12: Phòng phải trống mọi đêm của kỳ lưu trú")
  void everyNightMustBeFree() throws Exception {
    long type = roomType(hotel(), "1000000", 2, 1);
    booked(guest, type, in.plusDays(1), in.plusDays(2));
    book(other, type, in, in.plusDays(3)).expect(409, "ROOM_NOT_AVAILABLE");
    book(other, type, in, in.plusDays(1)).expect(201);
    book(other, type, in.plusDays(2), in.plusDays(3)).expect(201);
  }

  @Test
  @DisplayName("DP-13: Không bán phòng bị khóa và loại phòng ngừng bán")
  void lockedRoomsAndRetiredTypesAreNotSold() throws Exception {
    long locked = roomType(hotel(), "1000000", 2, 1);
    db.update("update rooms set locked=true where room_type_id=?", locked);
    book(guest, locked, in, in.plusDays(1)).expect(409, "ROOM_NOT_AVAILABLE");
    long retired = roomType(hotel(), "1000000", 2, 1);
    db.update("update room_types set active=false where id=?", retired);
    book(guest, retired, in, in.plusDays(1)).expect(404, "ROOM_TYPE_NOT_FOUND");
  }

  @Test
  @DisplayName("DP-14: Đơn mới giữ phòng 15 phút")
  void holdLastsFifteenMinutes() throws Exception {
    long type = roomType(hotel(), "1000000", 2, 1);
    var before = Instant.now();
    var reply = book(guest, type, in, in.plusDays(1)).expect(201);
    var hold = Duration.between(before, reply.time("$.data.payment.holdExpiresAt"));
    assertThat(hold).isBetween(Duration.ofMinutes(15).minusSeconds(1), Duration.ofMinutes(15).plusSeconds(30));
  }

  @Test
  @DisplayName("DP-15: Trang vượt trang cuối trả danh sách rỗng và giữ tổng thật; size tối đa 100")
  void pagesBeyondTheLastAreEmpty() throws Exception {
    var someone = customer();
    booked(someone, roomType(hotel(), "1000000", 2, 1), in, in.plusDays(1));
    var page = read(someone, "/api/v1/bookings/me?page=5&size=1").expect(200);
    assertThat(page.<List<Object>>get("$.data.items")).isEmpty();
    assertThat(page.id("$.data.page")).isEqualTo(5);
    assertThat(page.id("$.data.totalItems")).isEqualTo(1);
    assertThat(page.id("$.data.totalPages")).isEqualTo(1);
    read(someone, "/api/v1/bookings/me?size=100").expect(200);
    read(someone, "/api/v1/bookings/me?size=101").expect(400);
  }
}
