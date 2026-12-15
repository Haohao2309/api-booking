package com.example.api_booking.service;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Slows down password guessing: after {@code maxAttempts} failed logins for one email from one
 * address, further logins wait until the window ends, even with the right password. A successful
 * login clears the count. Counting per email and address keeps a stranger from locking the owner
 * out. Counts live in memory: they reset on restart and each server instance counts its own.
 */
@Component
public class LoginAttemptLimiter {
  /** Oldest entries go first beyond this, so made-up emails cannot fill the memory. */
  private static final int MAX_ENTRIES = 50_000;

  private record Key(String email, String address) {}

  private record Attempts(int count, Instant until) {}

  private final int maxAttempts;
  private final Duration window;
  private final Clock clock;
  private final Map<Key, Attempts> attempts =
      new LinkedHashMap<>() {
        @Override
        protected boolean removeEldestEntry(Map.Entry<Key, Attempts> eldest) {
          return size() > MAX_ENTRIES;
        }
      };

  @Autowired
  public LoginAttemptLimiter(
      @Value("${app.login.max-attempts:5}") int maxAttempts,
      @Value("${app.login.window-minutes:15}") long windowMinutes) {
    this(maxAttempts, Duration.ofMinutes(windowMinutes), Clock.systemUTC());
  }

  LoginAttemptLimiter(int maxAttempts, Duration window, Clock clock) {
    if (maxAttempts < 1 || window.isZero() || window.isNegative())
      throw new IllegalArgumentException("Login limit needs at least 1 attempt and a positive window");
    this.maxAttempts = maxAttempts;
    this.window = window;
    this.clock = clock;
  }

  /**
   * Counts one login before the password is checked, so parallel guesses are counted too. Returns
   * zero when the login may go on, otherwise how long to wait.
   */
  public synchronized Duration acquire(String email, String address) {
    var key = new Key(email, address);
    Instant now = clock.instant();
    var current = attempts.get(key);
    if (current == null || !now.isBefore(current.until())) {
      attempts.remove(key);
      attempts.put(key, new Attempts(1, now.plus(window)));
      return Duration.ZERO;
    }
    if (current.count() >= maxAttempts) return Duration.between(now, current.until());
    attempts.put(key, new Attempts(current.count() + 1, current.until()));
    return Duration.ZERO;
  }

  public synchronized void succeeded(String email, String address) {
    attempts.remove(new Key(email, address));
  }
}
