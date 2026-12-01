package com.possaas.modules.auth.service.password;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.possaas.common.exception.BusinessException;
import com.possaas.common.security.CurrentUser;
import com.possaas.modules.audit.service.AuditService;
import com.possaas.modules.auth.application.port.LoginAttemptGuard;
import com.possaas.modules.auth.dto.ChangePasswordRequest;
import com.possaas.modules.auth.service.CredentialVerifier;
import com.possaas.modules.user.application.port.UserSessionRevoker;
import com.possaas.modules.user.entity.User;
import com.possaas.modules.user.repository.UserRepository;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;

class PasswordChangeServiceTest {

    @Test
    @SuppressWarnings("unchecked")
    void changesPasswordInExpectedOrderRevokesSessionsAndAuditsWithoutSecrets() {
        UserRepository users = mock(UserRepository.class);
        CredentialVerifier credentials = mock(CredentialVerifier.class);
        PasswordPolicy policy = mock(PasswordPolicy.class);
        PasswordEncoder encoder = mock(PasswordEncoder.class);
        LoginAttemptGuard attempts = mock(LoginAttemptGuard.class);
        UserSessionRevoker sessions = mock(UserSessionRevoker.class);
        AuditService audit = mock(AuditService.class);

        UUID userId = UUID.randomUUID();
        UUID restaurantId = UUID.randomUUID();
        CurrentUser actor = new CurrentUser(userId, restaurantId, "owner@example.com", "OWNER", Set.of());
        User user = new User();
        user.setId(userId);
        user.setRestaurantId(restaurantId);
        user.setEmail("Owner@Example.com");
        user.setPasswordHash("$2a$10$oldhash");
        user.setActive(true);

        ChangePasswordRequest request = new ChangePasswordRequest("OldPass123!", "NewPass456!", "NewPass456!");
        when(users.findByIdAndDeletedAtIsNullForUpdate(userId)).thenReturn(Optional.of(user));
        when(credentials.matches("OldPass123!", user)).thenReturn(true);
        when(encoder.encode("NewPass456!")).thenReturn("$2a$10$newhash");
        when(sessions.revokeAllActiveForUser(userId)).thenReturn(2);

        PasswordChangeService service = new PasswordChangeService(
            users, credentials, policy, encoder, attempts, sessions, audit
        );
        service.changePassword(actor, request, "127.0.0.1");

        assertThat(user.getPasswordHash()).isEqualTo("$2a$10$newhash");

        InOrder order = inOrder(users, attempts, credentials, policy, encoder, sessions, audit);
        order.verify(users).findByIdAndDeletedAtIsNullForUpdate(userId);
        order.verify(attempts).assertNotLocked("owner@example.com");
        order.verify(credentials).matches("OldPass123!", user);
        order.verify(attempts).recordSuccess("owner@example.com");
        order.verify(policy).validateNewPassword("OldPass123!", "NewPass456!", "NewPass456!");
        order.verify(encoder).encode("NewPass456!");
        order.verify(users).saveAndFlush(user);
        order.verify(sessions).revokeAllActiveForUser(userId);

        ArgumentCaptor<Map<String, Object>> afterCaptor = ArgumentCaptor.forClass(Map.class);
        order.verify(audit).record(
            eq(restaurantId),
            eq(userId),
            eq("USER_PASSWORD_CHANGED"),
            eq("users"),
            eq(userId),
            isNull(),
            afterCaptor.capture(),
            eq("127.0.0.1")
        );
        assertThat(afterCaptor.getValue()).containsExactlyEntriesOf(Map.of("revokedSessions", 2));
        assertThat(afterCaptor.getValue().toString()).doesNotContain("OldPass123!", "NewPass456!", "$2a$10$");
    }

    @Test
    void wrongCurrentPasswordRecordsFailureAndLeavesAccountAndSessionsUntouched() {
        UserRepository users = mock(UserRepository.class);
        CredentialVerifier credentials = mock(CredentialVerifier.class);
        PasswordPolicy policy = mock(PasswordPolicy.class);
        PasswordEncoder encoder = mock(PasswordEncoder.class);
        LoginAttemptGuard attempts = mock(LoginAttemptGuard.class);
        UserSessionRevoker sessions = mock(UserSessionRevoker.class);
        AuditService audit = mock(AuditService.class);

        UUID userId = UUID.randomUUID();
        CurrentUser actor = new CurrentUser(userId, UUID.randomUUID(), "staff@example.com", "WAITER", Set.of());
        User user = new User();
        user.setId(userId);
        user.setEmail("staff@example.com");
        user.setPasswordHash("$2a$10$oldhash");
        user.setActive(true);

        when(users.findByIdAndDeletedAtIsNullForUpdate(userId)).thenReturn(Optional.of(user));
        when(credentials.matches("WrongPass1!", user)).thenReturn(false);

        PasswordChangeService service = new PasswordChangeService(
            users, credentials, policy, encoder, attempts, sessions, audit
        );

        assertThatThrownBy(() -> service.changePassword(
            actor, new ChangePasswordRequest("WrongPass1!", "NewPass456!", "NewPass456!"), "127.0.0.1"))
            .isInstanceOfSatisfying(BusinessException.class, ex -> {
                assertThat(ex.getStatus()).isEqualTo(HttpStatus.UNAUTHORIZED);
                assertThat(ex.getCode()).isEqualTo("INVALID_CREDENTIALS");
            });

        verify(attempts).recordFailure("staff@example.com");
        verify(users, never()).saveAndFlush(any());
        verifyNoInteractions(policy, encoder, sessions, audit);
    }

    @Test
    void inactiveOrMissingUserIsRejectedWithAccountInactive() {
        UserRepository users = mock(UserRepository.class);
        CredentialVerifier credentials = mock(CredentialVerifier.class);
        PasswordPolicy policy = mock(PasswordPolicy.class);
        PasswordEncoder encoder = mock(PasswordEncoder.class);
        LoginAttemptGuard attempts = mock(LoginAttemptGuard.class);
        UserSessionRevoker sessions = mock(UserSessionRevoker.class);
        AuditService audit = mock(AuditService.class);

        UUID userId = UUID.randomUUID();
        CurrentUser actor = new CurrentUser(userId, null, "admin@example.com", "SUPER_ADMIN", Set.of());
        when(users.findByIdAndDeletedAtIsNullForUpdate(userId)).thenReturn(Optional.empty());

        PasswordChangeService service = new PasswordChangeService(
            users, credentials, policy, encoder, attempts, sessions, audit
        );

        assertThatThrownBy(() -> service.changePassword(
            actor, new ChangePasswordRequest("OldPass123!", "NewPass456!", "NewPass456!"), "127.0.0.1"))
            .isInstanceOfSatisfying(BusinessException.class, ex -> {
                assertThat(ex.getStatus()).isEqualTo(HttpStatus.UNAUTHORIZED);
                assertThat(ex.getCode()).isEqualTo("ACCOUNT_INACTIVE");
            });
        verifyNoInteractions(credentials, policy, encoder, attempts, sessions, audit);
    }
}
