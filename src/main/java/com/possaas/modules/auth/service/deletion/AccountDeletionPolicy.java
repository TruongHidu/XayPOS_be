package com.possaas.modules.auth.service.deletion;

import com.possaas.common.exception.BusinessException;
import com.possaas.common.security.CurrentUser;
import com.possaas.modules.auth.entity.AccountDeletionScope;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

/** Pure domain rules for self-service account deletion eligibility, scope resolution, and confirmation. */
@Component
public class AccountDeletionPolicy {
    public static final String OWNER_ROLE = "OWNER";
    public static final String SUPER_ADMIN_ROLE = "SUPER_ADMIN";

    public void assertEligible(CurrentUser actor) {
        if (actor == null || actor.isSuperAdmin() || actor.restaurantId() == null) {
            throw superAdminNotAllowed();
        }
    }

    public void assertEligibleRole(String roleCode, java.util.UUID restaurantId) {
        if (SUPER_ADMIN_ROLE.equals(roleCode) || restaurantId == null) {
            throw superAdminNotAllowed();
        }
    }

    public AccountDeletionScope resolveScope(String roleCode, long activeOwnerCount) {
        if (OWNER_ROLE.equals(roleCode) && activeOwnerCount <= 1L) {
            return AccountDeletionScope.RESTAURANT_AND_ALL_USERS;
        }
        return AccountDeletionScope.USER_ONLY;
    }

    public void requireConfirmation(AccountDeletionScope scope, Boolean confirmRestaurantDeletion) {
        if (scope == AccountDeletionScope.RESTAURANT_AND_ALL_USERS && !Boolean.TRUE.equals(confirmRestaurantDeletion)) {
            throw new BusinessException(
                HttpStatus.BAD_REQUEST,
                "RESTAURANT_DELETION_CONFIRMATION_REQUIRED",
                "Deleting the sole owner account will permanently delete the restaurant and all staff accounts. Set confirmRestaurantDeletion to true to continue."
            );
        }
    }

    public String normalizeReason(String reason) {
        if (reason == null) {
            return null;
        }
        String trimmed = reason.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private static BusinessException superAdminNotAllowed() {
        return new BusinessException(
            HttpStatus.FORBIDDEN,
            "SUPER_ADMIN_DELETION_NOT_ALLOWED",
            "System administrator accounts cannot be self-deleted"
        );
    }
}
