package com.possaas.modules.auth.service.deletion;

import com.possaas.modules.auth.entity.AccountDeletionScope;
import java.time.Instant;

/** Published inside the account-deletion transaction; dispatched only after commit. */
public sealed interface AccountDeletionMailRequested {
    record Scheduled(
        String email,
        String userName,
        AccountDeletionScope scope,
        Instant scheduledPurgeAt
    ) implements AccountDeletionMailRequested {}

    record Cancelled(
        String email,
        String userName,
        AccountDeletionScope scope
    ) implements AccountDeletionMailRequested {}
}
