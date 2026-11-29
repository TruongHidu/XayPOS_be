package com.possaas.modules.auth.service.signup;

import com.possaas.modules.auth.dto.RegisterRestaurantRequest;

/**
 * Strategy for {@code POST /api/v1/auth/register-restaurant}, chosen by {@code app.auth.email-verification.enabled}:
 * create the tenant at once, or first confirm the e-mail with a code.
 */
public interface RestaurantSignupFlow {
    SignupOutcome start(RegisterRestaurantRequest request, String ipAddress);
}
