package com.possaas.modules.auth.service;

import com.possaas.modules.auth.application.port.RegistrationMailer;
import java.util.concurrent.RejectedExecutionException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.task.TaskExecutor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

/**
 * Sends sign-up mails only after the sign-up is committed (no code for a rolled-back row) and off the request
 * thread. A failed send is logged and never fails the request: the user can ask for the code again.
 */
@Slf4j
@Component
@ConditionalOnProperty(prefix = "app.auth.email-verification", name = "enabled", havingValue = "true")
public class RegistrationMailDispatcher {
    private final RegistrationMailer mailer;
    private final TaskExecutor executor;

    public RegistrationMailDispatcher(RegistrationMailer mailer, @Qualifier("mailDispatchExecutor") TaskExecutor executor) {
        this.mailer = mailer;
        this.executor = executor;
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = false)
    public void dispatch(RegistrationMailRequested request) {
        try {
            executor.execute(() -> send(request));
        } catch (RejectedExecutionException full) {
            log.error("Sign-up mail dropped: mail queue is full");
        }
    }

    private void send(RegistrationMailRequested request) {
        try {
            switch (request) {
                case RegistrationMailRequested.VerificationCode code ->
                    mailer.sendVerificationCode(code.email(), code.ownerName(), code.code(), code.validFor());
                case RegistrationMailRequested.AlreadyRegistered notice -> mailer.sendAlreadyRegistered(notice.email());
            }
        } catch (RuntimeException failure) {
            log.error("Sign-up mail could not be sent: {}", failure.getMessage());
        }
    }
}
