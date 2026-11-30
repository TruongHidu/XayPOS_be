package com.possaas.modules.auth.service.deletion;

import com.possaas.common.exception.BusinessException;
import com.possaas.modules.audit.service.AuditService;
import com.possaas.modules.auth.application.port.AccountDeletionImpactReader;
import com.possaas.modules.auth.entity.AccountDeletionRequest;
import com.possaas.modules.auth.entity.AccountDeletionScope;
import com.possaas.modules.restaurant.entity.Restaurant;
import com.possaas.modules.restaurant.entity.RestaurantStatus;
import com.possaas.modules.user.application.port.UserSessionRevoker;
import com.possaas.modules.user.entity.User;
import com.possaas.modules.user.repository.UserRepository;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

/** Handles grace-period suspension, restoration, and permanent PII scrub for a single user account. */
@Component
@RequiredArgsConstructor
public class UserOnlyAccountDeletionHandler implements AccountDeletionScopeHandler {
    private final UserRepository users;
    private final UserSessionRevoker userSessionRevoker;
    private final AccountDeletionImpactReader impactReader;
    private final UserAnonymizer anonymizer;
    private final AuditService audit;

    @Override
    public boolean supports(AccountDeletionScope scope) {
        return scope == AccountDeletionScope.USER_ONLY;
    }

    @Override
    public void suspend(AccountDeletionRequest request, User user, Restaurant restaurant, Instant now) {
        user.setActive(false);
        users.saveAndFlush(user);
        userSessionRevoker.revokeAllActiveForUser(user.getId());
    }

    @Override
    public void restore(AccountDeletionRequest request, User user, Restaurant restaurant, String roleCode, Instant now) {
        if (restaurant == null || restaurant.getDeletedAt() != null || restaurant.getStatus() != RestaurantStatus.ACTIVE) {
            throw new BusinessException(
                HttpStatus.CONFLICT,
                "RESTAURANT_UNAVAILABLE",
                "Restaurant is no longer active; account cannot be restored"
            );
        }
        if (request.isPreviousUserActive() && !AccountDeletionPolicy.OWNER_ROLE.equals(roleCode)) {
            Optional<Long> maxStaff = impactReader.findActiveMaxStaffLimit(restaurant.getId());
            if (maxStaff.isPresent() && users.countActiveStaff(restaurant.getId()) >= maxStaff.get()) {
                throw new BusinessException(
                    HttpStatus.CONFLICT,
                    "STAFF_LIMIT_EXCEEDED",
                    "Active staff limit reached for this restaurant; contact the restaurant owner before restoring"
                );
            }
        }
        user.setActive(request.isPreviousUserActive());
        users.saveAndFlush(user);
    }

    @Override
    public void purge(AccountDeletionRequest request, Instant now, String ipAddress) {
        users.findTenantUserForUpdate(request.getUserId(), request.getRestaurantId())
            .ifPresent(user -> anonymizer.anonymize(user, now));
        audit.record(
            request.getRestaurantId(),
            null,
            "ACCOUNT_DELETION_PURGED",
            "users",
            request.getUserId(),
            null,
            Map.of("requestId", request.getId().toString(), "scope", request.getScope().name()),
            ipAddress
        );
    }
}
