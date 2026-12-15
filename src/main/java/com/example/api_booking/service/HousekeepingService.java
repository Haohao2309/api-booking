package com.example.api_booking.service;

import com.example.api_booking.common.api.PageQuery;
import com.example.api_booking.common.api.PageResponse;
import com.example.api_booking.common.exception.BusinessException;
import com.example.api_booking.repository.RoomOpsRepository;
import com.example.api_booking.repository.RoomOpsRepository.BoardRoom;
import com.example.api_booking.repository.UserRepository;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Set;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Buồng phòng: the desk sees every room of its hotels with today's occupancy and marks rooms
 * clean or dirty. Check-out makes a room DIRTY; check-in needs the guest's rooms CLEAN. The
 * housekeeping state never changes what is sold (that is the admin's lock).
 */
@Service
public class HousekeepingService {
  static final Set<String> STATUSES = Set.of("CLEAN", "DIRTY", "CLEANING");

  private final RoomOpsRepository rooms;
  private final StaffAccess access;
  private final UserRepository userRows;

  public HousekeepingService(RoomOpsRepository rooms, StaffAccess access, UserRepository userRows) {
    this.rooms = rooms;
    this.access = access;
    this.userRows = userRows;
  }

  public PageResponse<BoardRoom> board(PageQuery p, Long hotel, String status, String q) {
    var scope = access.require();
    if (status != null && !STATUSES.contains(status)) throw BusinessException.invalid("Trạng thái buồng phòng không hợp lệ");
    String text = q == null || q.isBlank() ? null : q.strip();
    if (text != null && text.length() > 50) throw BusinessException.invalid("Từ khóa quá dài");
    return rooms.board(p, scope.hotels(), hotel, status, text, LocalDate.now(ZoneId.of("Asia/Ho_Chi_Minh")));
  }

  @Transactional
  public void update(long room, String status, String note) {
    var scope = access.require();
    if (status == null || !STATUSES.contains(status)) throw BusinessException.invalid("Trạng thái buồng phòng không hợp lệ");
    var hotel = rooms.hotelOfRoom(room).orElseThrow(HousekeepingService::missing);
    access.check(scope, hotel, HousekeepingService::missing);
    rooms.lockRooms(room);
    rooms.setHousekeeping(room, status, note == null || note.isBlank() ? null : note.strip());
    userRows.audit(scope.user().id(), "ROOM_" + status, room);
  }

  static BusinessException missing() {
    return new BusinessException(404, "ROOM_NOT_FOUND", "Không tìm thấy phòng");
  }
}
