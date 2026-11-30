package com.possaas.config;

import jakarta.annotation.PostConstruct;
import java.time.Duration;
import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/** Grace-period settings for self-service account deletion. */
@Getter
@Setter
@Component
@ConfigurationProperties(prefix = "app.auth.account-deletion")
public class AccountDeletionProperties {
    private Duration gracePeriod = Duration.ofDays(30);

    @PostConstruct
    void validate() {
        if (gracePeriod == null || gracePeriod.isZero() || gracePeriod.isNegative()) {
            throw new IllegalStateException("app.auth.account-deletion.grace-period must be positive");
        }
    }
}
