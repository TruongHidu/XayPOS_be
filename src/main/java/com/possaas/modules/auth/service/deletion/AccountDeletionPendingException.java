package com.possaas.modules.auth.service.deletion;

import com.possaas.common.exception.BusinessException;
import com.possaas.modules.auth.entity.AccountDeletionScope;
import java.time.Instant;
import org.springframework.http.HttpStatus;

/** Returned on login only after the caller's password has been verified, so it never reveals unknown accounts. */
public class AccountDeletionPendingException extends BusinessException {
    private final PendingDeletionDetails details;

    public AccountDeletionPendingException(AccountDeletionScope scope, Instant scheduledPurgeAt) {
        super(
            HttpStatus.FORBIDDEN,
            "ACCOUNT_DELETION_PENDING",
            "Account is scheduled for permanent deletion. Cancel the deletion request before the grace period ends to restore access."
        );
        this.details = new PendingDeletionDetails(scope, scheduledPurgeAt);
    }

    @Override
    public Object details() {
        return details;
    }

    public record PendingDeletionDetails(AccountDeletionScope scope, Instant scheduledPurgeAt) {}
}
