package com.example.api_booking.service;

import com.example.api_booking.common.exception.BusinessException;
import com.example.api_booking.repository.BookingRepository;
import com.example.api_booking.repository.BookingRepository.BookingRow;
import com.example.api_booking.repository.InventoryRepository;
import com.example.api_booking.repository.PaymentRepository;
import com.example.api_booking.repository.PaymentRepository.Payment;
import com.example.api_booking.repository.UserRepository;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * VietQR bank transfers. The customer opens a payment request for the whole stay or a 30% deposit
 * while the room hold lasts; money is recorded only from the bank webhook (or by an ADMIN by hand),
 * never from the browser. A verified payment confirms the booking.
 */
@Service
public class PaymentService {
  static final BigDecimal DEPOSIT_RATE = new BigDecimal("0.30");
  static final int MAX_REQUESTS = 5;
  static final Set<String> OPTIONS = Set.of("FULL", "DEPOSIT");
  private static final Pattern KEY = Pattern.compile("[A-Za-z0-9_-]{8,100}");
  /** Transfer content: banks keep letters and digits, so the reference has nothing else. */
  static final Pattern REFERENCE = Pattern.compile("WBOTT[A-Z0-9]{8}");

  private static final char[] CHARS = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789".toCharArray();
  private static final SecureRandom RANDOM = new SecureRandom();

  private final PaymentRepository payments;
  private final BookingRepository bookings;
  private final InventoryRepository inventory;
  private final UserService users;
  private final UserRepository userRows;
  private final BankTransferSettings bank;
  private final Notifier notifier;

  public PaymentService(
      PaymentRepository payments,
      BookingRepository bookings,
      InventoryRepository inventory,
      UserService users,
      UserRepository userRows,
      BankTransferSettings bank,
      Notifier notifier) {
    this.payments = payments;
    this.bookings = bookings;
    this.inventory = inventory;
    this.users = users;
    this.userRows = userRows;
    this.bank = bank;
    this.notifier = notifier;
  }

  public record Transfer(
      String bankName,
      String bankBin,
      String accountNumber,
      String accountName,
      BigDecimal amount,
      String content,
      String qrPayload) {}

  public record PaymentView(
      long id,
      long bookingId,
      String bookingCode,
      String bookingStatus,
      String reference,
      String option,
      BigDecimal amount,
      String status,
      String reviewReason,
      Instant expiresAt,
      Instant paidAt,
      Instant createdAt,
      Transfer transfer) {}

  public record Started(PaymentView payment, boolean created) {}

  /** 30% of the total, rounded to the nearest 1,000 ₫. */
  public static BigDecimal deposit(BigDecimal total) {
    return total.multiply(DEPOSIT_RATE).divide(BigDecimal.valueOf(1000), 0, RoundingMode.HALF_UP)
        .multiply(BigDecimal.valueOf(1000));
  }

  /** True while the customer may still open a payment request for the booking. */
  static boolean payable(BookingRow b, Instant now) {
    return "PENDING".equals(b.status())
        && (b.holdExpiresAt() == null || now.isBefore(b.holdExpiresAt()));
  }

  @Transactional
  public Started start(long bookingId, String option, String key) {
    var customer = users.require("CUSTOMER");
    if (key == null || !KEY.matcher(key).matches())
      throw BusinessException.invalid("Idempotency-Key phải có 8–100 ký tự chữ, số, - hoặc _");
    if (option == null || !OPTIONS.contains(option))
      throw BusinessException.invalid("Hình thức thanh toán phải là FULL hoặc DEPOSIT");
    var b =
        bookings.find(bookingId, true)
            .filter(x -> x.customerId() == customer.id())
            .orElseThrow(BookingService::missing);
    var previous = payments.byKey(b.id(), key);
    if (previous.isPresent()) return new Started(view(previous.get(), b), false);
    if (!bank.ready())
      throw new BusinessException(
          503, "PAYMENT_UNAVAILABLE", "Thanh toán chuyển khoản chưa được cấu hình, vui lòng thử lại sau");
    if (!payable(b, Instant.now()))
      throw BusinessException.conflict(
          "EXPIRED".equals(b.status()) || "PENDING".equals(b.status())
              ? "Đã hết thời gian giữ phòng, vui lòng đặt lại"
              : "Đơn không còn chờ thanh toán");
    if (payments.appliedTotal(b.id()).signum() > 0)
      throw BusinessException.conflict("Đơn đã được thanh toán");
    if (payments.forBooking(b.id()).size() >= MAX_REQUESTS)
      throw BusinessException.conflict("Đã tạo quá nhiều yêu cầu thanh toán cho đơn này");
    BigDecimal amount = "FULL".equals(option) ? b.totalPrice() : deposit(b.totalPrice());
    long id;
    try {
      id = payments.create(b.id(), option, amount, reference(), key, b.holdExpiresAt());
    } catch (DuplicateKeyException e) {
      throw BusinessException.conflict("Yêu cầu thanh toán đang được xử lý, vui lòng tải lại");
    }
    userRows.audit(customer.id(), "PAYMENT_REQUESTED", b.id());
    return new Started(view(payments.find(id, false).orElseThrow(), b), true);
  }

