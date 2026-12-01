package com.possaas.modules.auth.service.password;

import com.possaas.common.exception.BusinessException;
import com.possaas.common.security.CurrentUser;
import com.possaas.modules.audit.service.AuditService;
import com.possaas.modules.auth.application.port.LoginAttemptGuard;
import com.possaas.modules.auth.dto.ChangePasswordRequest;
import com.possaas.modules.auth.service.CredentialVerifier;
import com.possaas.modules.user.application.port.UserSessionRevoker;
import com.possaas.modules.user.entity.User;
import com.possaas.modules.user.repository.UserRepository;
import java.util.Locale;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Self-service password change for any active authenticated user (tenant users and SUPER_ADMIN). */
@Service
@RequiredArgsConstructor
public class PasswordChangeService {
    private final UserRepository users;
    private final CredentialVerifier credentials;
    private final PasswordPolicy policy;
    private final PasswordEncoder passwordEncoder;
    private final LoginAttemptGuard loginAttempts;
    private final UserSessionRevoker sessions;
    private final AuditService audit;

    @Transactional(noRollbackFor = BusinessException.class)
    public void changePassword(CurrentUser actor, ChangePasswordRequest request, String ipAddress) {
        User user = users.findByIdAndDeletedAtIsNullForUpdate(actor.userId())
            .filter(User::isActive)
            .orElseThrow(() -> new BusinessException(
                HttpStatus.UNAUTHORIZED,
                "ACCOUNT_INACTIVE",
                "Account is inactive or unavailable"
            ));

        String normalizedEmail = user.getEmail().toLowerCase(Locale.ROOT);
        loginAttempts.assertNotLocked(normalizedEmail);
        if (!credentials.matches(request.currentPassword(), user)) {
            loginAttempts.recordFailure(normalizedEmail);
            throw new BusinessException(
                HttpStatus.UNAUTHORIZED,
                "INVALID_CREDENTIALS",
                "Current password is incorrect"
            );
        }
        loginAttempts.recordSuccess(normalizedEmail);

        policy.validateNewPassword(request.currentPassword(), request.newPassword(), request.confirmNewPassword());

        user.setPasswordHash(passwordEncoder.encode(request.newPassword()));
        users.saveAndFlush(user);

        int revokedSessions = sessions.revokeAllActiveForUser(user.getId());
        audit.record(
            user.getRestaurantId(),
            user.getId(),
            "USER_PASSWORD_CHANGED",
            "users",
            user.getId(),
            null,
            Map.of("revokedSessions", revokedSessions),
            ipAddress
        );
    }
}
