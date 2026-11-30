package com.possaas.modules.auth.dto;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record CancelAccountDeletionRequest(
    @NotBlank(message = "Email is required")
    @Email(message = "Email must be valid")
    @Size(max = 254)
    String email,

    @NotBlank(message = "Password is required")
    @Size(max = 200)
    String password
) {}
