package com.example.api_booking.service;

import com.example.api_booking.common.api.PageQuery;
import com.example.api_booking.common.api.PageResponse;
import com.example.api_booking.common.exception.BusinessException;
import com.example.api_booking.dto.BookingRequest;
import com.example.api_booking.repository.BookingLifecycleRepository;
import com.example.api_booking.repository.BookingRepository;
import com.example.api_booking.repository.BookingRepository.BookingRow;
import com.example.api_booking.repository.BookingServiceRepository;
import com.example.api_booking.repository.InventoryRepository;
import com.example.api_booking.repository.UserRepository;
import java.math.BigDecimal;
import java.security.SecureRandom;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.regex.Pattern;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Booking use cases. A new booking is PENDING and holds its rooms (inventory HELD, no expiry)
 * until staff confirm it or someone cancels it. Payment and refunds come in a later phase.
 */
@Service
public class BookingService {
  static final int MAX_NIGHTS = 30;
  static final Set<String> STATUSES =
      Set.of("PENDING", "CONFIRMED", "CHECKED_IN", "COMPLETED", "CANCELLED", "EXPIRED");
  static final List<String> CUSTOMER_CANCELLABLE = List.of("PENDING", "CONFIRMED");
  private static final Pattern KEY = Pattern.compile("[A-Za-z0-9_-]{8,100}");
  private static final char[] CODE_CHARS = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789".toCharArray();
  private static final SecureRandom RANDOM = new SecureRandom();

  private final BookingRepository bookings;
  private final InventoryRepository inventory;
  private final BookingServiceRepository services;
  private final UserService users;
  private final UserRepository userRows;
  private final BookingLifecycleRepository lifecycle;

  public BookingService(
      BookingRepository bookings,
      InventoryRepository inventory,
      BookingServiceRepository services,
      UserService users,
      UserRepository userRows,
      BookingLifecycleRepository lifecycle) {
    this.bookings = bookings;
    this.inventory = inventory;
    this.services = services;
    this.users = users;
    this.userRows = userRows;
    this.lifecycle = lifecycle;
  }

  public record BookingSummary(
      long id,
      String code,
      String status,
      Long hotelId,
      String hotelName,
      Long roomTypeId,
      String roomTypeName,
      int rooms,
      LocalDate checkIn,
      LocalDate checkOut,
      int nights,
      int guests,
      BigDecimal totalPrice,
      String currency,
      String customerName,
      String customerEmail,
      Instant createdAt) {}

  public record RoomLine(String label, BigDecimal pricePerNight, int nights, BigDecimal subtotal) {}

  public record ServiceLine(
      long serviceId, String name, String unit, BigDecimal quantity, BigDecimal unitPrice, BigDecimal subtotal) {}

  public record BookingDetail(
      BookingSummary booking,
      BigDecimal pricePerNight,
      String note,
      String cancellationPolicy,
      Instant arrivalAt,
      Instant freeCancelUntil,
      String timezone,
      Instant confirmedAt,
      Instant checkedInAt,
      Instant checkedOutAt,
      Instant cancelledAt,
      String cancellationReason,
      List<RoomLine> rooms,
      List<ServiceLine> services,
      BigDecimal roomsTotal,
      BigDecimal servicesTotal,
      List<String> actions) {}

