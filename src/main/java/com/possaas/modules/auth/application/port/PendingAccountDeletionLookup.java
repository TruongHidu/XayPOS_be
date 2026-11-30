package com.possaas.modules.auth.application.port;

import com.possaas.modules.auth.entity.AccountDeletionScope;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

/** Checks whether a user currently has an unexpired pending account-deletion request. */
public interface PendingAccountDeletionLookup {
    Optional<PendingDeletionSummary> findActivePendingForUser(UUID userId, Instant now);

    record PendingDeletionSummary(AccountDeletionScope scope, Instant scheduledPurgeAt) {}
}
