package com.possaas.modules.auth.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record RequestAccountDeletionRequest(
    @NotBlank(message = "Current password is required")
    @Size(max = 200)
    String currentPassword,

    Boolean confirmRestaurantDeletion,

    @Size(max = 500, message = "Reason must not exceed 500 characters")
    String reason
) {}
