package com.possaas.modules.auth.service.signup;

import com.possaas.modules.auth.dto.RegisterRestaurantRequest;
import com.possaas.modules.auth.service.PendingRegistrationService;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/** E-mail verification on: the first request only stores the sign-up and mails a 6-digit code. */
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(prefix = "app.auth.email-verification", name = "enabled", havingValue = "true")
public class EmailVerifiedSignupFlow implements RestaurantSignupFlow {
    private final PendingRegistrationService pendingRegistrations;

    @Override
    public SignupOutcome start(RegisterRestaurantRequest request, String ipAddress) {
        return new SignupOutcome.VerificationPending(pendingRegistrations.start(request, ipAddress));
    }
}
