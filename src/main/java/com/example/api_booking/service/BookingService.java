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
import com.example.api_booking.repository.PaymentRepository;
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
 * Booking use cases. A new booking is PENDING and holds its rooms for the payment window
 * (app.booking.hold-minutes). A verified payment or staff confirm it; an unpaid hold expires.
 * Cancelling a paid booking opens a refund for every payment applied to it.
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
  private final PaymentRepository payments;
  private final BankTransferSettings bank;
  private final VnpaySettings vnpay;
  private final Notifier notifier;
  private final StaffAccess access;
  private final com.example.api_booking.repository.RoomOpsRepository roomOps;

  public BookingService(
      BookingRepository bookings,
      InventoryRepository inventory,
      BookingServiceRepository services,
      UserService users,
      UserRepository userRows,
      BookingLifecycleRepository lifecycle,
      PaymentRepository payments,
      BankTransferSettings bank,
      VnpaySettings vnpay,
      Notifier notifier,
      StaffAccess access,
      com.example.api_booking.repository.RoomOpsRepository roomOps) {
    this.bookings = bookings;
    this.inventory = inventory;
    this.services = services;
    this.users = users;
    this.userRows = userRows;
    this.lifecycle = lifecycle;
    this.payments = payments;
    this.bank = bank;
    this.vnpay = vnpay;
    this.notifier = notifier;
    this.access = access;
    this.roomOps = roomOps;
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

  /** One physical room of the booking; {@code housekeeping} is CLEAN, DIRTY or CLEANING. */
  public record RoomLine(
      long roomId,
      String roomCode,
      String label,
      BigDecimal pricePerNight,
      int nights,
      BigDecimal subtotal,
      String housekeeping) {}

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
      List<String> actions,
      PaymentSummary payment,
      HotelContact hotel) {}

  /** Printed on the booking confirmation. */
  public record HotelContact(String name, String address, String phone, String email) {}

  public record PaymentLine(
      long id,
      String reference,
      String option,
      BigDecimal amount,
      String status,
      String reviewReason,
      Instant expiresAt,
      Instant paidAt,
      Instant createdAt,
      String method) {}

  public record RefundLine(
      long id,
      long paymentId,
      BigDecimal amount,
      String status,
      String reason,
      String reference,
      Instant createdAt,
      Instant refundedAt) {}

  /**
   * Money for one booking. {@code paidAmount} counts only payments applied to the booking;
   * {@code dueAmount} is what is left to pay (0 once cancelled or expired).
   */
  public record PaymentSummary(
      Instant holdExpiresAt,
      boolean onlinePaymentAvailable,
      List<String> paymentMethods,
      BigDecimal depositAmount,
      BigDecimal paidAmount,
      BigDecimal dueAmount,
      BigDecimal refundAmount,
      List<PaymentLine> payments,
      List<RefundLine> refunds) {}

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
    Instant holdUntil = Instant.now().plus(bank.holdMinutes(), ChronoUnit.MINUTES);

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
    String code = code(today);
    try {
      id =
          bookings.create(
              customer.id(), name, customer.email(), type, chosen.getFirst(), r.rooms(),
              r.checkIn(), r.checkOut(), r.guests(), total, key, code, note, arrival, freeUntil,
              holdUntil);
    } catch (DuplicateKeyException e) {
      // Same key sent twice at once: the other request created it.
      throw BusinessException.conflict("Yêu cầu đặt phòng đang được xử lý, vui lòng tải lại");
    }
    for (long room : chosen)
      inventory.reserve(id, room, bookings.roomLabel(room), type.basePrice(), r.checkIn(), r.checkOut(), holdUntil);
    for (var line : lines) services.insert(id, line);
    userRows.audit(customer.id(), "BOOKING_CREATED", id);
    notifier.booking(id, code, customer.email(), "BOOKING_CREATED");
    return new Created(detail(bookings.find(id, false).orElseThrow(), customer.id(), false), true);
  }

  public record Created(BookingDetail booking, boolean created) {}

  public PageResponse<BookingSummary> mine(PageQuery p, String status) {
    var customer = users.require("CUSTOMER");
    return map(bookings.list(p, customer.id(), status(status), null, null, null));
  }

  /**
   * Owner, ADMIN, or a receptionist of the booking's hotel; anyone else gets 404 so other
   * people's bookings stay invisible.
   */
  public BookingDetail get(long id) {
    var actor = users.current();
    var b = bookings.find(id, false).orElseThrow(BookingService::missing);
    boolean staff = staffFor(actor, b);
    if (!staff && b.customerId() != actor.id()) throw missing();
    return detail(b, actor.id(), staff);
  }

  /** True when the user is ADMIN or a receptionist assigned to the booking's hotel. */
  boolean staffFor(UserRepository.UserRow actor, BookingRow b) {
    return access.scope(actor).map(s -> s.covers(b.hotelId())).orElse(false);
  }

  /**
   * Owner: PENDING/CONFIRMED before the check-in time; once paid, only until the free-cancellation
   * deadline. Staff: PENDING/CONFIRMED at any time (for example a guest who calls the hotel or
   * never arrives), with a reason. Every payment applied to the booking gets a full refund.
   */
  @Transactional
  public BookingDetail cancel(long id, String reason) {
    var actor = users.current();
    var b = bookings.find(id, true).orElseThrow(BookingService::missing);
    boolean staff = staffFor(actor, b);
    if (!staff && b.customerId() != actor.id()) throw missing();
    if (!CUSTOMER_CANCELLABLE.contains(b.status()))
      throw BusinessException.conflict("Đơn ở trạng thái này không thể hủy");
    boolean owner = b.customerId() == actor.id();
    String why = reason == null || reason.isBlank() ? null : reason.strip();
    if (!owner || staff) {
      if (why == null) throw BusinessException.invalid("Nhân viên hủy đơn phải ghi lý do");
    } else if (b.arrivalAt() != null && !Instant.now().isBefore(b.arrivalAt())) {
      throw BusinessException.conflict("Đã quá giờ nhận phòng, vui lòng liên hệ khách sạn");
    } else if (payments.appliedTotal(id).signum() > 0
        && b.freeCancelUntil() != null
        && !Instant.now().isBefore(b.freeCancelUntil())) {
      throw BusinessException.conflict(
          "Đơn đã thanh toán và đã quá hạn hủy miễn phí, vui lòng liên hệ khách sạn");
    }
    if (why == null) why = "Khách hàng hủy";
    if (!bookings.cancel(id, actor.id(), why, CUSTOMER_CANCELLABLE))
      throw BusinessException.conflict("Đơn đã đổi trạng thái, vui lòng tải lại");
    inventory.release(id);
    payments.expireOpen(id);
    refundApplied(b, why, actor.id());
    notifier.booking(id, b.code(), b.customerEmail(), "BOOKING_CANCELLED");
    userRows.audit(actor.id(), owner && !staff ? "BOOKING_CANCELLED" : "BOOKING_CANCELLED_BY_STAFF", id);
    return detail(bookings.find(id, false).orElseThrow(), actor.id(), staff);
  }

  /** Refunds what is left of each payment applied to the booking (bank transfers are paid back by hand). */
  private void refundApplied(BookingRow b, String reason, long actor) {
    refund(b, null, "Hủy đơn: " + reason, actor);
  }

  /**
   * Opens refunds for {@code amount} (null: everything still refundable), newest payment first.
   * Returns the amount actually opened.
   */
  private BigDecimal refund(BookingRow b, BigDecimal amount, String reason, long actor) {
    BigDecimal left = amount;
    BigDecimal opened = BigDecimal.ZERO;
    var applied = payments.forBooking(b.id()).stream().filter(p -> "PAID".equals(p.status()) && p.applied()).toList();
    for (int i = applied.size() - 1; i >= 0; i--) {
      if (left != null && left.signum() <= 0) break;
      var p = applied.get(i);
      BigDecimal refundable = p.amount().subtract(payments.refunded(p.id()));
      if (refundable.signum() <= 0) continue;
      BigDecimal part = left == null ? refundable : refundable.min(left);
      long refund = payments.requestRefund(p, part, reason, actor);
      notifier.money(b.id(), b.code(), b.customerEmail(), "REFUND_REQUESTED", "refund:" + refund, part);
      opened = opened.add(part);
      if (left != null) left = left.subtract(part);
    }
    return opened;
  }

  /**
   * Ends an unpaid hold: PENDING → EXPIRED, frees the nights it still holds and closes open
   * payment requests. A transfer that arrives later is kept for staff to refund.
   */
  @Transactional
  public boolean expire(long id) {
    var b = bookings.find(id, true).orElse(null);
    if (b == null || !"PENDING".equals(b.status()) || payments.appliedTotal(id).signum() > 0) return false;
    if (!bookings.expire(id)) return false;
    inventory.release(id);
    payments.expireOpen(id);
    notifier.booking(id, b.code(), b.customerEmail(), "BOOKING_EXPIRED");
    return true;
  }

  public List<Long> overdue(int limit) {
    return bookings.overdue(limit);
  }

  /** All bookings for ADMIN and RECEPTIONIST; filters by status, hotel, code or guest email. */
  public PageResponse<BookingSummary> list(PageQuery p, String status, Long hotelId, String q) {
    var scope = access.require();
    String query = q == null || q.isBlank() ? null : q.strip();
    if (query != null && query.length() > 320) throw BusinessException.invalid("Từ khóa quá dài");
    return map(bookings.list(p, null, status(status), hotelId, query, scope.hotels()));
  }

  /** Locks the booking and checks it belongs to one of the staff member's hotels. */
  private BookingRow scoped(StaffAccess.Scope scope, long id) {
    var b = bookings.find(id, true).orElseThrow(BookingService::missing);
    access.check(scope, b.hotelId(), BookingService::missing);
    return b;
  }

  @Transactional
  public BookingDetail confirm(long id) {
    var scope = access.require();
    var actor = scope.user();
    var b = scoped(scope, id);
    if (!"PENDING".equals(b.status()) || !bookings.confirm(id, actor.id()))
      throw BusinessException.conflict("Chỉ xác nhận được đơn đang chờ xác nhận");
    inventory.confirm(id);
    notifier.booking(id, b.code(), b.customerEmail(), "BOOKING_CONFIRMED");
    userRows.audit(actor.id(), "BOOKING_CONFIRMED", id);
    return detail(bookings.find(id, false).orElseThrow(), actor.id(), true);
  }

  /** From the check-in date (hotel time) until the day before check-out. */
  @Transactional
  public BookingDetail checkIn(long id) {
    var scope = access.require();
    var actor = scope.user();
    var b = scoped(scope, id);
    if (!"CONFIRMED".equals(b.status()))
      throw BusinessException.conflict("Chỉ nhận phòng cho đơn đã xác nhận");
    LocalDate today = LocalDate.now(zone(b));
    if (today.isBefore(b.checkIn()))
      throw BusinessException.conflict("Chưa tới ngày nhận phòng " + b.checkIn());
    if (!today.isBefore(b.checkOut()))
      throw BusinessException.conflict("Đã qua ngày trả phòng, không thể nhận phòng");
    var dirty = roomOps.notReady(id, today);
    if (!dirty.isEmpty())
      throw new BusinessException(
          409, "ROOM_NOT_READY", "Phòng " + String.join(", ", dirty) + " chưa dọn xong; đổi phòng hoặc cập nhật buồng phòng");
    if (!bookings.checkIn(id, actor.id())) throw BusinessException.conflict("Đơn đã đổi trạng thái, vui lòng tải lại");
    userRows.audit(actor.id(), "BOOKING_CHECKED_IN", id);
    return detail(bookings.find(id, false).orElseThrow(), actor.id(), true);
  }

  /** Any time after check-in; nights from today on are freed when the guest leaves early. */
  @Transactional
  public BookingDetail checkOut(long id) {
    var scope = access.require();
    var actor = scope.user();
    var b = scoped(scope, id);
    if (!"CHECKED_IN".equals(b.status()) || !bookings.checkOut(id, actor.id()))
      throw BusinessException.conflict("Chỉ trả phòng cho đơn đang lưu trú");
    inventory.releaseFrom(id, LocalDate.now(zone(b)));
    roomOps.markDirty(id);
    userRows.audit(actor.id(), "BOOKING_CHECKED_OUT", id);
    return detail(bookings.find(id, false).orElseThrow(), actor.id(), true);
  }

  static final Set<String> MOVABLE = Set.of("PENDING", "CONFIRMED", "CHECKED_IN");

  /** Free rooms of the same type the guest can move to for the nights still ahead. */
  public List<com.example.api_booking.repository.RoomOpsRepository.Candidate> roomOptions(long id, long room) {
    var scope = access.require();
    var b = bookings.find(id, false).orElseThrow(BookingService::missing);
    access.check(scope, b.hotelId(), BookingService::missing);
    var line = roomOps.line(id, room).orElseThrow(BookingService::lineMissing);
    LocalDate from = remainingFrom(b);
    if (!MOVABLE.contains(b.status()) || !from.isBefore(b.checkOut()) || line.roomTypeId() == null) return List.of();
    return roomOps.candidates(line.roomTypeId(), id, from, b.checkOut());
  }

  /**
   * Phân phòng: moves one room of the booking to another free room of the same type for the
   * nights still ahead (all nights before arrival). The price does not change; a room the guest
   * already slept in becomes DIRTY.
   */
  @Transactional
  public BookingDetail moveRoom(long id, long room, long target) {
    var scope = access.require();
    var b = scoped(scope, id);
    if (!MOVABLE.contains(b.status())) throw BusinessException.conflict("Chỉ đổi phòng cho đơn chưa trả phòng");
    var line = roomOps.line(id, room).orElseThrow(BookingService::lineMissing);
    if (room == target) throw BusinessException.invalid("Phòng mới trùng phòng hiện tại");
    var targetType = roomOps.roomType(target).orElseThrow(() -> new BusinessException(404, "ROOM_NOT_FOUND", "Không tìm thấy phòng"));
    if (!targetType.equals(line.roomTypeId())) throw BusinessException.invalid("Chỉ đổi sang phòng cùng loại");
    if (roomOps.line(id, target).isPresent()) throw BusinessException.conflict("Phòng này đã thuộc đơn");
    LocalDate from = remainingFrom(b);
    if (!from.isBefore(b.checkOut())) throw BusinessException.conflict("Đơn không còn đêm nào để đổi phòng");
    roomOps.lockRooms(room, target);
    if (!roomOps.free(target, id, from, b.checkOut()))
      throw new BusinessException(409, "ROOM_NOT_AVAILABLE", "Phòng mới không còn trống cho các đêm còn lại");
    roomOps.releaseLineFrom(line.lineId(), from);
    if (from.equals(b.checkIn())) {
      roomOps.deleteLine(line.lineId());
    } else {
      int kept = (int) ChronoUnit.DAYS.between(b.checkIn(), from);
      roomOps.shortenLine(line.lineId(), kept, line.pricePerNight().multiply(BigDecimal.valueOf(kept)));
    }
    boolean pending = "PENDING".equals(b.status());
    inventory.reserve(id, target, bookings.roomLabel(target), line.pricePerNight(), from, b.checkOut(), pending ? b.holdExpiresAt() : null);
    if (!pending) inventory.confirm(id);
    roomOps.legacyRoom(id, room, target);
    if ("CHECKED_IN".equals(b.status())) roomOps.markRoomDirty(room);
    userRows.audit(scope.user().id(), "BOOKING_ROOM_MOVED", id);
    return detail(bookings.find(id, false).orElseThrow(), scope.user().id(), true);
  }

  /**
   * Price of the stay on new dates: same room type, room count and services; rooms at today's
   * price. {@code extraToPay} or {@code refundAmount} is the difference with what was paid.
   */
  public record DateChangeQuote(
      LocalDate checkIn,
      LocalDate checkOut,
      int nights,
      BigDecimal pricePerNight,
      BigDecimal roomsTotal,
      BigDecimal servicesTotal,
      BigDecimal oldTotal,
      BigDecimal newTotal,
      BigDecimal paidAmount,
      BigDecimal extraToPay,
      BigDecimal refundAmount,
      int roomsNeeded,
      int roomsFree,
      boolean available) {}

  private record ChangeContext(
      BookingRow booking, BookingRepository.RoomType type, UserRepository.UserRow actor, boolean staff) {}

  /**
   * Owner: PENDING/CONFIRMED before the free-cancellation deadline. Staff of the hotel:
   * PENDING/CONFIRMED at any time. New check-in from today (hotel time), 1–30 nights.
   */
  private ChangeContext changeContext(long id, LocalDate in, LocalDate out, boolean lock) {
    var actor = users.current();
    var b = bookings.find(id, lock).orElseThrow(BookingService::missing);
    boolean staff = staffFor(actor, b);
    if (!staff && b.customerId() != actor.id()) throw missing();
    if (!CUSTOMER_CANCELLABLE.contains(b.status()))
      throw BusinessException.conflict("Chỉ đổi ngày cho đơn chờ xác nhận hoặc đã xác nhận");
    if (!staff && (b.freeCancelUntil() == null || !Instant.now().isBefore(b.freeCancelUntil())))
      throw BusinessException.conflict("Đã quá hạn đổi ngày miễn phí, vui lòng liên hệ khách sạn");
    if (b.roomTypeId() == null) throw BusinessException.conflict("Đơn cũ không theo loại phòng, vui lòng liên hệ khách sạn");
    if (in == null || out == null) throw BusinessException.invalid("Cần ngày nhận và ngày trả phòng");
    long nights = ChronoUnit.DAYS.between(in, out);
    if (nights < 1 || nights > MAX_NIGHTS) throw BusinessException.invalid("Kỳ lưu trú phải từ 1 đến " + MAX_NIGHTS + " đêm");
    if (in.isBefore(LocalDate.now(zone(b)))) throw BusinessException.invalid("Ngày nhận phòng đã qua");
    if (in.equals(b.checkIn()) && out.equals(b.checkOut())) throw BusinessException.invalid("Ngày mới trùng ngày hiện tại");
    var type =
        bookings.roomType(b.roomTypeId())
            .orElseThrow(() -> BusinessException.conflict("Loại phòng đã ngừng bán, vui lòng liên hệ khách sạn"));
    if (b.guests() > type.capacity() * b.roomCount())
      throw BusinessException.conflict("Sức chứa loại phòng đã thay đổi, vui lòng liên hệ khách sạn");
    return new ChangeContext(b, type, actor, staff);
  }

  private DateChangeQuote quote(ChangeContext c, LocalDate in, LocalDate out, int free) {
    var b = c.booking();
    long nights = ChronoUnit.DAYS.between(in, out);
    BigDecimal rooms = c.type().basePrice().multiply(BigDecimal.valueOf(nights * b.roomCount()));
    BigDecimal svc =
        services.lines(b.id()).stream().map(BookingServiceRepository.ServiceLine::subtotal).reduce(BigDecimal.ZERO, BigDecimal::add);
    BigDecimal total = rooms.add(svc);
    BigDecimal paid = payments.netPaid(b.id());
    return new DateChangeQuote(
        in, out, (int) nights, c.type().basePrice(), rooms, svc, b.totalPrice(), total, paid,
        total.subtract(paid).max(BigDecimal.ZERO), paid.subtract(total).max(BigDecimal.ZERO),
        b.roomCount(), free, free >= b.roomCount());
  }

  /** Read-only price and availability for new dates (no rooms are locked). */
  public DateChangeQuote quoteDates(long id, LocalDate in, LocalDate out) {
    var c = changeContext(id, in, out, false);
    int free = roomOps.freeCount(c.type().id(), id, in, out);
    return quote(c, in, out, free);
  }

  /**
   * Moves the stay to new dates in one transaction: locks the type's rooms in id order (as booking
   * does), re-reserves the nights (keeping the same rooms when free), reprices, and refunds what
   * was overpaid or leaves the extra as amount due. Open payment requests of a PENDING booking
   * are closed because their amount is outdated.
   */
  @Transactional
  public BookingDetail changeDates(long id, LocalDate in, LocalDate out) {
    var c = changeContext(id, in, out, true);
    var b = c.booking();
    List<Long> free = bookings.lockFreeRooms(c.type().id(), in, out, id);
    var q = quote(c, in, out, free.size());
    if (!q.available())
      throw new BusinessException(
          409, "ROOM_NOT_AVAILABLE",
          free.isEmpty() ? "Loại phòng đã hết cho ngày mới" : "Chỉ còn " + free.size() + " phòng trống cho ngày mới");
    List<Long> chosen = free.subList(0, b.roomCount());
    ZoneId zone = ZoneId.of(c.type().timezone());
    Instant arrival = in.atTime(c.type().checkInTime()).atZone(zone).toInstant();
    inventory.release(id);
    for (var line : roomOps.lines(id)) roomOps.deleteLine(line.lineId());
    boolean pending = "PENDING".equals(b.status());
    for (long room : chosen)
      inventory.reserve(id, room, bookings.roomLabel(room), c.type().basePrice(), in, out, pending ? b.holdExpiresAt() : null);
    if (!pending) inventory.confirm(id);
    if (!bookings.changeDates(id, in, out, chosen.getFirst(), c.type().basePrice(), q.newTotal(), arrival,
        arrival.minus(24, ChronoUnit.HOURS), CUSTOMER_CANCELLABLE))
      throw BusinessException.conflict("Đơn đã đổi trạng thái, vui lòng tải lại");
    if (pending) payments.expireOpen(id);
    if (q.refundAmount().signum() > 0)
      refund(b, q.refundAmount(), "Đổi ngày " + range(b.checkIn(), b.checkOut()) + " → " + range(in, out) + ": hoàn phần chênh lệch", c.actor().id());
    notifier.money(id, b.code(), b.customerEmail(), "BOOKING_CHANGED", "changed:" + id + ":" + Instant.now().toEpochMilli(), q.newTotal());
    userRows.audit(c.actor().id(), c.staff() ? "BOOKING_DATES_CHANGED_BY_STAFF" : "BOOKING_DATES_CHANGED", id);
    return detail(bookings.find(id, false).orElseThrow(), c.actor().id(), c.staff());
  }

  private static String range(LocalDate in, LocalDate out) {
    var f = DateTimeFormatter.ofPattern("dd/MM");
    return in.format(f) + "–" + out.format(f);
  }

  /** First night that can still change: arrival, or tonight once the stay has started. */
  private static LocalDate remainingFrom(BookingRow b) {
    LocalDate today = LocalDate.now(zone(b));
    return b.checkIn().isAfter(today) ? b.checkIn() : today;
  }

  static BusinessException lineMissing() {
    return new BusinessException(404, "ROOM_LINE_NOT_FOUND", "Phòng này không thuộc đơn");
  }

  private static ZoneId zone(BookingRow b) {
    return ZoneId.of(b.timezone() == null ? "Asia/Ho_Chi_Minh" : b.timezone());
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
    if (staff) {
      LocalDate today = LocalDate.now(zone(b));
      if ("PENDING".equals(b.status())) out.add("CONFIRM");
      if ("CONFIRMED".equals(b.status()) && !today.isBefore(b.checkIn()) && today.isBefore(b.checkOut()))
        out.add("CHECK_IN");
      if ("CHECKED_IN".equals(b.status())) out.add("CHECK_OUT");
      if (CUSTOMER_CANCELLABLE.contains(b.status())) out.add("CANCEL");
      if (MOVABLE.contains(b.status()) && remainingFrom(b).isBefore(b.checkOut())) out.add("MOVE_ROOM");
      if (CUSTOMER_CANCELLABLE.contains(b.status()) && b.roomTypeId() != null) out.add("CHANGE_DATES");
    } else if (b.customerId() == viewer) {
      if (PaymentService.payable(b, Instant.now()) && payments.appliedTotal(b.id()).signum() == 0)
        out.add("PAY");
      boolean paidLate =
          payments.appliedTotal(b.id()).signum() > 0
              && b.freeCancelUntil() != null
              && !Instant.now().isBefore(b.freeCancelUntil());
      if (CUSTOMER_CANCELLABLE.contains(b.status()) && beforeArrival && !paidLate) out.add("CANCEL");
      if (CUSTOMER_CANCELLABLE.contains(b.status()) && b.freeCancelUntil() != null
          && Instant.now().isBefore(b.freeCancelUntil()) && b.roomTypeId() != null) out.add("CHANGE_DATES");
      if (Set.of("CONFIRMED", "CHECKED_IN").contains(b.status()) && !methods().isEmpty()
          && b.totalPrice().compareTo(payments.netPaid(b.id())) > 0) out.add("PAY_BALANCE");
    }
    return out;
  }

  /** Online payment methods configured on this server, VNPAY first. */
  private List<String> methods() {
    var out = new ArrayList<String>();
    if (vnpay.ready()) out.add("VNPAY");
    if (bank.ready()) out.add("VIETQR");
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
        servicesTotal, actions(b, viewer, staff), payment(b),
        new HotelContact(b.hotelName(), b.hotelAddress(), b.hotelPhone(), b.hotelEmail()));
  }

  PaymentSummary payment(BookingRow b) {
    var list = payments.forBooking(b.id());
    var refunds = payments.refundsForBooking(b.id());
    BigDecimal paid =
        list.stream()
            .filter(p -> "PAID".equals(p.status()) && p.applied())
            .map(PaymentRepository.Payment::amount)
            .reduce(BigDecimal.ZERO, BigDecimal::add);
    BigDecimal refund =
        refunds.stream().map(PaymentRepository.Refund::amount).reduce(BigDecimal.ZERO, BigDecimal::add);
    BigDecimal net = payments.netPaid(b.id());
    boolean open = Set.of("PENDING", "CONFIRMED", "CHECKED_IN").contains(b.status());
    return new PaymentSummary(
        "PENDING".equals(b.status()) ? b.holdExpiresAt() : null,
        !methods().isEmpty(),
        methods(),
        PaymentService.deposit(b.totalPrice()),
        paid,
        open ? b.totalPrice().subtract(net).max(BigDecimal.ZERO) : BigDecimal.ZERO,
        refund,
        list.stream()
            .map(p -> new PaymentLine(p.id(), p.reference(), p.option(), p.amount(), p.status(),
                p.reviewReason(), p.expiresAt(), p.paidAt(), p.createdAt(), p.provider()))
            .toList(),
        refunds.stream()
            .map(r -> new RefundLine(r.id(), r.paymentId(), r.amount(), r.status(), r.reason(),
                r.reference(), r.createdAt(), r.refundedAt()))
            .toList());
  }

  private List<RoomLine> inventoryLines(long booking) {
    return roomOps.lines(booking).stream()
        .map(l -> new RoomLine(l.roomId(), l.roomCode(), l.label(), l.pricePerNight(), l.nights(), l.subtotal(), l.housekeeping()))
        .toList();
  }

  private static String code(LocalDate today) {
    var sb = new StringBuilder("WBO").append(today.format(DateTimeFormatter.ofPattern("yyMMdd"))).append('-');
    for (int i = 0; i < 6; i++) sb.append(CODE_CHARS[RANDOM.nextInt(CODE_CHARS.length)]);
    return sb.toString();
  }
}
