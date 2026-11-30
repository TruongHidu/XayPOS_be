package com.possaas.modules.auth.service.deletion;

import com.possaas.modules.auth.application.port.AccountDeletionMailer;
import java.util.concurrent.RejectedExecutionException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.task.TaskExecutor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

/** Dispatches account-deletion notifications after DB commit and off the request thread. */
@Slf4j
@Component
public class AccountDeletionMailDispatcher {
    private final AccountDeletionMailer mailer;
    private final TaskExecutor executor;

    public AccountDeletionMailDispatcher(
        AccountDeletionMailer mailer,
        @Qualifier("mailDispatchExecutor") TaskExecutor executor
    ) {
        this.mailer = mailer;
        this.executor = executor;
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = false)
    public void dispatch(AccountDeletionMailRequested event) {
        try {
            executor.execute(() -> send(event));
        } catch (RejectedExecutionException full) {
            log.error("Account-deletion mail dropped: mail queue is full");
        }
    }

    private void send(AccountDeletionMailRequested event) {
        try {
            switch (event) {
                case AccountDeletionMailRequested.Scheduled scheduled ->
                    mailer.sendDeletionScheduled(
                        scheduled.email(),
                        scheduled.userName(),
                        scheduled.scope(),
                        scheduled.scheduledPurgeAt()
                    );
                case AccountDeletionMailRequested.Cancelled cancelled ->
                    mailer.sendDeletionCancelled(cancelled.email(), cancelled.userName(), cancelled.scope());
            }
        } catch (RuntimeException failure) {
            log.error("Account-deletion mail could not be sent: {}", failure.getMessage());
        }
    }
}
