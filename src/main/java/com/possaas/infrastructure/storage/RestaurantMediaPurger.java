package com.possaas.infrastructure.storage;

import java.util.UUID;

/** Segregated media-deletion port so upload-only callers never depend on destructive storage operations. */
public interface RestaurantMediaPurger {
    /** Best-effort cleanup of uploaded restaurant menu images; implementations must never throw to callers. */
    void purgeRestaurantMenuImages(UUID restaurantId);
}
