package com.possaas.modules.auth.dto;

import java.time.Instant;
import java.util.UUID;

/**
 * Answer to a sign-up that must be confirmed with the code sent by e-mail. Identical whether or not the e-mail
 * already has an account, so it never reveals which addresses are registered.
 */
public record RegistrationPendingResponse(
    UUID registrationId,
    Instant codeExpiresAt,
    Instant resendAvailableAt
) {}
