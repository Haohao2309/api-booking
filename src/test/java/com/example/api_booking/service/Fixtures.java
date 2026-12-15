package com.example.api_booking.service;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.example.api_booking.common.exception.BusinessException;
import com.example.api_booking.repository.UserRepository.UserRow;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;

/** Records and checks shared by the service unit tests. */
final class Fixtures {
  private Fixtures() {}

  static UserRow user(long id, String role) {
    return new UserRow(id, "user" + id + "@example.test", "Người " + id, "hash", true, 0, role, null);
  }

  static void refused(int status, String code, ThrowingCallable call) {
    assertThatThrownBy(call)
        .isInstanceOfSatisfying(
            BusinessException.class,
            e -> {
              org.assertj.core.api.Assertions.assertThat(e.status).isEqualTo(status);
              org.assertj.core.api.Assertions.assertThat(e.code).isEqualTo(code);
            });
  }
}
