package com.possaas.modules.auth.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record ChangePasswordRequest(
    @NotBlank(message = "Current password is required")
    @Size(max = 200)
    String currentPassword,

    @NotBlank(message = "New password is required")
    @Size(min = 8, max = 100, message = "New password must be between 8 and 100 characters")
    String newPassword,

    @NotBlank(message = "Password confirmation is required")
    @Size(min = 8, max = 100, message = "Password confirmation must be between 8 and 100 characters")
    String confirmNewPassword
) {
    @Override
    public String toString() {
        return "ChangePasswordRequest[credentials omitted]";
    }
}
