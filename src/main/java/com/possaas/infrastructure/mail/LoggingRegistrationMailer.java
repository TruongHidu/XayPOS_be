package com.possaas.infrastructure.mail;

import com.possaas.modules.auth.application.port.RegistrationMailer;
import java.time.Duration;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

/**
 * Local development without SMTP: writes the code to the log. Never active in the prod profile, so production
 * with mail disabled fails to start instead of printing codes.
 */
@Slf4j
@Component
@Profile("!prod")
@ConditionalOnProperty(prefix = "app.mail", name = "enabled", havingValue = "false", matchIfMissing = true)
public class LoggingRegistrationMailer implements RegistrationMailer {
    @Override
    public void sendVerificationCode(String email, String ownerName, String code, Duration validFor) {
        log.warn("[DEV, mail disabled] Sign-up code for {}: {} (valid {} min)", email, code, validFor.toMinutes());
    }

    @Override
    public void sendAlreadyRegistered(String email) {
        log.warn("[DEV, mail disabled] {} already has an account: the owner would be told by mail", email);
    }
}
