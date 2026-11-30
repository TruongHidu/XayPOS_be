package com.possaas.modules.auth.application.port;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

/** Reads tenant impact metrics shown on the account-deletion preview without coupling auth to other repositories. */
public interface AccountDeletionImpactReader {
    AccountDeletionImpact read(UUID restaurantId, Instant now);

    /** Returns the active subscription's maxStaff cap when one exists, or empty when unlimited / unsubscribed. */
    Optional<Long> findActiveMaxStaffLimit(UUID restaurantId);

    record AccountDeletionImpact(
        long activeStaffCount,
        boolean hasActiveSubscription,
        Instant subscriptionEndAt,
        long pendingPurchaseCount,
        long openTableSessionCount
    ) {}
}