  /** Owner or staff; anyone else gets 404. */
  public PaymentView get(long id) {
    var actor = users.current();
    boolean staff = isStaff(actor.id());
    var p = payments.find(id, false).orElseThrow(PaymentRepository::missing);
    var b =
        bookings.find(p.bookingId(), false)
            .filter(x -> staff || x.customerId() == actor.id())
            .orElseThrow(PaymentRepository::missing);
    return view(p, b);
  }

  public record BankEvent(
      String eventId, String reference, BigDecimal amount, String transaction, String account) {}

  /**
   * Bank webhook: finds the payment by the reference in the transfer content. Unknown references
   * and repeated events are ignored so the bank does not retry them forever.
   */
  @Transactional
  public String receive(BankEvent event) {
    if (event.account() != null
        && !event.account().isBlank()
        && !event.account().replace(" ", "").equals(bank.accountNumber())) return "IGNORED_ACCOUNT";
    var found = payments.byReference(event.reference());
    if (found.isEmpty()) return "UNKNOWN_REFERENCE";
    if (!payments.firstEvent(found.get().id(), "VIETQR", event.eventId())) return "DUPLICATE_EVENT";
    return settle(found.get().id(), event.transaction(), event.amount(), null);
  }

  /**
   * Records money for a payment request. Applied to the booking when the booking can still take
   * it; otherwise kept for staff to refund (late, duplicate or extra transfer).
   */
  String settle(long paymentId, String transaction, BigDecimal received, Long actor) {
    var first = payments.find(paymentId, false).orElseThrow(PaymentRepository::missing);
    // Lock order everywhere: booking, then its payments.
    var b = bookings.find(first.bookingId(), true).orElseThrow(BookingService::missing);
    var p = payments.find(paymentId, true).orElseThrow();
    if ("PAID".equals(p.status())) return "ALREADY_PAID";
    if (p.amount().compareTo(received) != 0) {
      payments.mismatch(p.id(), received, transaction);
      return "AMOUNT_MISMATCH";
    }
    BigDecimal paid = payments.appliedTotal(b.id());
    boolean fits = paid.add(p.amount()).compareTo(b.totalPrice()) <= 0;
    String review = null;
    switch (b.status()) {
      case "PENDING" -> {
        // A late transfer still counts while nobody else has taken the rooms.
        if (!inventory.intact(b.id())) review = "LATE_PAYMENT";
      }
      case "CONFIRMED", "CHECKED_IN" -> {
        if (!fits) review = "OVERPAID";
      }
      default -> review = "LATE_PAYMENT";
    }
    if (!payments.paid(p.id(), transaction, received, review == null, review, actor))
      return "ALREADY_PAID";
    if (review != null) return review;
    if ("PENDING".equals(b.status())) {
      if (!bookings.confirm(b.id(), null)) throw BusinessException.conflict("Đơn đã đổi trạng thái");
      inventory.confirm(b.id());
    }
    notifier.money(b.id(), b.code(), b.customerEmail(), "PAYMENT_RECEIVED", "payment:" + p.id(), p.amount());
    return "APPLIED";
  }

  PaymentView view(Payment p, BookingRow b) {
    Transfer transfer =
        "PENDING".equals(p.status()) && bank.ready()
            ? new Transfer(
                bank.bankName(),
                bank.bankBin(),
                bank.accountNumber(),
                bank.accountName(),
                p.amount(),
                p.reference(),
                VietQr.payload(bank.bankBin(), bank.accountNumber(), p.amount(), p.reference()))
            : null;
    return new PaymentView(
        p.id(), b.id(), b.code(), b.status(), p.reference(), p.option(), p.amount(), p.status(),
        p.reviewReason(), p.expiresAt(), p.paidAt(), p.createdAt(), transfer);
  }

  /** First payment reference found in the transfer content, if any. */
  public static Optional<String> referenceIn(String content) {
    if (content == null) return Optional.empty();
    var m = REFERENCE.matcher(content.toUpperCase(java.util.Locale.ROOT).replace(" ", ""));
    return m.find() ? Optional.of(m.group()) : Optional.empty();
  }

  boolean isStaff(long user) {
    var roles = userRows.roles(user);
    return roles.contains("ADMIN") || roles.contains("RECEPTIONIST");
  }

  private static String reference() {
    var sb = new StringBuilder("WBOTT");
    for (int i = 0; i < 8; i++) sb.append(CHARS[RANDOM.nextInt(CHARS.length)]);
    return sb.toString();
  }
}
