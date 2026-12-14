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
 * Online payment by VietQR bank transfer or the VNPAY gateway. The customer opens a payment
 * request for the whole stay or a 30% deposit while the room hold lasts (or the balance of a
 * confirmed stay); money is recorded only from the bank webhook, a VNPAY-signed result, or an
 * ADMIN by hand, never from what the browser says. A verified payment confirms the booking.
 */
@Service
public class PaymentService {
  static final BigDecimal DEPOSIT_RATE = new BigDecimal("0.30");
  static final int MAX_REQUESTS = 5;
  static final Set<String> OPTIONS = Set.of("FULL", "DEPOSIT", "BALANCE");
  static final Set<String> METHODS = Set.of("VIETQR", "VNPAY");
  /** How long the VNPAY page accepts the payment when no room hold limits it. */
  static final long VNPAY_MINUTES = 15;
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
  private final VnpaySettings vnpay;
  private final Notifier notifier;
  private final StaffAccess access;

  public PaymentService(
      PaymentRepository payments,
      BookingRepository bookings,
      InventoryRepository inventory,
      UserService users,
      UserRepository userRows,
      BankTransferSettings bank,
      VnpaySettings vnpay,
      Notifier notifier,
      StaffAccess access) {
    this.payments = payments;
    this.bookings = bookings;
    this.inventory = inventory;
    this.users = users;
    this.userRows = userRows;
    this.bank = bank;
    this.vnpay = vnpay;
    this.notifier = notifier;
    this.access = access;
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
      String method,
      Transfer transfer,
      String payUrl) {}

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
  public Started start(long bookingId, String option, String method, String key, String clientIp) {
    var customer = users.require("CUSTOMER");
    if (key == null || !KEY.matcher(key).matches())
      throw BusinessException.invalid("Idempotency-Key phải có 8–100 ký tự chữ, số, - hoặc _");
    if (option == null || !OPTIONS.contains(option))
      throw BusinessException.invalid("Hình thức thanh toán phải là FULL, DEPOSIT hoặc BALANCE");
    String provider = method == null || method.isBlank() ? "VIETQR" : method;
    if (!METHODS.contains(provider))
      throw BusinessException.invalid("Phương thức thanh toán phải là VIETQR hoặc VNPAY");
    var b =
        bookings.find(bookingId, true)
            .filter(x -> x.customerId() == customer.id())
            .orElseThrow(BookingService::missing);
    var previous = payments.byKey(b.id(), key);
    if (previous.isPresent())
      return new Started(started(previous.get(), b, clientIp), false);
    if ("VIETQR".equals(provider) ? !bank.ready() : !vnpay.ready())
      throw new BusinessException(
          503,
          "PAYMENT_UNAVAILABLE",
          ("VIETQR".equals(provider) ? "Thanh toán chuyển khoản" : "Cổng VNPAY")
              + " chưa được cấu hình, vui lòng thử lại sau");
    BigDecimal net = payments.netPaid(b.id());
    BigDecimal amount;
    Instant expires;
    if ("BALANCE".equals(option)) {
      // The rest of a confirmed stay: after a deposit, or after a date change that costs more.
      if (!Set.of("CONFIRMED", "CHECKED_IN").contains(b.status()))
        throw BusinessException.conflict("Chỉ thanh toán phần còn lại cho đơn đã xác nhận");
      amount = b.totalPrice().subtract(net);
      if (amount.signum() <= 0) throw BusinessException.conflict("Đơn không còn khoản phải trả");
      expires = null;
    } else {
      if (!payable(b, Instant.now()))
        throw BusinessException.conflict(
            "EXPIRED".equals(b.status()) || "PENDING".equals(b.status())
                ? "Đã hết thời gian giữ phòng, vui lòng đặt lại"
                : "Đơn không còn chờ thanh toán");
      if (payments.appliedTotal(b.id()).signum() > 0)
        throw BusinessException.conflict("Đơn đã được thanh toán");
      amount = "FULL".equals(option) ? b.totalPrice() : deposit(b.totalPrice());
      expires = b.holdExpiresAt();
    }
    if (payments.forBooking(b.id()).size() >= MAX_REQUESTS)
      throw BusinessException.conflict("Đã tạo quá nhiều yêu cầu thanh toán cho đơn này");
    long id;
    try {
      id = payments.create(b.id(), provider, option, amount, reference(), key, expires);
    } catch (DuplicateKeyException e) {
      throw BusinessException.conflict("Yêu cầu thanh toán đang được xử lý, vui lòng tải lại");
    }
    userRows.audit(customer.id(), "PAYMENT_REQUESTED", b.id());
    return new Started(started(payments.find(id, false).orElseThrow(), b, clientIp), true);
  }

