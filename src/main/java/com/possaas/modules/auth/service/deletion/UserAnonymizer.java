package com.possaas.modules.auth.service.deletion;

import com.possaas.modules.auth.repository.AuthRefreshTokenRepository;
import com.possaas.modules.auth.repository.PendingRegistrationRepository;
import com.possaas.modules.authorization.repository.UserPermissionRepository;
import com.possaas.modules.user.entity.User;
import com.possaas.modules.user.repository.UserRepository;
import java.time.Instant;
import java.util.Locale;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * Permanently scrubs PII and authentication credentials for a single user row while keeping the row's UUID intact
 * so financial and operational foreign keys remain valid.
 */
@Component
@RequiredArgsConstructor
public class UserAnonymizer {
    public static final String DELETED_DISPLAY_NAME = "Deleted User";

    private final UserRepository users;
    private final UserPermissionRepository userPermissions;
    private final AuthRefreshTokenRepository refreshTokens;
    private final PendingRegistrationRepository pendingRegistrations;

    public void anonymize(User user, Instant now) {
        String originalEmail = user.getEmail();
        user.setDeletedAt(now);
        user.setActive(false);
        user.setLastLoginAt(null);
        user.setName(DELETED_DISPLAY_NAME);
        user.setEmail(anonymizedEmail(user.getId()));
        user.setPhone(null);
        user.setPasswordHash("!DELETED!" + UUID.randomUUID());
        users.saveAndFlush(user);

        userPermissions.deleteByIdUserId(user.getId());
        refreshTokens.deleteByUserId(user.getId());
        if (originalEmail != null && !originalEmail.isBlank()) {
            pendingRegistrations.deleteByEmail(originalEmail.toLowerCase(Locale.ROOT));
        }
    }

    public static String anonymizedEmail(UUID userId) {
        return ("deleted+" + userId + "@deleted.local").toLowerCase(Locale.ROOT);
    }
}
