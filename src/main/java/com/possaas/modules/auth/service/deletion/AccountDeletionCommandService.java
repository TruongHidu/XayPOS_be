package com.possaas.modules.auth.service.deletion;

import com.possaas.common.exception.BusinessException;
import com.possaas.common.exception.ConflictException;
import com.possaas.common.exception.ResourceNotFoundException;
import com.possaas.common.security.CurrentUser;
import com.possaas.config.AccountDeletionProperties;
import com.possaas.modules.audit.service.AuditService;
import com.possaas.modules.auth.application.port.LoginAttemptGuard;
import com.possaas.modules.auth.dto.AccountDeletionResponse;
import com.possaas.modules.auth.dto.CancelAccountDeletionRequest;
import com.possaas.modules.auth.dto.CancelAccountDeletionResponse;
import com.possaas.modules.auth.dto.RequestAccountDeletionRequest;
import com.possaas.modules.auth.entity.AccountDeletionRequest;
import com.possaas.modules.auth.entity.AccountDeletionScope;
import com.possaas.modules.auth.entity.AccountDeletionStatus;
import com.possaas.modules.auth.repository.AccountDeletionRequestRepository;
import com.possaas.modules.auth.service.CredentialVerifier;
import com.possaas.modules.authorization.entity.Role;
import com.possaas.modules.authorization.repository.RoleRepository;
import com.possaas.modules.restaurant.entity.Restaurant;
import com.possaas.modules.restaurant.repository.RestaurantRepository;
import com.possaas.modules.user.entity.User;
import com.possaas.modules.user.repository.UserRepository;
import java.time.Clock;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class AccountDeletionCommandService {
    private final AccountDeletionPolicy policy;
    private final AccountDeletionProperties properties;
    private final List<AccountDeletionScopeHandler> scopeHandlers;
    private final UserRepository users;
    private final RoleRepository roles;
    private final RestaurantRepository restaurants;
    private final AccountDeletionRequestRepository deletionRequests;
    private final CredentialVerifier credentials;
    private final LoginAttemptGuard loginAttempts;
    private final AuditService audit;
    private final ApplicationEventPublisher events;
    private final Clock clock;

    @Transactional(noRollbackFor = BusinessException.class)
    public AccountDeletionResponse requestDeletion(
        CurrentUser actor,
        RequestAccountDeletionRequest request,
        String ipAddress
    ) {
        policy.assertEligible(actor);
        Restaurant restaurant = restaurants.findByIdForUpdate(actor.restaurantId())
            .orElseThrow(() -> new ResourceNotFoundException("RESTAURANT_NOT_FOUND", "Restaurant not found"));
        User user = users.findTenantUserForUpdate(actor.userId(), actor.restaurantId())
            .orElseThrow(() -> new ResourceNotFoundException("USER_NOT_FOUND", "User not found"));
        Role role = roles.findById(user.getRoleId())
            .orElseThrow(() -> new ResourceNotFoundException("ROLE_NOT_FOUND", "User role not found"));
        policy.assertEligibleRole(role.getCode(), user.getRestaurantId());

        String normalizedEmail = user.getEmail().toLowerCase(Locale.ROOT);
        loginAttempts.assertNotLocked(normalizedEmail);
        if (!credentials.matches(request.currentPassword(), user)) {
            loginAttempts.recordFailure(normalizedEmail);
            throw invalidCredentials();
        }
        loginAttempts.recordSuccess(normalizedEmail);

        if (deletionRequests.existsByUserIdAndStatus(user.getId(), AccountDeletionStatus.PENDING)) {
            throw new ConflictException("ACCOUNT_DELETION_ALREADY_PENDING", "Account deletion is already pending");
        }

        long ownerCount = users.countOwners(restaurant.getId());
        AccountDeletionScope scope = policy.resolveScope(role.getCode(), ownerCount);
        policy.requireConfirmation(scope, request.confirmRestaurantDeletion());

        if (scope == AccountDeletionScope.RESTAURANT_AND_ALL_USERS
            && deletionRequests.existsByRestaurantIdAndScopeAndStatus(
                restaurant.getId(),
                AccountDeletionScope.RESTAURANT_AND_ALL_USERS,
                AccountDeletionStatus.PENDING
            )) {
            throw new ConflictException("ACCOUNT_DELETION_ALREADY_PENDING", "Restaurant deletion is already pending");
        }

        Instant now = clock.instant();
        Instant scheduledPurgeAt = now.plus(properties.getGracePeriod());

        AccountDeletionRequest deletion = new AccountDeletionRequest();
        deletion.setUserId(user.getId());
        deletion.setRestaurantId(restaurant.getId());
        deletion.setScope(scope);
        deletion.setStatus(AccountDeletionStatus.PENDING);
        deletion.setPreviousUserActive(user.isActive());
        deletion.setPreviousRestaurantStatus(
            scope == AccountDeletionScope.RESTAURANT_AND_ALL_USERS ? restaurant.getStatus() : null
        );
        deletion.setReason(policy.normalizeReason(request.reason()));
        deletion.setRequestedAt(now);
        deletion.setScheduledPurgeAt(scheduledPurgeAt);
        deletionRequests.saveAndFlush(deletion);

        handlerFor(scope).suspend(deletion, user, restaurant, now);

        Map<String, Object> auditAfter = new LinkedHashMap<>();
        auditAfter.put("requestId", deletion.getId().toString());
        auditAfter.put("scope", scope.name());
        auditAfter.put("scheduledPurgeAt", scheduledPurgeAt.toString());
        String actionCode = scope == AccountDeletionScope.RESTAURANT_AND_ALL_USERS
            ? "RESTAURANT_DELETION_REQUESTED"
            : "ACCOUNT_DELETION_REQUESTED";
        audit.record(
            restaurant.getId(),
            user.getId(),
            actionCode,
            scope == AccountDeletionScope.RESTAURANT_AND_ALL_USERS ? "restaurants" : "users",
            scope == AccountDeletionScope.RESTAURANT_AND_ALL_USERS ? restaurant.getId() : user.getId(),
            null,
            auditAfter,
            ipAddress
        );

        events.publishEvent(new AccountDeletionMailRequested.Scheduled(
            normalizedEmail,
            user.getName(),
            scope,
            scheduledPurgeAt
        ));

        return new AccountDeletionResponse(
            deletion.getId(),
            scope,
            deletion.getStatus(),
            deletion.getRequestedAt(),
            deletion.getScheduledPurgeAt()
        );
    }

    @Transactional(noRollbackFor = BusinessException.class)
    public CancelAccountDeletionResponse cancelDeletion(CancelAccountDeletionRequest request, String ipAddress) {
        String normalizedEmail = request.email().trim().toLowerCase(Locale.ROOT);
        loginAttempts.assertNotLocked(normalizedEmail);

        User lookup = users.findByEmailAndDeletedAtIsNull(normalizedEmail).orElse(null);
        // Constant-time credential verification regardless of whether the email exists.
        boolean passwordMatches = credentials.matches(request.password(), lookup);
        if (lookup == null || !passwordMatches) {
            loginAttempts.recordFailure(normalizedEmail);
            throw invalidCredentials();
        }
        loginAttempts.recordSuccess(normalizedEmail);

        if (lookup.getRestaurantId() == null) {
            throw new ResourceNotFoundException("ACCOUNT_DELETION_NOT_FOUND", "No pending account deletion request found");
        }

        // Lock in consistent order: restaurant -> user -> deletion request.
        Restaurant restaurant = restaurants.findByIdForUpdate(lookup.getRestaurantId()).orElse(null);
        User user = users.findTenantUserForUpdate(lookup.getId(), lookup.getRestaurantId())
            .orElseThrow(() -> new ResourceNotFoundException("ACCOUNT_DELETION_NOT_FOUND", "No pending account deletion request found"));
        AccountDeletionRequest deletion = deletionRequests.findPendingByUserIdForUpdate(user.getId())
            .orElseThrow(() -> new ResourceNotFoundException("ACCOUNT_DELETION_NOT_FOUND", "No pending account deletion request found"));

        Instant now = clock.instant();
        if (deletion.isGraceExpiredAt(now)) {
            throw new ConflictException(
                "ACCOUNT_DELETION_GRACE_EXPIRED",
                "The grace period for cancelling this account deletion has expired"
            );
        }

        Role role = roles.findById(user.getRoleId())
            .orElseThrow(() -> new ResourceNotFoundException("ROLE_NOT_FOUND", "User role not found"));

        handlerFor(deletion.getScope()).restore(deletion, user, restaurant, role.getCode(), now);

        deletion.markCancelled(now);
        deletionRequests.saveAndFlush(deletion);

        audit.record(
            deletion.getRestaurantId(),
            user.getId(),
            "ACCOUNT_DELETION_CANCELLED",
            deletion.getScope() == AccountDeletionScope.RESTAURANT_AND_ALL_USERS ? "restaurants" : "users",
            deletion.getScope() == AccountDeletionScope.RESTAURANT_AND_ALL_USERS ? deletion.getRestaurantId() : user.getId(),
            Map.of("status", AccountDeletionStatus.PENDING.name()),
            Map.of("requestId", deletion.getId().toString(), "scope", deletion.getScope().name(), "status", deletion.getStatus().name()),
            ipAddress
        );

        events.publishEvent(new AccountDeletionMailRequested.Cancelled(
            normalizedEmail,
            user.getName(),
            deletion.getScope()
        ));

        return new CancelAccountDeletionResponse(
            deletion.getId(),
            deletion.getScope(),
            deletion.getStatus(),
            deletion.getCancelledAt()
        );
    }

    private AccountDeletionScopeHandler handlerFor(AccountDeletionScope scope) {
        return scopeHandlers.stream()
            .filter(handler -> handler.supports(scope))
            .findFirst()
            .orElseThrow(() -> new IllegalStateException("No AccountDeletionScopeHandler registered for " + scope));
    }

    private static BusinessException invalidCredentials() {
        return new BusinessException(HttpStatus.UNAUTHORIZED, "INVALID_CREDENTIALS", "Invalid email or password");
    }
}
