package com.example.api_booking.service;

import static com.example.api_booking.service.Fixtures.refused;
import static com.example.api_booking.service.Fixtures.user;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.matches;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.example.api_booking.repository.PasswordResetRepository;
import com.example.api_booking.repository.PasswordResetRepository.ResetCode;
import com.example.api_booking.repository.UserRepository;
import com.example.api_booking.repository.UserRepository.UserRow;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

@ExtendWith(MockitoExtension.class)
class PasswordResetServiceTest {
  private static final UserRow OWNER = user(5, "CUSTOMER");

  @Mock UserRepository users;
  @Mock PasswordResetRepository codes;
  @Mock PasswordEncoder encoder;
  @Mock PasswordResetMailer mailer;
  @InjectMocks PasswordResetService service;

  @BeforeEach
  void registeredOwner() {
    TransactionSynchronizationManager.initSynchronization();
    lenient().when(users.findByEmail(OWNER.email())).thenReturn(Optional.of(OWNER));
    lenient().when(users.find(OWNER.id(), true)).thenReturn(OWNER);
    lenient().when(encoder.matches("123456", "code-hash")).thenReturn(true);
    lenient().when(encoder.encode(anyString())).thenReturn("new-hash");
  }

  @AfterEach
  void endTransaction() {
    TransactionSynchronizationManager.clearSynchronization();
  }

  /** A code created some time ago; times are far from the limits, so a slow run cannot flip them. */
  private void code(Duration age, int failedAttempts, boolean used) {
    Instant created = Instant.now().minus(age);
    when(codes.latest(OWNER.id()))
        .thenReturn(
            Optional.of(
                new ResetCode(
                    8, OWNER.id(), "code-hash", created.plus(PasswordResetService.CODE_TTL), failedAttempts,
                    used ? created : null, created)));
  }

  @Test
  void verify_rightCode_isAccepted() {
    code(Duration.ofMinutes(5), 4, false);
    assertThatCode(() -> service.verify(" USER5@example.test ", "123456")).doesNotThrowAnyException();
  }

  @Test
  void verify_wrongCode_isCounted() {
    code(Duration.ofMinutes(5), 0, false);
    refused(400, "INVALID_RESET_CODE", () -> service.verify(OWNER.email(), "999999"));
    verify(codes).failed(8);
  }

  @Test
  void verify_afterFiveWrongAttempts_refusesTheRightCode() {
    code(Duration.ofMinutes(5), PasswordResetService.MAX_FAILED_ATTEMPTS, false);
    refused(400, "INVALID_RESET_CODE", () -> service.verify(OWNER.email(), "123456"));
  }

  @Test
  void verify_expiredCode_isRefused() {
    code(Duration.ofMinutes(11), 0, false);
    refused(400, "INVALID_RESET_CODE", () -> service.verify(OWNER.email(), "123456"));
  }

  @Test
  void verify_usedCode_isRefused() {
    code(Duration.ofMinutes(1), 0, true);
    refused(400, "INVALID_RESET_CODE", () -> service.verify(OWNER.email(), "123456"));
  }

  @Test
  void verify_unknownEmail_givesTheSameError() {
    when(users.findByEmail("la@example.test")).thenReturn(Optional.empty());
    refused(400, "INVALID_RESET_CODE", () -> service.verify("la@example.test", "123456"));
  }

  @Test
  void reset_rightCode_savesThePasswordAndUsesTheCode() {
    code(Duration.ofMinutes(5), 0, false);
    service.reset(OWNER.email(), "123456", "password-2", "password-2");
    verify(users).password(OWNER.id(), "new-hash");
    verify(codes).used(eq(8L), any());
  }

  @Test
  void reset_differentConfirmation_isRefusedBeforeTheCodeIsChecked() {
    refused(400, "INVALID_REQUEST", () -> service.reset(OWNER.email(), "123456", "password-2", "password-3"));
    verifyNoInteractions(codes);
  }

  @Test
  void reset_passwordLongerThanBcryptReads_isRefused() {
    // 25 characters of 3 bytes: 75 bytes, over the 72 bytes BCrypt uses.
    String password = "ế".repeat(25);
    refused(400, "INVALID_REQUEST", () -> service.reset(OWNER.email(), "123456", password, password));
    verify(users, never()).password(anyLong(), any());
  }

  @Test
  void requestReset_mailsTheCodeOnlyAfterCommit() {
    when(codes.latest(OWNER.id())).thenReturn(Optional.empty());
    service.requestReset(OWNER.email());
    verify(codes).create(eq(OWNER.id()), eq("new-hash"), any(), any());
    verifyNoInteractions(mailer);
    TransactionSynchronizationManager.getSynchronizations().forEach(TransactionSynchronization::afterCommit);
    verify(mailer).send(eq(OWNER.email()), matches("\\d{6}"));
  }

  @ParameterizedTest
  @ValueSource(longs = {0, 30})
  void requestReset_againWithinAMinute_createsNoNewCode(long secondsAgo) {
    code(Duration.ofSeconds(secondsAgo), 0, false);
    service.requestReset(OWNER.email());
    verify(codes, never()).create(anyLong(), any(), any(), any());
  }

  @Test
  void requestReset_unknownEmail_saysNothingAndCreatesNothing() {
    when(users.findByEmail("la@example.test")).thenReturn(Optional.empty());
    assertThatCode(() -> service.requestReset("la@example.test")).doesNotThrowAnyException();
    verifyNoInteractions(codes, mailer);
  }
}