  @Transactional
  public Created create(BookingRequest r, String key) {
    var customer = users.require("CUSTOMER");
    if (key == null || !KEY.matcher(key).matches())
      throw BusinessException.invalid("Idempotency-Key phải có 8–100 ký tự chữ, số, - hoặc _");
    var previous = bookings.byKey(customer.id(), key);
    if (previous.isPresent()) return new Created(detail(previous.get(), customer.id(), false), false);

    var type =
        bookings
            .roomType(r.roomTypeId())
            .orElseThrow(() -> new BusinessException(404, "ROOM_TYPE_NOT_FOUND", "Không tìm thấy loại phòng"));
    ZoneId zone = ZoneId.of(type.timezone());
    LocalDate today = LocalDate.now(zone);
    long nights = ChronoUnit.DAYS.between(r.checkIn(), r.checkOut());
    if (r.checkIn().isBefore(today)) throw BusinessException.invalid("Ngày nhận phòng đã qua");
    if (nights < 1 || nights > MAX_NIGHTS)
      throw BusinessException.invalid("Kỳ lưu trú phải từ 1 đến " + MAX_NIGHTS + " đêm");
    if (r.guests() < r.rooms()) throw BusinessException.invalid("Mỗi phòng cần ít nhất một khách");
    if (r.guests() > type.capacity() * r.rooms())
      throw BusinessException.invalid(
          "Số khách vượt sức chứa: tối đa " + type.capacity() * r.rooms() + " khách cho " + r.rooms() + " phòng");
    Set<Long> serviceIds = new HashSet<>();
    for (var s : r.selectedServices())
      if (!serviceIds.add(s.serviceId())) throw BusinessException.invalid("Dịch vụ bị trùng");

    Instant arrival = r.checkIn().atTime(type.checkInTime()).atZone(zone).toInstant();
    // Policy FULL_REFUND_24H_V1: free cancellation until 24 hours before check-in time.
    Instant freeUntil = arrival.minus(24, ChronoUnit.HOURS);

    List<Long> free = bookings.lockFreeRooms(type.id(), r.checkIn(), r.checkOut());
    if (free.size() < r.rooms())
      throw new BusinessException(
          409,
          "ROOM_NOT_AVAILABLE",
          free.isEmpty()
              ? "Loại phòng đã hết cho kỳ lưu trú này"
              : "Chỉ còn " + free.size() + " phòng trống cho kỳ lưu trú này");
    List<Long> chosen = free.subList(0, r.rooms());

    BigDecimal roomsTotal =
        type.basePrice().multiply(BigDecimal.valueOf(nights * r.rooms()));
    List<BookingServiceRepository.ServiceLine> lines = new ArrayList<>();
    for (var s : r.selectedServices()) lines.add(services.price(type.hotelId(), s.serviceId(), s.quantity()));
    BigDecimal total =
        lines.stream().map(BookingServiceRepository.ServiceLine::subtotal).reduce(roomsTotal, BigDecimal::add);

    String note = r.note() == null || r.note().isBlank() ? null : r.note().strip();
    String name = customer.fullName() == null ? customer.email() : customer.fullName();
    long id;
    try {
      id =
          bookings.create(
              customer.id(), name, customer.email(), type, chosen.getFirst(), r.rooms(),
              r.checkIn(), r.checkOut(), r.guests(), total, key, code(today), note, arrival, freeUntil);
    } catch (DuplicateKeyException e) {
      // Same key sent twice at once: the other request created it.
      throw BusinessException.conflict("Yêu cầu đặt phòng đang được xử lý, vui lòng tải lại");
    }
    for (long room : chosen)
      inventory.reserve(id, room, bookings.roomLabel(room), type.basePrice(), r.checkIn(), r.checkOut(), null);
    for (var line : lines) services.insert(id, line);
    userRows.audit(customer.id(), "BOOKING_CREATED", id);
    return new Created(detail(bookings.find(id, false).orElseThrow(), customer.id(), false), true);
  }

  public record Created(BookingDetail booking, boolean created) {}

  public PageResponse<BookingSummary> mine(PageQuery p, String status) {
    var customer = users.require("CUSTOMER");
    return map(bookings.list(p, customer.id(), status(status), null, null));
  }

  /** Owner or staff; anyone else gets 404 so other people's bookings stay invisible. */
  public BookingDetail get(long id) {
    var actor = users.current();
    boolean staff = isStaff(actor.id());
    var b = bookings.find(id, false).filter(x -> staff || x.customerId() == actor.id()).orElseThrow(BookingService::missing);
    return detail(b, actor.id(), staff);
  }

