package com.possaas.modules.auth.service.signup;

import com.possaas.modules.auth.dto.AuthResponse;
import com.possaas.modules.auth.dto.RegistrationPendingResponse;

/** What the first sign-up request led to: an account (HTTP 201) or a code to confirm (HTTP 202). */
public sealed interface SignupOutcome {
    record Registered(AuthResponse auth) implements SignupOutcome {}

    record VerificationPending(RegistrationPendingResponse pending) implements SignupOutcome {}
}
