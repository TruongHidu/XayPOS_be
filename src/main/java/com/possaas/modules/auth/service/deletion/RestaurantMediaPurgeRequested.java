package com.possaas.modules.auth.service.deletion;

import java.util.UUID;

/** Published inside the purge transaction; Cloudinary cleanup runs after DB commit. */
public record RestaurantMediaPurgeRequested(UUID restaurantId) {}
