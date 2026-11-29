-- Restaurant sign-ups waiting for the owner to prove the e-mail address with a 6-digit code.
-- The tenant and OWNER account are created only once the code is confirmed.
CREATE TABLE pending_registrations (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    email VARCHAR(254) NOT NULL,
    -- Normalized restaurant and owner details from the form; never the password.
    profile JSONB NOT NULL,
    -- BCrypt hash computed when the form was submitted.
    password_hash VARCHAR(255) NOT NULL,
    -- SHA-256 of "<id>:<code>". NULL when the e-mail already had an account: no code can ever match.
    code_hash VARCHAR(64),
    code_expires_at TIMESTAMPTZ NOT NULL,
    failed_attempts INT NOT NULL DEFAULT 0,
    send_count INT NOT NULL DEFAULT 1,
    last_sent_at TIMESTAMPTZ NOT NULL,
    expires_at TIMESTAMPTZ NOT NULL,
    completed_at TIMESTAMPTZ,
    ip_address VARCHAR(64),
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT ck_pending_registrations_email_lower CHECK (email = lower(email)),
    CONSTRAINT ck_pending_registrations_counters CHECK (failed_attempts >= 0 AND send_count >= 1)
);

CREATE INDEX idx_pending_registrations_expires_at ON pending_registrations (expires_at);
