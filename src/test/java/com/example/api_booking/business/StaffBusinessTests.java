package com.example.api_booking.business;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

import java.sql.Date;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.mock.web.MockHttpSession;

/** Front desk rules VH-xx: API contract sections 12, 14, 16. */
class StaffBusinessTests extends BusinessTestSupport {
  private MockHttpSession guest;
  private final LocalDate in = today().plusDays(10);

  @BeforeAll
  void people() throws Exception {
    guest = customer();
  }

  @Test
  @DisplayName("VH-01: Lễ tân chưa được phân công khách sạn nào thì không thấy gì")
  void withoutAHotelThereIsNothingToSee() throws Exception {
    long id = booked(guest, roomType(hotel(), "1000000", 2, 1), in, in.plusDays(1));
    paid(guest, id, "FULL");
    cancel(guest, id).expect(200);
    var desk = receptionist();
    for (String list : List.of("bookings", "payments", "refunds", "housekeeping/rooms"))
      assertThat(read(desk, "/api/v1/" + list).expect(200).id("$.data.totalItems")).as(list).isZero();
    assertThat(read(desk, "/api/v1/staff/hotels").expect(200).<List<Object>>get("$.data")).isEmpty();
  }

  @Test
  @DisplayName("VH-02: Lễ tân chỉ thấy thanh toán và hoàn tiền của khách sạn mình")
  void moneyOfAnotherHotelIsHidden() throws Exception {
    long mine = hotel();
    long theirs = hotel();
    var desk = receptionist(mine);
    for (long hotel : new long[] {mine, theirs}) {
      long id = booked(guest, roomType(hotel, "1000000", 2, 1), in, in.plusDays(1));
      paid(guest, id, "FULL");
      cancel(guest, id).expect(200);
      long payment = detail(guest, id).id("$.data.payment.payments[0].id");
      read(desk, "/api/v1/payments/{id}", payment).expect(hotel == mine ? 200 : 404);
    }
    assertThat(read(desk, "/api/v1/payments").id("$.data.totalItems")).isEqualTo(1);
    assertThat(read(desk, "/api/v1/refunds").id("$.data.totalItems")).isEqualTo(1);
  }

  @ParameterizedTest(name = "nhận phòng {0}, trả phòng {1} so với hôm nay → {2}")
  @CsvSource({"0,2,200", "-1,1,200", "-1,0,409", "1,2,409"})
  @DisplayName("VH-03: Nhận phòng từ ngày nhận tới trước ngày trả, kể cả khách tới muộn")
  void checkInWindow(int from, int to, int status) throws Exception {
    long hotel = hotel("00:00");
    var desk = receptionist(hotel);
    long id = booked(guest, roomType(hotel, "1000000", 2, 1), in, in.plusDays(to - from));
    act(desk, id, "confirm").expect(200);
    // Time passes until the stay is this far from today.
    for (var night :
        db.queryForList(
            "select id,stay_date from room_inventory where booking_room_id in"
                + " (select id from booking_rooms where booking_id=?)",
            id)) {
      LocalDate date = ((Date) night.get("stay_date")).toLocalDate().minusDays(10 - from);
      db.update("update room_inventory set stay_date=? where id=?", date, night.get("id"));
    }
    db.update(
        "update bookings set check_in=?,check_out=? where id=?", today().plusDays(from), today().plusDays(to), id);
    act(desk, id, "check-in").expect(status);
    assertThat(state(desk, id)).isEqualTo(status == 200 ? "CHECKED_IN" : "CONFIRMED");
  }

  @Test
  @DisplayName("VH-04: Nhận phòng cần mọi phòng của đơn đã dọn sạch")
  void everyRoomMustBeClean() throws Exception {
    long hotel = hotel("00:00");
    var desk = receptionist(hotel);
    long type = roomType(hotel, "1000000", 2, 2);
    long id =
        book(guest, key(), stay(type, today(), today().plusDays(1), 2, 2, "")).expect(201).id("$.data.booking.id");
    act(desk, id, "confirm").expect(200);
    long second = detail(desk, id).id("$.data.rooms[1].roomId");
    housekeeping(desk, second, "CLEANING").expect(200);
    act(desk, id, "check-in").expect(409, "ROOM_NOT_READY");
    housekeeping(desk, second, "CLEAN").expect(200);
    act(desk, id, "check-in").expect(200);
  }

  @Test
  @DisplayName("VH-05: Phòng chưa dọn vẫn bán được")
  void dirtyRoomsAreStillSold() throws Exception {
    long hotel = hotel();
    long type = roomType(hotel, "1000000", 2, 1);
    long room = db.queryForObject("select id from rooms where room_type_id=?", Long.class, type);
    housekeeping(receptionist(hotel), room, "DIRTY").expect(200);
    book(guest, type, in, in.plusDays(1)).expect(201);
  }

  private Reply housekeeping(MockHttpSession who, long room, String status) throws Exception {
    return call(
        put("/api/v1/housekeeping/rooms/{id}", room)
            .contentType("application/json")
            .content("{\"status\":\"" + status + "\"}"),
        who);
  }
}
