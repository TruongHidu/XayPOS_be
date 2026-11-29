package com.possaas.modules.auth.service.signup;

import com.possaas.modules.auth.dto.RegisterRestaurantRequest;
import com.possaas.modules.restaurant.service.RestaurantRegistrationService;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/** E-mail verification off: the tenant is created and the owner logged in by the first request. */
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(prefix = "app.auth.email-verification", name = "enabled", havingValue = "false", matchIfMissing = true)
public class DirectSignupFlow implements RestaurantSignupFlow {
    private final RestaurantRegistrationService registrations;

    @Override
    public SignupOutcome start(RegisterRestaurantRequest request, String ipAddress) {
        return new SignupOutcome.Registered(registrations.register(request, ipAddress));
    }
}
