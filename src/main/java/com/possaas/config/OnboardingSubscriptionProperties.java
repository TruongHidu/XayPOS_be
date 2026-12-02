package com.possaas.config;

import lombok.Getter;
import lombok.Setter;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * Automatic trial subscription granted to newly registered restaurants so owners can use the app immediately.
 */
@Getter
@Setter
@Component
@ConfigurationProperties(prefix = "app.onboarding-subscription")
public class OnboardingSubscriptionProperties implements InitializingBean {
    /** true: newly registered restaurants receive an active trial subscription at sign-up. */
    private boolean enabled = true;
    /** Code of the package plan used for onboarding trials (e.g. TRIAL). */
    private String packageCode = "TRIAL";
    /** Trial duration in whole days from activation. */
    private int durationDays = 35;

    @Override
    public void afterPropertiesSet() {
        if (!enabled) {
            return;
        }
        if (packageCode == null || packageCode.isBlank()) {
            throw new IllegalStateException("app.onboarding-subscription.package-code must not be blank when enabled");
        }
        if (durationDays < 1) {
            throw new IllegalStateException("app.onboarding-subscription.duration-days must be at least 1 when enabled");
        }
    }
}