  /** Customer cancels their own PENDING/CONFIRMED booking before the check-in time. */
  @Transactional
  public BookingDetail cancelMine(long id, String reason) {
    var customer = users.current();
    var b = bookings.find(id, true).filter(x -> x.customerId() == customer.id()).orElseThrow(BookingService::missing);
    if (!CUSTOMER_CANCELLABLE.contains(b.status()))
      throw BusinessException.conflict("Đơn ở trạng thái này không thể hủy");
    if (b.arrivalAt() != null && !Instant.now().isBefore(b.arrivalAt()))
      throw BusinessException.conflict("Đã quá giờ nhận phòng, vui lòng liên hệ khách sạn");
    String why = reason == null || reason.isBlank() ? "Khách hàng hủy" : reason.strip();
    if (!bookings.cancel(id, customer.id(), why, CUSTOMER_CANCELLABLE))
      throw BusinessException.conflict("Đơn đã đổi trạng thái, vui lòng tải lại");
    inventory.release(id);
    userRows.audit(customer.id(), "BOOKING_CANCELLED", id);
    return detail(bookings.find(id, false).orElseThrow(), customer.id(), false);
  }

  boolean isStaff(long user) {
    var roles = userRows.roles(user);
    return roles.contains("ADMIN") || roles.contains("RECEPTIONIST");
  }

  static String status(String status) {
    if (status == null || status.isBlank()) return null;
    if (!STATUSES.contains(status)) throw BusinessException.invalid("Trạng thái không hợp lệ");
    return status;
  }

  static BusinessException missing() {
    return new BusinessException(404, "BOOKING_NOT_FOUND", "Không tìm thấy đơn đặt phòng");
  }

  PageResponse<BookingSummary> map(PageResponse<BookingRow> page) {
    return new PageResponse<>(
        page.items().stream().map(BookingService::summary).toList(),
        page.page(), page.size(), page.totalItems(), page.totalPages());
  }

  static BookingSummary summary(BookingRow b) {
    return new BookingSummary(
        b.id(), b.code(), b.status(), b.hotelId(), b.hotelName(), b.roomTypeId(), b.roomTypeName(),
        b.roomCount(), b.checkIn(), b.checkOut(), (int) ChronoUnit.DAYS.between(b.checkIn(), b.checkOut()),
        b.guests(), b.totalPrice(), b.currency(), b.customerName(), b.customerEmail(), b.createdAt());
  }

  /** Actions the viewer may take now; the server checks again when one is sent. */
  List<String> actions(BookingRow b, long viewer, boolean staff) {
    List<String> out = new ArrayList<>();
    boolean beforeArrival = b.arrivalAt() == null || Instant.now().isBefore(b.arrivalAt());
    if (b.customerId() == viewer && CUSTOMER_CANCELLABLE.contains(b.status()) && beforeArrival)
      out.add("CANCEL");
    return out;
  }

  BookingDetail detail(BookingRow b, long viewer, boolean staff) {
    var rooms =
        inventoryLines(b.id());
    var svc =
        services.lines(b.id()).stream()
            .map(s -> new ServiceLine(s.serviceId(), s.name(), s.unit(), s.quantity(), s.unitPrice(), s.subtotal()))
            .toList();
    BigDecimal servicesTotal = svc.stream().map(ServiceLine::subtotal).reduce(BigDecimal.ZERO, BigDecimal::add);
    return new BookingDetail(
        summary(b), b.pricePerNight(), b.note(), b.cancellationPolicy(), b.arrivalAt(),
        b.freeCancelUntil(), b.timezone(), b.confirmedAt(), b.checkedInAt(), b.checkedOutAt(),
        b.cancelledAt(), b.cancellationReason(), rooms, svc, b.totalPrice().subtract(servicesTotal),
        servicesTotal, actions(b, viewer, staff));
  }

  private List<RoomLine> inventoryLines(long booking) {
    return lifecycle.roomLines(booking).stream()
        .map(l -> new RoomLine(l.label(), l.pricePerNight(), l.nights(), l.subtotal()))
        .toList();
  }

  private static String code(LocalDate today) {
    var sb = new StringBuilder("WBO").append(today.format(DateTimeFormatter.ofPattern("yyMMdd"))).append('-');
    for (int i = 0; i < 6; i++) sb.append(CODE_CHARS[RANDOM.nextInt(CODE_CHARS.length)]);
    return sb.toString();
  }
}