  /** The view plus, for an open VNPAY request, a freshly signed payment page URL. */
  private PaymentView started(Payment p, BookingRow b, String clientIp) {
    var v = view(p, b);
    if (!"VNPAY".equals(p.provider()) || !"PENDING".equals(p.status()) || !vnpay.ready()) return v;
    Instant now = Instant.now();
    Instant until = now.plus(VNPAY_MINUTES, java.time.temporal.ChronoUnit.MINUTES);
    if (p.expiresAt() != null && p.expiresAt().isBefore(until)) until = p.expiresAt();
    if (!until.isAfter(now)) return v;
    var fields = new java.util.HashMap<String, String>();
    fields.put("vnp_Version", Vnpay.VERSION);
    fields.put("vnp_Command", "pay");
    fields.put("vnp_TmnCode", vnpay.tmnCode());
    fields.put("vnp_Amount", Vnpay.amount(p.amount()));
    fields.put("vnp_CurrCode", "VND");
    fields.put("vnp_TxnRef", p.reference());
    fields.put("vnp_OrderInfo", "Thanh toan don " + b.code());
    fields.put("vnp_OrderType", "other");
    fields.put("vnp_Locale", "vn");
    fields.put("vnp_ReturnUrl", vnpay.returnUrl());
    fields.put("vnp_IpAddr", clientIp == null || clientIp.contains(":") ? "127.0.0.1" : clientIp);
    fields.put("vnp_CreateDate", Vnpay.time(now));
    fields.put("vnp_ExpireDate", Vnpay.time(until));
    String url = Vnpay.url(vnpay.payUrl(), vnpay.hashSecret(), fields);
    return new PaymentView(
        v.id(), v.bookingId(), v.bookingCode(), v.bookingStatus(), v.reference(), v.option(),
        v.amount(), v.status(), v.reviewReason(), v.expiresAt(), v.paidAt(), v.createdAt(),
        v.method(), null, url);
  }

  /** IPN answer in VNPAY's own format, plus the booking for the return page. */
  public record VnpayResult(String rspCode, String message, String outcome, Long bookingId) {}

  /**
   * Handles a VNPAY result, from the IPN call or the customer's return redirect: both carry
   * VNPAY's signature, so either may record the money; the second one finds it already done.
   */
  @Transactional
  public VnpayResult vnpay(java.util.Map<String, String> fields) {
    if (!vnpay.ready() || !Vnpay.verify(vnpay.hashSecret(), fields))
      return new VnpayResult("97", "Invalid signature", "INVALID_SIGNATURE", null);
    if (!vnpay.tmnCode().equals(fields.get("vnp_TmnCode")))
      return new VnpayResult("01", "Order not found", "UNKNOWN_REFERENCE", null);
    var found = payments.byReference("VNPAY", String.valueOf(fields.get("vnp_TxnRef")));
    if (found.isEmpty()) return new VnpayResult("01", "Order not found", "UNKNOWN_REFERENCE", null);
    var p = found.get();
    BigDecimal amount;
    try {
      amount = Vnpay.amountOf(fields.get("vnp_Amount"));
    } catch (RuntimeException e) {
      return new VnpayResult("04", "Invalid amount", "AMOUNT_MISMATCH", p.bookingId());
    }
    if (amount.compareTo(p.amount()) != 0)
      return new VnpayResult("04", "Invalid amount", "AMOUNT_MISMATCH", p.bookingId());
    boolean success =
        "00".equals(fields.get("vnp_ResponseCode"))
            && "00".equals(fields.get("vnp_TransactionStatus"));
    if (!success) {
      if (!Set.of("PENDING", "EXPIRED").contains(p.status()))
        return new VnpayResult("02", "Order already confirmed", p.status(), p.bookingId());
      payments.failed(p.id());
      return new VnpayResult("00", "Confirm Success", "FAILED", p.bookingId());
    }
    String outcome = settle(p.id(), "VNPAY-" + fields.get("vnp_TransactionNo"), amount, null);
    if ("ALREADY_PAID".equals(outcome))
      return new VnpayResult("02", "Order already confirmed", outcome, p.bookingId());
    return new VnpayResult("00", "Confirm Success", outcome, p.bookingId());
  }

  /** Owner or staff; anyone else gets 404. */
  public PaymentView get(long id) {
    var actor = users.current();
    var p = payments.find(id, false).orElseThrow(PaymentRepository::missing);
    var b = bookings.find(p.bookingId(), false).orElseThrow(PaymentRepository::missing);
    boolean staff = access.scope(actor).map(sc -> sc.covers(b.hotelId())).orElse(false);
    if (!staff && b.customerId() != actor.id()) throw PaymentRepository.missing();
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
    var found = payments.byReference("VIETQR", event.reference());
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
    BigDecimal paid = payments.netPaid(b.id());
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
        "PENDING".equals(p.status()) && "VIETQR".equals(p.provider()) && bank.ready()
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
        p.reviewReason(), p.expiresAt(), p.paidAt(), p.createdAt(), p.provider(), transfer, null);
  }

  /** First payment reference found in the transfer content, if any. */
  public static Optional<String> referenceIn(String content) {
    if (content == null) return Optional.empty();
    var m = REFERENCE.matcher(content.toUpperCase(java.util.Locale.ROOT).replace(" ", ""));
    return m.find() ? Optional.of(m.group()) : Optional.empty();
  }

  private static String reference() {
    var sb = new StringBuilder("WBOTT");
    for (int i = 0; i < 8; i++) sb.append(CHARS[RANDOM.nextInt(CHARS.length)]);
    return sb.toString();
  }
}
