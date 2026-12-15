package com.example.api_booking.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import org.junit.jupiter.api.Test;

class LoginAttemptLimiterTest {
  private static final String EMAIL = "khach@example.test";
  private static final String HOME = "10.0.0.1";

  /** A clock the test moves by hand, so nothing waits for real time. */
  private static final class ManualClock extends Clock {
    private Instant now = Instant.parse("2026-12-16T00:00:00Z");

    void advance(Duration d) {
      now = now.plus(d);
    }

    @Override
    public Instant instant() {
      return now;
    }

    @Override
    public ZoneId getZone() {
      return ZoneOffset.UTC;
    }

    @Override
    public Clock withZone(ZoneId zone) {
      return this;
    }
  }

  private final ManualClock clock = new ManualClock();
  private final LoginAttemptLimiter limiter = new LoginAttemptLimiter(3, Duration.ofMinutes(15), clock);

  private void use(int times) {
    for (int i = 0; i < times; i++) limiter.acquire(EMAIL, HOME);
  }

  @Test
  void acquire_upToTheLimit_isAllowed() {
    use(2);
    assertThat(limiter.acquire(EMAIL, HOME)).isZero();
  }

  @Test
  void acquire_beyondTheLimit_returnsTheRemainingWait() {
    use(3);
    clock.advance(Duration.ofMinutes(5));
    assertThat(limiter.acquire(EMAIL, HOME)).isEqualTo(Duration.ofMinutes(10));
  }

  @Test
  void acquire_whileBlocked_doesNotExtendTheWait() {
    use(3);
    clock.advance(Duration.ofMinutes(14));
    use(10);
    assertThat(limiter.acquire(EMAIL, HOME)).isEqualTo(Duration.ofMinutes(1));
  }

  @Test
  void acquire_whenTheWindowEnds_isAllowedAgain() {
    use(3);
    clock.advance(Duration.ofMinutes(15));
    assertThat(limiter.acquire(EMAIL, HOME)).isZero();
  }

  @Test
  void acquire_otherEmailOrAddress_isCountedSeparately() {
    use(3);
    assertThat(limiter.acquire("khac@example.test", HOME)).isZero();
    assertThat(limiter.acquire(EMAIL, "10.0.0.2")).isZero();
  }

  @Test
  void succeeded_clearsTheCount() {
    use(2);
    limiter.succeeded(EMAIL, HOME);
    use(2);
    assertThat(limiter.acquire(EMAIL, HOME)).isZero();
  }

  @Test
  void constructor_withoutAttemptsOrWindow_isRefused() {
    assertThatThrownBy(() -> new LoginAttemptLimiter(0, Duration.ofMinutes(1), clock))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new LoginAttemptLimiter(5, Duration.ZERO, clock))
        .isInstanceOf(IllegalArgumentException.class);
  }
}
