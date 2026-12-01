package com.possaas.modules.auth.service.password;

import com.possaas.common.exception.BusinessException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

/** Encapsulates new-password business rules so strength or reuse policies can evolve without changing the service. */
@Component
public class PasswordPolicy {
    public void validateNewPassword(String currentPassword, String newPassword, String confirmNewPassword) {
        if (newPassword == null || !newPassword.equals(confirmNewPassword)) {
            throw new BusinessException(
                HttpStatus.BAD_REQUEST,
                "PASSWORD_CONFIRMATION_MISMATCH",
                "New password and confirmation do not match"
            );
        }
        if (newPassword.equals(currentPassword)) {
            throw new BusinessException(
                HttpStatus.BAD_REQUEST,
                "PASSWORD_UNCHANGED",
                "New password must be different from current password"
            );
        }
    }
}
