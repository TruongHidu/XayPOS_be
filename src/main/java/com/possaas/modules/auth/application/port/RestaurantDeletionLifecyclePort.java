package com.possaas.modules.auth.application.port;

import java.time.Instant;
import java.util.UUID;

/** Cross-module side effects when a tenant enters grace period or is permanently purged. */
public interface RestaurantDeletionLifecyclePort {
    void onRestaurantDeletionSuspended(UUID restaurantId, Instant now);

    void onRestaurantDeletionPurged(
        UUID restaurantId,
        UUID actorUserId,
        String previousPublicOrderToken,
        Instant now,
        String ip
    );
}
