package com.possaas.modules.auth.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.possaas.common.exception.BusinessException;
import com.possaas.common.ratelimit.RateLimitExceededException;
import com.possaas.config.EmailVerificationProperties;
import com.possaas.modules.auth.dto.AuthResponse;
import com.possaas.modules.auth.dto.RegisterRestaurantRequest;
import com.possaas.modules.auth.dto.RegistrationPendingResponse;
import com.possaas.modules.auth.dto.SignupProfile;
import com.possaas.modules.auth.entity.PendingRegistration;
import com.possaas.modules.auth.repository.PendingRegistrationRepository;
import com.possaas.modules.restaurant.service.RestaurantRegistrationService;
import com.possaas.modules.user.repository.UserRepository;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.security.crypto.password.PasswordEncoder;

class PendingRegistrationServiceTest {
    private static final String EMAIL = "owner@example.com";
    private static final SignupProfile PROFILE = new SignupProfile("QUAN_1", "Quán 1", null, null, null,
        "Asia/Ho_Chi_Minh", "VND", "Chủ Quán", null);

    private final MutableClock clock = new MutableClock();
    private final PendingRegistrationRepository repository = mock(PendingRegistrationRepository.class);
    private final RestaurantRegistrationService registrations = mock(RestaurantRegistrationService.class);
    private final UserRepository users = mock(UserRepository.class);
    private final PasswordEncoder passwordEncoder = mock(PasswordEncoder.class);
    private final ApplicationEventPublisher events = mock(ApplicationEventPublisher.class);
    private final EmailVerificationProperties settings = new EmailVerificationProperties();
    private final List<Object> published = new ArrayList<>();
    private PendingRegistration stored;
    private PendingRegistrationService service;

    @BeforeEach
    void setup() {
        service = new PendingRegistrationService(repository, registrations, users, passwordEncoder,
            new VerificationCodes(), settings, events, clock);
        when(registrations.prepare(any())).thenReturn(PROFILE);
        when(passwordEncoder.encode(anyString())).thenReturn("bcrypt-hash");
        when(repository.saveAndFlush(any())).thenAnswer(call -> {
            stored = call.getArgument(0);
            stored.setId(UUID.randomUUID());
            return stored;
        });
        when(repository.findForUpdate(any())).thenAnswer(call ->
            Optional.ofNullable(stored).filter(registration -> registration.getId().equals(call.getArgument(0))));
        org.mockito.Mockito.doAnswer(call -> published.add(call.getArgument(0))).when(events).publishEvent(any(Object.class));
    }

    @Test
    void aNewEmailGetsACodeThatOnlyItsHashIsStoredFor() {
        RegistrationPendingResponse response = service.start(request(), "203.0.113.7");

        String code = lastCode();
        assertThat(code).matches("\\d{6}");
        assertThat(stored.getCodeHash()).isNotNull().doesNotContain(code);
        assertThat(stored.getPasswordHash()).isEqualTo("bcrypt-hash");
        assertThat(stored.getEmail()).isEqualTo(EMAIL);
        assertThat(response.registrationId()).isEqualTo(stored.getId());
        assertThat(response.codeExpiresAt()).isEqualTo(clock.instant().plus(Duration.ofMinutes(10)));
        assertThat(response.resendAvailableAt()).isEqualTo(clock.instant().plus(Duration.ofSeconds(60)));
    }

    @Test
    void anEmailThatHasAnAccountGetsTheSameAnswerButNoUsableCode() {
        when(users.existsByEmail(EMAIL)).thenReturn(true);

        RegistrationPendingResponse response = service.start(request(), "203.0.113.7");

        assertThat(response.registrationId()).isNotNull();
        assertThat(stored.getCodeHash()).isNull();
        assertThat(published).containsExactly(new RegistrationMailRequested.AlreadyRegistered(EMAIL));
        verify(passwordEncoder).encode("StrongPassword123!");
        assertRejected(() -> service.verify(stored.getId(), "123456", "ip"), "REGISTRATION_CODE_INVALID");
    }

    @Test
    void theRightCodeCreatesTheTenantOnce() {
        service.start(request(), "203.0.113.7");
        AuthResponse issued = mock(AuthResponse.class);
        when(registrations.registerVerified(EMAIL, PROFILE, "bcrypt-hash", "198.51.100.1")).thenReturn(issued);

        assertThat(service.verify(stored.getId(), lastCode(), "198.51.100.1")).isSameAs(issued);

        assertThat(stored.getCompletedAt()).isEqualTo(clock.instant());
        assertThat(stored.isOpenAt(clock.instant())).isFalse();
        assertRejected(() -> service.verify(stored.getId(), lastCode(), "ip"), "REGISTRATION_NOT_FOUND");
    }

