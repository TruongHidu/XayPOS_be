package com.possaas.modules.user.application.port;

import com.possaas.modules.user.entity.User;
import java.time.Instant;

/**
 * Permanently scrubs PII, auth sessions, permission overrides, and any pending self-deletion request for one staff
 * account while keeping the user UUID intact for historical foreign keys.
 */
public interface StaffAccountPurger {
    void purge(User user, Instant now);
}
