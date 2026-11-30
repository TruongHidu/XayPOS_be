package com.possaas.modules.auth.service.deletion;

import com.possaas.modules.auth.entity.AccountDeletionRequest;
import com.possaas.modules.auth.entity.AccountDeletionScope;
import com.possaas.modules.restaurant.entity.Restaurant;
import com.possaas.modules.user.entity.User;
import java.time.Instant;

/**
 * OCP strategy for scope-specific grace-period suspension, restoration, and permanent purge.
 * Callers hold the necessary database locks before invoking these methods.
 */
public interface AccountDeletionScopeHandler {
    boolean supports(AccountDeletionScope scope);

    void suspend(AccountDeletionRequest request, User user, Restaurant restaurant, Instant now);

    void restore(AccountDeletionRequest request, User user, Restaurant restaurant, String roleCode, Instant now);

    void purge(AccountDeletionRequest request, Instant now, String ipAddress);
}
