package com.possaas.modules.auth.dto;

import com.possaas.modules.auth.entity.AccountDeletionScope;
import com.possaas.modules.auth.entity.AccountDeletionStatus;
import java.time.Instant;
import java.util.UUID;

public record AccountDeletionResponse(
    UUID requestId,
    AccountDeletionScope scope,
    AccountDeletionStatus status,
    Instant requestedAt,
    Instant scheduledPurgeAt
) {}
