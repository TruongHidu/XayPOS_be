package com.possaas.infrastructure.storage;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;
import java.util.UUID;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

/**
 * Deletes uploaded menu images for a purged restaurant via Cloudinary's Admin API.
 * Best-effort by design: unconfigured storage or upstream failures are logged and never break DB purge.
 */
@Slf4j
@Component
public class CloudinaryRestaurantMediaPurger implements RestaurantMediaPurger {
    private static final String DELETE_BY_PREFIX_URL =
        "https://api.cloudinary.com/v1_1/{cloud}/resources/image/upload?prefix={prefix}";

    private final CloudinaryProperties properties;
    private final RestClient client;

    @Autowired
    public CloudinaryRestaurantMediaPurger(CloudinaryProperties properties) {
        this(properties, RestClient.builder().requestFactory(timeouts()));
    }

    CloudinaryRestaurantMediaPurger(CloudinaryProperties properties, RestClient.Builder builder) {
        this.properties = properties;
        this.client = builder.build();
    }

    private static SimpleClientHttpRequestFactory timeouts() {
        var factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Duration.ofSeconds(5));
        factory.setReadTimeout(Duration.ofSeconds(30));
        return factory;
    }

    @Override
    public void purgeRestaurantMenuImages(UUID restaurantId) {
        if (!properties.isConfigured()) {
            log.debug("Skipping Cloudinary menu media purge for restaurant {}: storage is not configured", restaurantId);
            return;
        }
        String prefix = properties.getFolder() + "/" + restaurantId + "/menu";
        String credentials = Base64.getEncoder().encodeToString(
            (properties.getApiKey() + ":" + properties.getApiSecret()).getBytes(StandardCharsets.UTF_8)
        );
        try {
            client.delete()
                .uri(DELETE_BY_PREFIX_URL, properties.getCloudName(), prefix)
                .header(HttpHeaders.AUTHORIZATION, "Basic " + credentials)
                .retrieve()
                .toBodilessEntity();
            log.info("Purged Cloudinary menu images for restaurant {}", restaurantId);
        } catch (RestClientException ex) {
            log.warn("Failed to purge Cloudinary menu images for restaurant {}: {}", restaurantId, ex.getMessage());
        }
    }
}
