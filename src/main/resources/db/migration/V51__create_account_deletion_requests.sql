CREATE TABLE account_deletion_requests (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id UUID NOT NULL REFERENCES users(id) ON DELETE RESTRICT,
    restaurant_id UUID NOT NULL REFERENCES restaurants(id) ON DELETE RESTRICT,
    scope VARCHAR(32) NOT NULL CHECK (scope IN ('USER_ONLY', 'RESTAURANT_AND_ALL_USERS')),
    status VARCHAR(20) NOT NULL CHECK (status IN ('PENDING', 'CANCELLED', 'COMPLETED')),
    previous_user_active BOOLEAN NOT NULL,
    previous_restaurant_status VARCHAR(20) CHECK (
        previous_restaurant_status IS NULL
        OR previous_restaurant_status IN ('ACTIVE', 'INACTIVE', 'SUSPENDED')
    ),
    reason VARCHAR(500),
    requested_at TIMESTAMPTZ NOT NULL,
    scheduled_purge_at TIMESTAMPTZ NOT NULL,
    cancelled_at TIMESTAMPTZ,
    completed_at TIMESTAMPTZ,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT ck_account_deletion_schedule CHECK (scheduled_purge_at > requested_at),
    CONSTRAINT ck_account_deletion_cancelled CHECK ((status = 'CANCELLED') = (cancelled_at IS NOT NULL)),
    CONSTRAINT ck_account_deletion_completed CHECK ((status = 'COMPLETED') = (completed_at IS NOT NULL)),
    CONSTRAINT ck_account_deletion_prev_restaurant CHECK (
        (scope = 'RESTAURANT_AND_ALL_USERS') = (previous_restaurant_status IS NOT NULL)
    )
);

CREATE UNIQUE INDEX uq_account_deletion_pending_user
    ON account_deletion_requests (user_id)
    WHERE status = 'PENDING';

CREATE UNIQUE INDEX uq_account_deletion_pending_restaurant
    ON account_deletion_requests (restaurant_id)
    WHERE status = 'PENDING' AND scope = 'RESTAURANT_AND_ALL_USERS';

CREATE INDEX ix_account_deletion_due
    ON account_deletion_requests (scheduled_purge_at, id)
    WHERE status = 'PENDING';

CREATE TRIGGER account_deletion_requests_set_updated_at
    BEFORE UPDATE ON account_deletion_requests
    FOR EACH ROW EXECUTE FUNCTION set_updated_at();

-- Release restaurant codes after a tenant is soft-deleted so owners can register again with the same code.
ALTER TABLE restaurants DROP CONSTRAINT IF EXISTS restaurants_code_key;

CREATE UNIQUE INDEX uq_restaurants_code_active
    ON restaurants (code)
    WHERE deleted_at IS NULL;
