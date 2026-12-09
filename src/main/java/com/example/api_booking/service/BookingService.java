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
  private final Notifier notifier;

  public BookingService(
      BookingRepository bookings,
      InventoryRepository inventory,
      BookingServiceRepository services,
      UserService users,
      UserRepository userRows,
      BookingLifecycleRepository lifecycle,
      PaymentRepository payments,
      BankTransferSettings bank,
      Notifier notifier) {
    this.bookings = bookings;
    this.inventory = inventory;
    this.services = services;
    this.users = users;
    this.userRows = userRows;
    this.lifecycle = lifecycle;
    this.payments = payments;
    this.bank = bank;
    this.notifier = notifier;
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
      List<String> actions,
      PaymentSummary payment) {}

  public record PaymentLine(
      long id,
      String reference,
      String option,
      BigDecimal amount,
      String status,
      String reviewReason,
      Instant expiresAt,
      Instant paidAt,
      Instant createdAt) {}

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
    try {
      id =
          bookings.create(
              customer.id(), name, customer.email(), type, chosen.getFirst(), r.rooms(),
              r.checkIn(), r.checkOut(), r.guests(), total, key, code(today), note, arrival, freeUntil,
              holdUntil);
    } catch (DuplicateKeyException e) {
      // Same key sent twice at once: the other request created it.
      throw BusinessException.conflict("Yêu cầu đặt phòng đang được xử lý, vui lòng tải lại");
    }
    for (long room : chosen)
      inventory.reserve(id, room, bookings.roomLabel(room), type.basePrice(), r.checkIn(), r.checkOut(), holdUntil);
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

  /**
   * Owner: PENDING/CONFIRMED before the check-in time; once paid, only until the free-cancellation
   * deadline. Staff: PENDING/CONFIRMED at any time (for example a guest who calls the hotel or
   * never arrives), with a reason. Every payment applied to the booking gets a full refund.
   */
  @Transactional
  public BookingDetail cancel(long id, String reason) {
    var actor = users.current();
    boolean staff = isStaff(actor.id());
    var b = bookings.find(id, true).filter(x -> staff || x.customerId() == actor.id()).orElseThrow(BookingService::missing);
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

  /** Full refund of each payment applied to the booking (bank transfers are paid back by hand). */
  private void refundApplied(BookingRow b, String reason, long actor) {
    for (var p : payments.forBooking(b.id())) {
      if (!"PAID".equals(p.status()) || !p.applied()) continue;
      payments
          .requestRefund(p, "Hủy đơn: " + reason, actor)
          .ifPresent(
              refund ->
                  notifier.money(
                      b.id(), b.code(), b.customerEmail(), "REFUND_REQUESTED", "refund:" + refund, p.amount()));
    }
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
    staff();
    String query = q == null || q.isBlank() ? null : q.strip();
    if (query != null && query.length() > 320) throw BusinessException.invalid("Từ khóa quá dài");
    return map(bookings.list(p, null, status(status), hotelId, query));
  }

  @Transactional
  public BookingDetail confirm(long id) {
    var actor = staff();
    var b = bookings.find(id, true).orElseThrow(BookingService::missing);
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
    var actor = staff();
    var b = bookings.find(id, true).orElseThrow(BookingService::missing);
    if (!"CONFIRMED".equals(b.status()))
      throw BusinessException.conflict("Chỉ nhận phòng cho đơn đã xác nhận");
    LocalDate today = LocalDate.now(zone(b));
    if (today.isBefore(b.checkIn()))
      throw BusinessException.conflict("Chưa tới ngày nhận phòng " + b.checkIn());
    if (!today.isBefore(b.checkOut()))
      throw BusinessException.conflict("Đã qua ngày trả phòng, không thể nhận phòng");
    if (!bookings.checkIn(id, actor.id())) throw BusinessException.conflict("Đơn đã đổi trạng thái, vui lòng tải lại");
    userRows.audit(actor.id(), "BOOKING_CHECKED_IN", id);
    return detail(bookings.find(id, false).orElseThrow(), actor.id(), true);
  }

  /** Any time after check-in; nights from today on are freed when the guest leaves early. */
  @Transactional
  public BookingDetail checkOut(long id) {
    var actor = staff();
    var b = bookings.find(id, true).orElseThrow(BookingService::missing);
    if (!"CHECKED_IN".equals(b.status()) || !bookings.checkOut(id, actor.id()))
      throw BusinessException.conflict("Chỉ trả phòng cho đơn đang lưu trú");
    inventory.releaseFrom(id, LocalDate.now(zone(b)));
    userRows.audit(actor.id(), "BOOKING_CHECKED_OUT", id);
    return detail(bookings.find(id, false).orElseThrow(), actor.id(), true);
  }

  private UserRepository.UserRow staff() {
    var actor = users.current();
    if (!isStaff(actor.id())) throw new BusinessException(403, "ACCESS_DENIED", "Không có quyền thực hiện");
    return actor;
  }

  private static ZoneId zone(BookingRow b) {
    return ZoneId.of(b.timezone() == null ? "Asia/Ho_Chi_Minh" : b.timezone());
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
    if (staff) {
      LocalDate today = LocalDate.now(zone(b));
      if ("PENDING".equals(b.status())) out.add("CONFIRM");
      if ("CONFIRMED".equals(b.status()) && !today.isBefore(b.checkIn()) && today.isBefore(b.checkOut()))
        out.add("CHECK_IN");
      if ("CHECKED_IN".equals(b.status())) out.add("CHECK_OUT");
      if (CUSTOMER_CANCELLABLE.contains(b.status())) out.add("CANCEL");
    } else if (b.customerId() == viewer) {
      if (PaymentService.payable(b, Instant.now()) && payments.appliedTotal(b.id()).signum() == 0)
        out.add("PAY");
      boolean paidLate =
          payments.appliedTotal(b.id()).signum() > 0
              && b.freeCancelUntil() != null
              && !Instant.now().isBefore(b.freeCancelUntil());
      if (CUSTOMER_CANCELLABLE.contains(b.status()) && beforeArrival && !paidLate) out.add("CANCEL");
    }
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
        servicesTotal, actions(b, viewer, staff), payment(b));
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
    boolean open = Set.of("PENDING", "CONFIRMED", "CHECKED_IN").contains(b.status());
    return new PaymentSummary(
        "PENDING".equals(b.status()) ? b.holdExpiresAt() : null,
        bank.ready(),
        PaymentService.deposit(b.totalPrice()),
        paid,
        open ? b.totalPrice().subtract(paid).max(BigDecimal.ZERO) : BigDecimal.ZERO,
        refund,
        list.stream()
            .map(p -> new PaymentLine(p.id(), p.reference(), p.option(), p.amount(), p.status(),
                p.reviewReason(), p.expiresAt(), p.paidAt(), p.createdAt()))
            .toList(),
        refunds.stream()
            .map(r -> new RefundLine(r.id(), r.paymentId(), r.amount(), r.status(), r.reason(),
                r.reference(), r.createdAt(), r.refundedAt()))
            .toList());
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
