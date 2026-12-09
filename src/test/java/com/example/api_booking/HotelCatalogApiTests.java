package com.example.api_booking;

import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.ZoneId;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;

/**
 * Multi-hotel catalog. Runs on its own in-memory database so the hotel counts below are exact.
 *
 * <p>Hà Nội: An Hòa (Standard ×2 + locked, Deluxe ×1 sold on the first searched night, Family,
 * inactive Retired). Đà Nẵng: Sơn Trà (Deluxe ×2), Biển Xanh (no active room type: never listed).
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestPropertySource(
    properties = {
      "spring.datasource.url=jdbc:h2:mem:multi_hotel;MODE=PostgreSQL;DB_CLOSE_DELAY=-1",
      "spring.datasource.driver-class-name=org.h2.Driver",
      "spring.datasource.username=sa",
      "spring.datasource.password="
    })
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class HotelCatalogApiTests {
  @Autowired MockMvc mvc;
  @Autowired JdbcTemplate db;

  long anHoa;
  long sonTra;
  long bienXanh;
  long standard;
  long deluxe;
  long family;
  long retired;
  long sonTraDeluxe;
  final LocalDate checkIn = LocalDate.now(ZoneId.of("Asia/Ho_Chi_Minh")).plusDays(10);

  private long insert(String sql, Object... args) {
    var key = new GeneratedKeyHolder();
    db.update(
        c -> {
          var s = c.prepareStatement(sql, new String[] {"id"});
          for (int i = 0; i < args.length; i++) s.setObject(i + 1, args[i]);
          return s;
        },
        key);
    return key.getKey().longValue();
  }

  private long hotel(String name, String address, String city) {
    return insert(
        "insert into hotels(name,address,city,contact_email,phone,timezone,check_in_time,check_out_time)"
            + " values(?,?,?,?,?,?,?,?)",
        name, address, city, "lienhe@example.test", "0241234567", "Asia/Ho_Chi_Minh",
        java.sql.Time.valueOf("14:00:00"), java.sql.Time.valueOf("12:00:00"));
  }

  private long type(long hotel, String name, int capacity, String price, boolean active) {
    return insert(
        "insert into room_types(hotel_id,name,description,capacity,base_price,active)"
            + " values(?,?,?,?,?,?)",
        hotel, name, name + " mô tả", capacity, new BigDecimal(price), active);
  }

  private long room(String code, long typeId, boolean locked) {
    return insert(
        "insert into rooms(code,name,type,price,capacity,locked,room_type_id) values(?,?,?,?,?,?,?)",
        code, "Phòng " + code, "LEGACY", new BigDecimal("1"), 1, locked, typeId);
  }

  @BeforeAll
  void seed() {
    anHoa = hotel("An Hòa Hotel", "12 Tràng Tiền, Hoàn Kiếm", "Hà Nội");
    sonTra = hotel("Sơn Trà Beach Resort", "88 Võ Nguyên Giáp, Sơn Trà", "Đà Nẵng");
    bienXanh = hotel("Biển Xanh 50%_off", "1 Bạch Đằng", "Đà Nẵng");
    standard = type(anHoa, "Standard", 2, "1200000", true);
    deluxe = type(anHoa, "Deluxe", 3, "1600000", true);
    family = type(anHoa, "Family", 4, "2000000", true);
    retired = type(anHoa, "Retired", 2, "900000", false);
    sonTraDeluxe = type(sonTra, "Deluxe", 3, "2100000", true);
    type(bienXanh, "Closed", 2, "500000", false);
    long s1 = room("S1", standard, false);
    room("S2", standard, false);
    room("S3", standard, true); // locked: not counted
    long d1 = room("D1", deluxe, false);
    room("F1", family, false);
    room("R1", retired, false);
    room("ST1", sonTraDeluxe, false);
    room("ST2", sonTraDeluxe, false);
    db.update("insert into room_images(room_id,position,url) values(?,0,?)", s1, "https://example.com/s1.jpg");
    db.update("insert into room_images(room_id,position,url) values(?,1,?)", s1, "https://example.com/s1b.jpg");
    long wifi = insert("insert into amenities(name) values(?)", "Wi-Fi");
    long pool = insert("insert into amenities(name) values(?)", "Hồ bơi");
    db.update("insert into room_type_amenities(room_type_id,amenity_id) values(?,?)", standard, wifi);
    db.update("insert into room_type_amenities(room_type_id,amenity_id) values(?,?)", family, wifi);
    db.update("insert into room_type_amenities(room_type_id,amenity_id) values(?,?)", sonTraDeluxe, pool);
    // The only An Hòa Deluxe room is sold for the first night of the searched stay.
    long guest =
        insert("insert into app_users(email,password_hash,role) values(?,?,'CUSTOMER')", "hotel-guest@example.com", "x");
    long booking =
        insert(
            "insert into bookings(room_id,customer_id,room_name,customer_email,check_in,check_out,"
                + "guests,price_per_night,total_price,status,request_key,booking_code,hotel_id)"
                + " values(?,?,?,?,?,?,1,1600000,1600000,'CONFIRMED','seed-d1','HOTEL-D1',?)",
            d1, guest, "Phòng D1", "hotel-guest@example.com", checkIn, checkIn.plusDays(1), anHoa);
    long line =
        insert(
            "insert into booking_rooms(booking_id,room_id,room_label_snapshot,price_per_night,"
                + "number_of_nights,subtotal) values(?,?,?,1600000,1,1600000)",
            booking, d1, "Phòng D1");
    db.update(
        "insert into room_inventory(room_id,stay_date,state,booking_room_id) values(?,?,'BOOKED',?)",
        d1, checkIn, line);
  }

  @Test
  void hotelsListOnlyHotelsSellingAnActiveRoomType() throws Exception {
    mvc.perform(get("/api/v1/hotels"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.data.totalItems").value(2))
        .andExpect(jsonPath("$.data.items[*].name").value(contains("An Hòa Hotel", "Sơn Trà Beach Resort")))
        .andExpect(jsonPath("$.data.items[0].city").value("Hà Nội"))
        .andExpect(jsonPath("$.data.items[0].minPrice").value(1200000))
        .andExpect(jsonPath("$.data.items[0].roomTypeCount").value(3))
        .andExpect(jsonPath("$.data.items[0].matchingRoomTypes").value(3))
        .andExpect(jsonPath("$.data.items[0].coverImage").value("https://example.com/s1.jpg"))
        .andExpect(jsonPath("$.data.items[0].checkInTime").value("14:00:00"));
    mvc.perform(get("/api/v1/hotels").param("sort", "price,desc").param("size", "1"))
        .andExpect(jsonPath("$.data.items[0].name").value("Sơn Trà Beach Resort"))
        .andExpect(jsonPath("$.data.totalPages").value(2));
  }

  @Test
  void hotelsFilterByDestinationAndWholeStay() throws Exception {
    mvc.perform(get("/api/v1/hotels").param("destination", "đà nẵng"))
        .andExpect(jsonPath("$.data.items[*].name").value(contains("Sơn Trà Beach Resort")));
    mvc.perform(get("/api/v1/hotels").param("destination", "Tràng Tiền"))
        .andExpect(jsonPath("$.data.items[*].name").value(contains("An Hòa Hotel")));
    // Wildcards in the text are literal: "%" does not match every hotel.
    mvc.perform(get("/api/v1/hotels").param("destination", "%"))
        .andExpect(jsonPath("$.data.totalItems").value(0));
    // 3 guests in one room on the night An Hòa Deluxe is sold: An Hòa still has Family.
    mvc.perform(get("/api/v1/hotels")
            .param("checkIn", checkIn.toString())
            .param("checkOut", checkIn.plusDays(1).toString())
            .param("guests", "3"))
        .andExpect(jsonPath("$.data.totalItems").value(2))
        .andExpect(jsonPath("$.data.items[0].matchingRoomTypes").value(1))
        .andExpect(jsonPath("$.data.items[0].minPrice").value(2000000));
    // Two rooms for 6 guests: only Sơn Trà has two rooms of capacity 3.
    mvc.perform(get("/api/v1/hotels").param("rooms", "2").param("guests", "6"))
        .andExpect(jsonPath("$.data.items[*].name").value(contains("Sơn Trà Beach Resort")));
    mvc.perform(get("/api/v1/hotels").param("maxPrice", "1300000"))
        .andExpect(jsonPath("$.data.items", hasSize(1)))
        .andExpect(jsonPath("$.data.items[0].minPrice").value(1200000));
  }

  @Test
  void hotelDetailShowsPoliciesAndAmenities() throws Exception {
    mvc.perform(get("/api/v1/hotels/" + sonTra))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.data.name").value("Sơn Trà Beach Resort"))
        .andExpect(jsonPath("$.data.city").value("Đà Nẵng"))
        .andExpect(jsonPath("$.data.cancellationPolicy").value("FULL_REFUND_24H_V1"))
        .andExpect(jsonPath("$.data.roomTypeCount").value(1))
        .andExpect(jsonPath("$.data.minPrice").value(2100000))
        .andExpect(jsonPath("$.data.amenities[*].name").value(contains("Hồ bơi")));
    mvc.perform(get("/api/v1/hotels/999999")).andExpect(status().isNotFound());
  }

  @Test
  void roomTypesAreScopedToTheHotel() throws Exception {
    mvc.perform(get("/api/v1/hotels/" + anHoa + "/room-types"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.data.totalItems").value(3))
        .andExpect(jsonPath("$.data.items[*].name").value(contains("Standard", "Deluxe", "Family")))
        .andExpect(jsonPath("$.data.items[0].hotelId").value((int) anHoa))
        .andExpect(jsonPath("$.data.items[0].totalRooms").value(2))
        .andExpect(jsonPath("$.data.items[0].amenities[0].name").value("Wi-Fi"));
    mvc.perform(get("/api/v1/hotels/" + sonTra + "/room-types"))
        .andExpect(jsonPath("$.data.items[*].name").value(contains("Deluxe")))
        .andExpect(jsonPath("$.data.items[0].price").value(2100000));
    mvc.perform(get("/api/v1/hotels/999999/room-types")).andExpect(status().isNotFound());
  }

  @Test
  void roomTypeSearchCountsSellableRoomsForTheWholeStay() throws Exception {
    String path = "/api/v1/hotels/" + anHoa + "/room-types";
    mvc.perform(get(path)
            .param("checkIn", checkIn.toString())
            .param("checkOut", checkIn.plusDays(2).toString()))
        .andExpect(jsonPath("$.data.items[*].name").value(contains("Standard", "Family")));
    // [checkIn, checkOut): leaving on that night's date is fine.
    mvc.perform(get(path)
            .param("checkIn", checkIn.minusDays(1).toString())
            .param("checkOut", checkIn.toString()))
        .andExpect(jsonPath("$.data.totalItems").value(3));
    mvc.perform(get(path).param("rooms", "2").param("guests", "4"))
        .andExpect(jsonPath("$.data.items[*].name").value(contains("Standard")));
    mvc.perform(get(path).param("sort", "price,desc").param("size", "1"))
        .andExpect(jsonPath("$.data.items[0].name").value("Family"))
        .andExpect(jsonPath("$.data.totalPages").value(3));
  }

  @Test
  void roomTypeDetailNamesItsHotelAndHidesInactiveTypes() throws Exception {
    mvc.perform(get("/api/v1/room-types/" + standard))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.data.hotelId").value((int) anHoa))
        .andExpect(jsonPath("$.data.hotelName").value("An Hòa Hotel"))
        .andExpect(jsonPath("$.data.images", hasSize(2)))
        .andExpect(jsonPath("$.data.availableRooms").value(2));
    mvc.perform(get("/api/v1/room-types/" + sonTraDeluxe))
        .andExpect(jsonPath("$.data.hotelName").value("Sơn Trà Beach Resort"));
    mvc.perform(get("/api/v1/room-types/" + deluxe)
            .param("checkIn", checkIn.toString())
            .param("checkOut", checkIn.plusDays(1).toString()))
        .andExpect(jsonPath("$.data.availableRooms").value(0))
        .andExpect(jsonPath("$.data.totalRooms").value(1));
    mvc.perform(get("/api/v1/room-types/" + retired)).andExpect(status().isNotFound());
  }

  @Test
  void destinationsCountHotelsWithActiveRoomTypes() throws Exception {
    mvc.perform(get("/api/v1/destinations"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.data.totalItems").value(2))
        .andExpect(jsonPath("$.data.items[*].city").value(contains("Hà Nội", "Đà Nẵng")))
        .andExpect(jsonPath("$.data.items[1].hotelCount").value(1))
        .andExpect(jsonPath("$.data.items[1].minPrice").value(2100000));
  }

  @Test
  void invalidCriteriaAreRejected() throws Exception {
    mvc.perform(get("/api/v1/hotels").param("checkIn", checkIn.toString()))
        .andExpect(status().isBadRequest());
    mvc.perform(get("/api/v1/hotels").param("rooms", "0")).andExpect(status().isBadRequest());
    mvc.perform(get("/api/v1/hotels").param("sort", "min_price,asc")).andExpect(status().isBadRequest());
    mvc.perform(get("/api/v1/hotels").param("destination", "x".repeat(101)))
        .andExpect(status().isBadRequest());
    mvc.perform(get("/api/v1/hotels/" + anHoa + "/room-types").param("rooms", "11"))
        .andExpect(status().isBadRequest());
    mvc.perform(get("/api/v1/hotels/" + anHoa + "/room-types").param("minPrice", "5").param("maxPrice", "1"))
        .andExpect(status().isBadRequest());
    mvc.perform(get("/api/v1/room-types/" + standard)
            .param("checkIn", LocalDate.now().minusDays(2).toString())
            .param("checkOut", LocalDate.now().minusDays(1).toString()))
        .andExpect(status().isBadRequest());
  }
}
