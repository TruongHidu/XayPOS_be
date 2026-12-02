package com.possaas.modules.restaurant.application.port;

import java.util.UUID;

/**
 * Provisions the configured onboarding subscription (e.g. free trial) for a newly registered restaurant.
 * Must run inside the caller's transaction so tenant creation and subscription activation commit atomically.
 */
public interface OnboardingSubscriptionProvisioner {
    void provisionForNewRestaurant(UUID restaurantId, UUID ownerUserId, String ipAddress);
}
