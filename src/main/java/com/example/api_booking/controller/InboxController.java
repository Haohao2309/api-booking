package com.example.api_booking.controller;

import com.example.api_booking.common.api.ApiResponse;
import com.example.api_booking.common.api.PageQuery;
import com.example.api_booking.common.exception.BusinessException;
import com.example.api_booking.repository.InboxRepository;
import com.example.api_booking.service.UserService;
import java.util.Map;
import org.springframework.web.bind.annotation.*;

/** CUSTOMER: notifications about their own bookings (the same messages that are emailed). */
@RestController
@RequestMapping("/api/v1/notifications")
public class InboxController {
  private final InboxRepository inbox;
  private final UserService users;

  public InboxController(InboxRepository inbox, UserService users) {
    this.inbox = inbox;
    this.users = users;
  }

  @GetMapping("/me")
  public Object mine(
      @RequestParam(defaultValue = "0") int page,
      @RequestParam(defaultValue = "20") int size,
      @RequestParam(defaultValue = "false") boolean unread) {
    var me = users.require("CUSTOMER");
    return ApiResponse.ok(inbox.list(PageQuery.of(page, size, "id,desc", "id"), me.id(), unread));
  }

  @GetMapping("/me/unread-count")
  public Object unread() {
    return ApiResponse.ok(Map.of("count", inbox.unread(users.require("CUSTOMER").id())));
  }

  @PostMapping("/{id}/read")
  public Object read(@PathVariable long id) {
    if (!inbox.markRead(id, users.require("CUSTOMER").id()))
      throw new BusinessException(404, "NOTIFICATION_NOT_FOUND", "Không tìm thấy thông báo");
    return ApiResponse.success("Đã đánh dấu đã đọc", null, 200);
  }

  @PostMapping("/me/read-all")
  public Object readAll() {
    return ApiResponse.success("Đã đánh dấu tất cả đã đọc", Map.of("updated", inbox.markAllRead(users.require("CUSTOMER").id())), 200);
  }
}