    @Test
    void wrongCodesAreCountedThenTheCodeIsLockedEvenForTheRightOne() {
        service.start(request(), "ip");
        String right = lastCode();
        String wrong = right.equals("000000") ? "111111" : "000000";

        for (int i = 0; i < 5; i++) assertRejected(() -> service.verify(stored.getId(), wrong, "ip"), "REGISTRATION_CODE_INVALID");

        assertThat(stored.getFailedAttempts()).isEqualTo(5);
        assertRejected(() -> service.verify(stored.getId(), right, "ip"), "REGISTRATION_CODE_LOCKED");
        verify(registrations, never()).registerVerified(any(), any(), any(), any());
    }

    @Test
    void anOldCodeExpires() {
        service.start(request(), "ip");
        String code = lastCode();

        clock.advance(Duration.ofMinutes(10));

        assertRejected(() -> service.verify(stored.getId(), code, "ip"), "REGISTRATION_CODE_EXPIRED");
    }

    @Test
    void theWholeSignUpExpiresAfterItsWindow() {
        service.start(request(), "ip");

        clock.advance(Duration.ofHours(24));

        assertRejected(() -> service.verify(stored.getId(), lastCode(), "ip"), "REGISTRATION_NOT_FOUND");
        assertRejected(() -> service.resend(stored.getId()), "REGISTRATION_NOT_FOUND");
    }

    @Test
    void resendWaitsForTheCooldownThenReplacesTheCodeAndResetsAttempts() {
        service.start(request(), "ip");
        String first = lastCode();
        String wrong = first.equals("000000") ? "111111" : "000000";
        assertRejected(() -> service.verify(stored.getId(), wrong, "ip"), "REGISTRATION_CODE_INVALID");

        clock.advance(Duration.ofSeconds(20));
        assertThatThrownBy(() -> service.resend(stored.getId()))
            .isInstanceOfSatisfying(RateLimitExceededException.class, tooSoon -> {
                assertThat(tooSoon.getCode()).isEqualTo("REGISTRATION_RESEND_TOO_SOON");
                assertThat(tooSoon.retryAfterSeconds()).isEqualTo(40);
            });

        clock.advance(Duration.ofSeconds(40));
        RegistrationPendingResponse response = service.resend(stored.getId());

        String second = lastCode();
        assertThat(stored.getFailedAttempts()).isZero();
        assertThat(stored.getSendCount()).isEqualTo(2);
        assertThat(response.codeExpiresAt()).isEqualTo(clock.instant().plus(Duration.ofMinutes(10)));
        if (!first.equals(second)) {
            assertRejected(() -> service.verify(stored.getId(), first, "ip"), "REGISTRATION_CODE_INVALID");
        }
    }

    @Test
    void resendStopsAfterTheMaximumNumberOfMails() {
        service.start(request(), "ip");
        for (int sent = 1; sent < 5; sent++) {
            clock.advance(Duration.ofMinutes(1));
            service.resend(stored.getId());
        }
        clock.advance(Duration.ofMinutes(1));

        assertRejected(() -> service.resend(stored.getId()), "REGISTRATION_RESEND_LIMIT");
    }

    @Test
    void anEmailRegisteredMeanwhileGetsANoticeInsteadOfANewCode() {
        service.start(request(), "ip");
        when(users.existsByEmail(EMAIL)).thenReturn(true);
        clock.advance(Duration.ofMinutes(1));

        service.resend(stored.getId());

        assertThat(stored.getCodeHash()).isNull();
        assertThat(published.getLast()).isEqualTo(new RegistrationMailRequested.AlreadyRegistered(EMAIL));
    }

    @Test
    void purgeRemovesExpiredAndDayOldCompletedSignUps() {
        service.purgeStale();

        verify(repository).deleteStale(clock.instant(), clock.instant().minus(Duration.ofDays(1)));
    }

    private String lastCode() {
        for (int i = published.size() - 1; i >= 0; i--) {
            if (published.get(i) instanceof RegistrationMailRequested.VerificationCode code) return code.code();
        }
        throw new AssertionError("No code was issued");
    }

    private static void assertRejected(org.assertj.core.api.ThrowableAssert.ThrowingCallable call, String code) {
        assertThatThrownBy(call).isInstanceOfSatisfying(BusinessException.class,
            rejected -> assertThat(rejected.getCode()).isEqualTo(code));
    }

    private static RegisterRestaurantRequest request() {
        return new RegisterRestaurantRequest("quan_1", "Quán 1", null, null, null, "Asia/Ho_Chi_Minh", "VND",
            "Chủ Quán", " Owner@Example.com ", null, "StrongPassword123!");
    }

    private static final class MutableClock extends Clock {
        private Instant now = Instant.parse("2026-11-28T00:00:00Z");

        void advance(Duration duration) {
            now = now.plus(duration);
        }

        @Override public ZoneId getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(ZoneId zone) { return this; }
        @Override public Instant instant() { return now; }
    }
}
