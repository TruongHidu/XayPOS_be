package com.possaas.config;

import java.time.Duration;
import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/** E-mail verification of restaurant sign-ups with a 6-digit code (docs/auth-email-verification.md). */
@Getter
@Setter
@Component
@ConfigurationProperties(prefix = "app.auth.email-verification")
public class EmailVerificationProperties {
    /** false: sign-up creates the tenant and logs in at once (dev, tests). The prod profile turns it on. */
    private boolean enabled = false;
    private Duration codeTtl = Duration.ofMinutes(10);
    /** How long a sign-up can wait for its code, resends included. */
    private Duration registrationTtl = Duration.ofHours(24);
    /** Wrong codes accepted before the current code is locked and a new one must be sent. */
    private int maxAttempts = 5;
    private Duration resendCooldown = Duration.ofSeconds(60);
    /** E-mails one sign-up may trigger, the first one included. */
    private int maxSends = 5;
}
