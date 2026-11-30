package com.possaas.modules.auth.application.port;

import com.possaas.modules.auth.entity.AccountDeletionScope;
import java.time.Instant;

/** Sends account-deletion schedule and cancellation notices off the request thread after DB commit. */
public interface AccountDeletionMailer {
    void sendDeletionScheduled(String email, String userName, AccountDeletionScope scope, Instant scheduledPurgeAt);

    void sendDeletionCancelled(String email, String userName, AccountDeletionScope scope);
}
