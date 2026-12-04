package com.example.api_booking.service;

import com.example.api_booking.common.api.PageQuery;
import com.example.api_booking.common.api.PageResponse;
import com.example.api_booking.common.exception.BusinessException;
import com.example.api_booking.repository.BookingRepository;
import com.example.api_booking.repository.PaymentRepository;
import com.example.api_booking.repository.UserRepository;
import java.util.Set;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Reconciliation desk. ADMIN and RECEPTIONIST see payments and refunds; only ADMIN records money
 * by hand: a transfer the webhook missed, a refund for money that could not be applied, and the
 * transfer back that completes a refund.
 */
@Service
public class PaymentDeskService {
  static final Set<String> PAYMENT_STATUSES = Set.of("PENDING", "PAID", "FAILED", "EXPIRED");
  static final Set<String> REFUND_STATUSES = Set.of("PENDING", "REFUNDED", "FAILED");

  private final PaymentRepository payments;
  private final BookingRepository bookings;
  private final PaymentService paymentService;
  private final UserService users;
  private final UserRepository userRows;
  private final Notifier notifier;

  public PaymentDeskService(
      PaymentRepository payments,
      BookingRepository bookings,
      PaymentService paymentService,
      UserService users,
      UserRepository userRows,
      Notifier notifier) {
    this.payments = payments;
    this.bookings = bookings;
    this.paymentService = paymentService;
    this.users = users;
    this.userRows = userRows;
    this.notifier = notifier;
  }

  public record Settled(String result, PaymentService.PaymentView payment) {}

  public PageResponse<PaymentRepository.DeskPayment> payments(
      PageQuery p, String status, boolean review, String q) {
    staff();
    if (status != null && !PAYMENT_STATUSES.contains(status))
      throw BusinessException.invalid("Trạng thái thanh toán không hợp lệ");
    return payments.desk(p, status, review, query(q));
  }

  public PageResponse<PaymentRepository.DeskRefund> refunds(PageQuery p, String status) {
    staff();
    if (status != null && !REFUND_STATUSES.contains(status))
      throw BusinessException.invalid("Trạng thái hoàn tiền không hợp lệ");
    return payments.refundDesk(p, status);
  }

  /**
   * ADMIN saw the transfer on the bank statement: same rules as the webhook, for the requested
   * amount. Late or extra money is kept for a refund instead of being applied.
   */
  @Transactional
  public Settled confirm(long id, String transaction) {
    var admin = admin();
    var p = payments.find(id, false).orElseThrow(PaymentRepository::missing);
    if (!Set.of("PENDING", "EXPIRED").contains(p.status()))
      throw BusinessException.conflict("Giao dịch này đã được ghi nhận");
    String result;
    try {
      result = paymentService.settle(id, "MANUAL-" + transaction.strip(), p.amount(), admin.id());
    } catch (org.springframework.dao.DuplicateKeyException e) {
      throw BusinessException.conflict("Mã giao dịch ngân hàng này đã được dùng cho khoản khác");
    }
    userRows.audit(admin.id(), "PAYMENT_CONFIRMED_MANUALLY", id);
    return new Settled(result, view(id));
  }

  /** Refund for money that was received but not applied to the booking (late or extra). */
  @Transactional
  public PaymentService.PaymentView refund(long id, String reason) {
    var admin = admin();
    var first = payments.find(id, false).orElseThrow(PaymentRepository::missing);
    var b = bookings.find(first.bookingId(), true).orElseThrow(PaymentRepository::missing);
    var p = payments.find(id, true).orElseThrow();
    if (!"PAID".equals(p.status()) || p.applied())
      throw BusinessException.conflict(
          "Chỉ hoàn trực tiếp khoản tiền chưa áp vào đơn; khoản đã áp được hoàn khi hủy đơn");
    long refund =
        payments
            .requestRefund(p, reason.strip(), admin.id())
            .orElseThrow(() -> BusinessException.conflict("Khoản này đã có yêu cầu hoàn tiền"));
    notifier.money(b.id(), b.code(), b.customerEmail(), "REFUND_REQUESTED", "refund:" + refund, p.amount());
    userRows.audit(admin.id(), "REFUND_REQUESTED", refund);
    return view(id);
  }

  /** ADMIN transferred the money back; {@code reference} is the bank reference of that transfer. */
  @Transactional
  public PaymentRepository.Refund completeRefund(long id, String reference) {
    var admin = admin();
    var r = payments.refund(id, true).orElseThrow(PaymentRepository::missing);
    if (!payments.completeRefund(id, reference.strip(), admin.id()))
      throw BusinessException.conflict("Yêu cầu hoàn tiền đã được xử lý");
    var b = bookings.find(r.bookingId(), false).orElseThrow();
    notifier.money(b.id(), b.code(), b.customerEmail(), "REFUND_COMPLETED", "refund:" + id, r.amount());
    userRows.audit(admin.id(), "REFUND_COMPLETED", id);
    return payments.refund(id, false).orElseThrow();
  }

  private PaymentService.PaymentView view(long id) {
    var p = payments.find(id, false).orElseThrow();
    return paymentService.view(p, bookings.find(p.bookingId(), false).orElseThrow());
  }

  private static String query(String q) {
    if (q == null || q.isBlank()) return null;
    if (q.length() > 320) throw BusinessException.invalid("Từ khóa quá dài");
    return q.strip();
  }

  private UserRepository.UserRow staff() {
    var actor = users.current();
    var roles = userRows.roles(actor.id());
    if (!roles.contains("ADMIN") && !roles.contains("RECEPTIONIST"))
      throw new BusinessException(403, "ACCESS_DENIED", "Không có quyền thực hiện");
    return actor;
  }

  private UserRepository.UserRow admin() {
    var actor = users.current();
    if (!userRows.roles(actor.id()).contains("ADMIN"))
      throw new BusinessException(403, "ACCESS_DENIED", "Chỉ quản trị viên được ghi nhận tiền");
    return actor;
  }
}
