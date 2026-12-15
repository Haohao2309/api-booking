package com.example.api_booking.service;

import com.example.api_booking.common.api.PageQuery;
import com.example.api_booking.common.api.PageResponse;
import com.example.api_booking.common.exception.BusinessException;
import com.example.api_booking.repository.AccountAdminRepository;
import com.example.api_booking.repository.AccountAdminRepository.Account;
import com.example.api_booking.repository.UserRepository;
import java.util.Set;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * ADMIN looks up accounts, changes an account's role and locks or unlocks it. An admin cannot
 * change or lock their own account, and the last enabled admin always stays. A role change or
 * lock ends that account's sessions.
 */
@Service
public class AccountAdminService {
  static final Set<String> ROLES = Set.of("ADMIN", "CUSTOMER", "RECEPTIONIST");

  private final AccountAdminRepository accounts;
  private final UserRepository userRows;
  private final UserService users;
  private final com.example.api_booking.repository.StaffHotelRepository staffHotels;

  public AccountAdminService(
      AccountAdminRepository accounts,
      UserRepository userRows,
      UserService users,
      com.example.api_booking.repository.StaffHotelRepository staffHotels) {
    this.accounts = accounts;
    this.userRows = userRows;
    this.users = users;
    this.staffHotels = staffHotels;
  }

  /** Hotels a receptionist works for. */
  public java.util.List<com.example.api_booking.repository.StaffHotelRepository.HotelRef> hotels(long id) {
    users.require("ADMIN");
    accounts.find(id).orElseThrow(AccountAdminService::missing);
    return staffHotels.hotels(staffHotels.hotelIds(id));
  }

  /** Replaces a receptionist's hotels; only RECEPTIONIST accounts have hotels (ADMIN sees all). */
  @Transactional
  public java.util.List<com.example.api_booking.repository.StaffHotelRepository.HotelRef> setHotels(
      long id, java.util.List<Long> hotelIds) {
    var admin = users.require("ADMIN");
    userRows.find(id, true);
    var target = accounts.find(id).orElseThrow(AccountAdminService::missing);
    if (!"RECEPTIONIST".equals(target.role()))
      throw BusinessException.conflict("Chỉ phân công khách sạn cho tài khoản Lễ tân");
    var ids = new java.util.LinkedHashSet<>(hotelIds);
    if (staffHotels.existing(ids) != ids.size()) throw BusinessException.invalid("Khách sạn không tồn tại");
    staffHotels.replace(id, ids);
    userRows.audit(admin.id(), "ACCOUNT_HOTELS_ASSIGNED", id);
    return staffHotels.hotels(staffHotels.hotelIds(id));
  }

  static BusinessException missing() {
    return new BusinessException(404, "ACCOUNT_NOT_FOUND", "Không tìm thấy tài khoản");
  }

  public PageResponse<Account> list(PageQuery p, String q, String role, Boolean enabled) {
    users.require("ADMIN");
    if (role != null && !ROLES.contains(role)) throw BusinessException.invalid("Vai trò không hợp lệ");
    return accounts.list(p, CatalogAdminService.text(q), role, enabled);
  }

  @Transactional
  public Account setRole(long id, String role) {
    var admin = users.require("ADMIN");
    if (role == null || !ROLES.contains(role)) throw BusinessException.invalid("Vai trò không hợp lệ");
    var target = guarded(admin.id(), id);
    if (role.equals(target.role())) return target;
    if ("ADMIN".equals(target.role()) && target.enabled() && accounts.otherEnabledAdmins(id) == 0)
      throw BusinessException.conflict("Phải còn ít nhất một quản trị viên đang hoạt động");
    accounts.setRole(id, role);
    userRows.audit(admin.id(), "ACCOUNT_ROLE_" + role, id);
    return accounts.find(id).orElseThrow();
  }

  @Transactional
  public Account setEnabled(long id, boolean enabled) {
    var admin = users.require("ADMIN");
    var target = guarded(admin.id(), id);
    if (target.enabled() == enabled) return target;
    if (!enabled && "ADMIN".equals(target.role()) && accounts.otherEnabledAdmins(id) == 0)
      throw BusinessException.conflict("Phải còn ít nhất một quản trị viên đang hoạt động");
    userRows.enabled(id, enabled);
    userRows.audit(admin.id(), enabled ? "ACCOUNT_UNLOCKED" : "ACCOUNT_LOCKED", id);
    return accounts.find(id).orElseThrow();
  }

  /** Serialises role administration so two admins cannot remove the last admin together. */
  private Account guarded(long admin, long id) {
    if (admin == id) throw BusinessException.conflict("Không tự đổi vai trò hoặc khóa tài khoản của chính mình");
    userRows.lockRoleAdministration();
    userRows.find(id, true);
    return accounts.find(id).orElseThrow();
  }
}
