package com.possaas.modules.restaurant.service;

import com.possaas.common.exception.BusinessException;
import com.possaas.common.exception.ConflictException;
import com.possaas.common.exception.ResourceNotFoundException;
import com.possaas.common.security.PublicLinkTokenGenerator;
import com.possaas.modules.audit.service.AuditService;
import com.possaas.modules.auth.dto.AuthResponse;
import com.possaas.modules.auth.dto.RegisterRestaurantRequest;
import com.possaas.modules.auth.dto.SignupProfile;
import com.possaas.modules.auth.service.AuthTokenService;
import com.possaas.modules.authorization.entity.Role;
import com.possaas.modules.authorization.repository.RoleRepository;
import com.possaas.modules.authorization.service.PermissionService;
import com.possaas.modules.restaurant.application.port.OnboardingSubscriptionProvisioner;
import com.possaas.modules.restaurant.entity.Restaurant;
import com.possaas.modules.restaurant.entity.RestaurantStatus;
import com.possaas.modules.restaurant.repository.RestaurantRepository;
import com.possaas.modules.user.entity.User;
import com.possaas.modules.user.repository.UserRepository;
import java.time.ZoneId;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Creates a restaurant with its OWNER account and logs the owner in. Used directly when e-mail verification is
 * off, and by the verification flow once the e-mail code has been confirmed.
 */
@Service
@RequiredArgsConstructor
public class RestaurantRegistrationService {
    private final RestaurantRepository restaurantRepository;
    private final RoleRepository roleRepository;
    private final UserRepository userRepository;
    private final PasswordEncoder passwordEncoder;
    private final PermissionService permissionService;
    private final AuthTokenService authTokenService;
    private final AuditService auditService;
    private final PublicLinkTokenGenerator publicLinkTokens;
    private final OnboardingSubscriptionProvisioner onboardingSubscriptionProvisioner;

    /** Sign-up without e-mail verification: creates the tenant at once. */
    @Transactional
    public AuthResponse register(RegisterRestaurantRequest request, String ipAddress) {
        SignupProfile profile = prepare(request);
        String ownerEmail = normalizeEmail(request.ownerEmail());
        ensureEmailFree(ownerEmail);
        return createTenant(ownerEmail, profile, passwordEncoder.encode(request.password()), ipAddress, false);
    }

    /** Completes a sign-up whose e-mail was proven with a code; the password was hashed when it was submitted. */
    @Transactional
    public AuthResponse registerVerified(String ownerEmail, SignupProfile profile, String passwordHash, String ipAddress) {
        ensureCodeFree(profile.restaurantCode());
        ensureEmailFree(ownerEmail);
        return createTenant(ownerEmail, profile, passwordHash, ipAddress, true);
    }

    /**
     * Validates and normalizes the form, and checks the restaurant code is still free. The e-mail is not checked
     * here: the verification flow must not reveal whether it exists. Runs in the caller's transaction.
     */
    public SignupProfile prepare(RegisterRestaurantRequest request) {
        String timezone = request.timezone().trim();
        try {
            ZoneId.of(timezone);
        } catch (Exception exception) {
            throw new BusinessException(HttpStatus.BAD_REQUEST, "INVALID_TIMEZONE", "Invalid timezone");
        }
        SignupProfile profile = new SignupProfile(
            request.restaurantCode().trim().toUpperCase(),
            request.restaurantName().trim(),
            request.legalName(),
            request.phone(),
            request.address(),
            timezone,
            request.currencyCode().trim().toUpperCase(),
            request.ownerName().trim(),
            request.ownerPhone()
        );
        ensureCodeFree(profile.restaurantCode());
        return profile;
    }

    public static String normalizeEmail(String email) {
        return email.trim().toLowerCase();
    }

    private AuthResponse createTenant(String ownerEmail, SignupProfile profile, String passwordHash,
            String ipAddress, boolean emailVerified) {
        Role ownerRole = roleRepository.findByCodeAndRestaurantIdIsNull("OWNER")
            .orElseThrow(() -> new ResourceNotFoundException(
                "OWNER_ROLE_NOT_FOUND",
                "System OWNER role is missing"
            ));

        Restaurant restaurant = createRestaurant(profile);
        User owner = createOwner(ownerEmail, profile, passwordHash, restaurant, ownerRole);
        onboardingSubscriptionProvisioner.provisionForNewRestaurant(restaurant.getId(), owner.getId(), ipAddress);
        Set<String> permissions = permissionService.getEffectivePermissionCodes(owner);
        AuthResponse response = authTokenService.issueTokenPair(
            owner,
            ownerRole,
            restaurant,
            permissions,
            null,
            ipAddress
        );

        Map<String, Object> audited = new LinkedHashMap<>();
        audited.put("code", restaurant.getCode());
        if (emailVerified) audited.put("emailVerified", true);
        auditService.record(
            restaurant.getId(),
            owner.getId(),
            "RESTAURANT_REGISTERED",
            "restaurants",
            restaurant.getId(),
            null,
            audited,
            ipAddress
        );
        return response;
    }

    private void ensureCodeFree(String restaurantCode) {
        if (restaurantRepository.existsByCodeAndDeletedAtIsNull(restaurantCode)) {
            throw new ConflictException("RESTAURANT_CODE_EXISTS", "Restaurant code already exists");
        }
    }

    private void ensureEmailFree(String ownerEmail) {
        if (userRepository.existsByEmail(ownerEmail)) {
            throw new ConflictException("EMAIL_EXISTS", "Email already exists");
        }
    }

    private Restaurant createRestaurant(SignupProfile profile) {
        Restaurant restaurant = new Restaurant();
        restaurant.setCode(profile.restaurantCode());
        restaurant.setName(profile.restaurantName());
        restaurant.setLegalName(profile.legalName());
        restaurant.setPhone(profile.phone());
        restaurant.setAddress(profile.address());
        restaurant.setTimezone(profile.timezone());
        restaurant.setCurrencyCode(profile.currencyCode());
        restaurant.setPublicOrderToken(publicLinkTokens.generate());
        restaurant.setStatus(RestaurantStatus.ACTIVE);
        return restaurantRepository.saveAndFlush(restaurant);
    }

    private User createOwner(String ownerEmail, SignupProfile profile, String passwordHash, Restaurant restaurant,
            Role ownerRole) {
        User owner = new User();
        owner.setRestaurantId(restaurant.getId());
        owner.setRoleId(ownerRole.getId());
        owner.setName(profile.ownerName());
        owner.setEmail(ownerEmail);
        owner.setPhone(profile.ownerPhone());
        owner.setPasswordHash(passwordHash);
        return userRepository.saveAndFlush(owner);
    }
}
