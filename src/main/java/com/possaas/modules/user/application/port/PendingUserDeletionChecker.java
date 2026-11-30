package com.possaas.modules.user.application.port;

import java.util.UUID;

/** Prevents managers or owners from silently re-enabling a staff member who requested self-deletion. */
public interface PendingUserDeletionChecker {
    boolean hasPendingDeletion(UUID userId);
}
