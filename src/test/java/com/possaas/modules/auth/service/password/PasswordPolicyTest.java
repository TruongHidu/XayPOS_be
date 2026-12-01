package com.possaas.modules.auth.service.password;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.possaas.common.exception.BusinessException;
import com.possaas.modules.auth.dto.ChangePasswordRequest;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

class PasswordPolicyTest {
    private final PasswordPolicy policy = new PasswordPolicy();

    @Test
    void acceptsValidDifferentConfirmedPassword() {
        assertThatCode(() -> policy.validateNewPassword("OldPass123!", "NewPass456!", "NewPass456!"))
            .doesNotThrowAnyException();
    }

    @Test
    void rejectsConfirmationMismatch() {
        assertThatThrownBy(() -> policy.validateNewPassword("OldPass123!", "NewPass456!", "Different789!"))
            .isInstanceOfSatisfying(BusinessException.class, ex -> {
                assertThat(ex.getStatus()).isEqualTo(HttpStatus.BAD_REQUEST);
                assertThat(ex.getCode()).isEqualTo("PASSWORD_CONFIRMATION_MISMATCH");
            });
    }

    @Test
    void rejectsUnchangedPassword() {
        assertThatThrownBy(() -> policy.validateNewPassword("SamePass123!", "SamePass123!", "SamePass123!"))
            .isInstanceOfSatisfying(BusinessException.class, ex -> {
                assertThat(ex.getStatus()).isEqualTo(HttpStatus.BAD_REQUEST);
                assertThat(ex.getCode()).isEqualTo("PASSWORD_UNCHANGED");
            });
    }

    @Test
    void requestToStringOmitsAllCredentials() {
        ChangePasswordRequest request = new ChangePasswordRequest("SecretOld1!", "SecretNew2!", "SecretNew2!");
        assertThat(request.toString())
            .doesNotContain("SecretOld1!", "SecretNew2!")
            .isEqualTo("ChangePasswordRequest[credentials omitted]");
    }
}
