package com.possaas.modules.auth.dto;

/**
 * Normalized restaurant and owner details from the registration form, without the e-mail and password.
 * Kept as JSON while a sign-up waits for e-mail verification, then turned into the tenant.
 */
public record SignupProfile(
    String restaurantCode,
    String restaurantName,
    String legalName,
    String phone,
    String address,
    String timezone,
    String currencyCode,
    String ownerName,
    String ownerPhone
) {}
