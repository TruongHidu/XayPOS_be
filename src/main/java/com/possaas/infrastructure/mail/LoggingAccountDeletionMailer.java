package com.possaas.infrastructure.mail;

import com.possaas.modules.auth.application.port.AccountDeletionMailer;
import com.possaas.modules.auth.entity.AccountDeletionScope;
import java.time.Instant;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

/** Local development without SMTP: logs only non-PII schedule metadata. Never active in prod. */
@Slf4j
@Component
@Profile("!prod")
@ConditionalOnProperty(prefix = "app.mail", name = "enabled", havingValue = "false", matchIfMissing = true)
public class LoggingAccountDeletionMailer implements AccountDeletionMailer {
    @Override
    public void sendDeletionScheduled(String email, String userName, AccountDeletionScope scope, Instant scheduledPurgeAt) {
        log.info("[DEV, mail disabled] Account deletion scheduled (scope={}, purgeAt={})", scope, scheduledPurgeAt);
    }

    @Override
    public void sendDeletionCancelled(String email, String userName, AccountDeletionScope scope) {
        log.info("[DEV, mail disabled] Account deletion cancelled (scope={})", scope);
    }
}
