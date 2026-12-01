package com.possaas.modules.user.service;

import com.possaas.common.exception.BusinessException;
import com.possaas.modules.audit.service.AuditService;
import com.possaas.modules.user.application.port.StaffAccountPurger;
import com.possaas.modules.user.entity.User;
import java.time.Clock;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Permanently soft-deletes and anonymizes a staff account on administrative removal while preserving foreign keys for
 * historical orders, payments, inventory, and cashbook records.
 */
@Service
@RequiredArgsConstructor
public class StaffDeletionService {
    private static final int MAX_REASON_LENGTH = 500;

    private final StaffAccessService access;
    private final StaffManagementPolicy policy;
    private final StaffAccountPurger purger;
    private final AuditService audit;
    private final Clock clock;

    @Transactional
    public void delete(UUID staffId, String reason, String ipAddress) {
        var actor = access.requireAccess(false, true);
        User target = access.target(actor.restaurantId(), staffId, true);
        var targetRole = access.role(target);
        policy.requireTarget(actor, staffId, targetRole.getCode());

        String normalizedReason = normalizeReason(reason);
        boolean previousActive = target.isActive();
        String targetRoleCode = targetRole.getCode();

        purger.purge(target, clock.instant());

        Map<String, Object> before = new LinkedHashMap<>();
        before.put("roleCode", targetRoleCode);
        before.put("active", previousActive);
        Map<String, Object> after = new LinkedHashMap<>();
        after.put("deleted", true);
        if (normalizedReason != null) {
            after.put("reason", normalizedReason);
        }
        audit.record(actor.restaurantId(), actor.userId(), "STAFF_DELETED", "users", staffId, before, after, ipAddress);
    }

    private static String normalizeReason(String reason) {
        if (reason == null) {
            return null;
        }
        if (reason.length() > MAX_REASON_LENGTH) {
            throw new BusinessException(HttpStatus.BAD_REQUEST, "VALIDATION_ERROR", "Reason must not exceed 500 characters");
        }
        String trimmed = reason.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }
}
