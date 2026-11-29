package com.possaas.modules.auth.service;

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
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Sign-up confirmed by a 6-digit code sent by e-mail: start stores the form, verify creates the tenant, resend
 * issues a fresh code. Every answer is the same whether or not the e-mail already has an account; for such an
 * address no code is ever issued and its owner is told by mail instead.
 */
@Service
@RequiredArgsConstructor
public class PendingRegistrationService {
    /** Completed sign-ups are kept a day for support, then purged. */
    static final Duration COMPLETED_RETENTION = Duration.ofDays(1);

    private final PendingRegistrationRepository repository;
    private final RestaurantRegistrationService registrations;
    private final UserRepository users;
    private final PasswordEncoder passwordEncoder;
    private final VerificationCodes codes;
    private final EmailVerificationProperties settings;
    private final ApplicationEventPublisher events;
    private final Clock clock;

    @Transactional
    public RegistrationPendingResponse start(RegisterRestaurantRequest request, String ipAddress) {
        SignupProfile profile = registrations.prepare(request);
        String email = RestaurantRegistrationService.normalizeEmail(request.ownerEmail());
        Instant now = clock.instant();

        PendingRegistration registration = new PendingRegistration();
        registration.setEmail(email);
        registration.setProfile(profile);
        // Hashed for every sign-up, known e-mail or not, so both cost the same time.
        registration.setPasswordHash(passwordEncoder.encode(request.password()));
        registration.setCreatedAt(now);
        registration.setExpiresAt(now.plus(settings.getRegistrationTtl()));
        registration.setIpAddress(ipAddress);
        registration.setSendCount(1);
        registration.setLastSentAt(now);
        registration.setCodeExpiresAt(now.plus(settings.getCodeTtl()));
        repository.saveAndFlush(registration);

        issueCode(registration);
        return pendingResponse(registration);
    }

    /** Confirms the code and creates the tenant; a wrong code is counted even though the request fails. */
    @Transactional(noRollbackFor = RegistrationCodeRejectedException.class)
    public AuthResponse verify(UUID registrationId, String code, String ipAddress) {
        Instant now = clock.instant();
        PendingRegistration registration = openRegistration(registrationId, now);
        if (registration.getFailedAttempts() >= settings.getMaxAttempts()) throw RegistrationCodeRejectedException.locked();
        if (!now.isBefore(registration.getCodeExpiresAt())) throw RegistrationCodeRejectedException.expired();
        if (!codes.matches(registration.getId(), code, registration.getCodeHash())) {
            registration.setFailedAttempts(registration.getFailedAttempts() + 1);
            throw RegistrationCodeRejectedException.invalid();
        }

        AuthResponse response = registrations.registerVerified(registration.getEmail(), registration.getProfile(),
            registration.getPasswordHash(), ipAddress);
        registration.setCompletedAt(now);
        return response;
    }

    /** Sends a new code; the previous one stops working and the wrong-attempt counter starts over. */
    @Transactional
    public RegistrationPendingResponse resend(UUID registrationId) {
        Instant now = clock.instant();
        PendingRegistration registration = openRegistration(registrationId, now);
        if (registration.getSendCount() >= settings.getMaxSends()) {
            throw new BusinessException(HttpStatus.TOO_MANY_REQUESTS, "REGISTRATION_RESEND_LIMIT",
                "Too many codes were sent for this sign-up. Please register again.");
        }
        Instant allowedAt = registration.getLastSentAt().plus(settings.getResendCooldown());
        if (now.isBefore(allowedAt)) {
            throw new RateLimitExceededException("REGISTRATION_RESEND_TOO_SOON",
                "Please wait before requesting another code.", Duration.between(now, allowedAt));
        }

        registration.setSendCount(registration.getSendCount() + 1);
        registration.setLastSentAt(now);
        registration.setCodeExpiresAt(now.plus(settings.getCodeTtl()));
        registration.setFailedAttempts(0);
        issueCode(registration);
        return pendingResponse(registration);
    }

    /** Removes sign-ups past their window and completed ones older than a day. */
    @Transactional
    public int purgeStale() {
        Instant now = clock.instant();
        return repository.deleteStale(now, now.minus(COMPLETED_RETENTION));
    }

    /**
     * Issues a code, or for an address that already has an account (checked again on every send) clears the code
     * so none can match, and tells the account owner instead.
     */
    private void issueCode(PendingRegistration registration) {
        if (users.existsByEmail(registration.getEmail())) {
            registration.setCodeHash(null);
            events.publishEvent(new RegistrationMailRequested.AlreadyRegistered(registration.getEmail()));
            return;
        }
        String code = codes.generate();
        registration.setCodeHash(codes.hash(registration.getId(), code));
        events.publishEvent(new RegistrationMailRequested.VerificationCode(registration.getEmail(),
            registration.getProfile().ownerName(), code, settings.getCodeTtl()));
    }

    private PendingRegistration openRegistration(UUID registrationId, Instant now) {
        return repository.findForUpdate(registrationId)
            .filter(registration -> registration.isOpenAt(now))
            .orElseThrow(() -> new BusinessException(HttpStatus.NOT_FOUND, "REGISTRATION_NOT_FOUND",
                "This sign-up has expired or does not exist. Please register again."));
    }

    private RegistrationPendingResponse pendingResponse(PendingRegistration registration) {
        return new RegistrationPendingResponse(registration.getId(), registration.getCodeExpiresAt(),
            registration.getLastSentAt().plus(settings.getResendCooldown()));
    }
}
