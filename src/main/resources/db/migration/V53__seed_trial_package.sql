ALTER TABLE packages
    ADD COLUMN IF NOT EXISTS purchasable BOOLEAN NOT NULL DEFAULT TRUE;

CREATE INDEX IF NOT EXISTS ix_packages_active_purchasable
    ON packages (is_active, purchasable);

INSERT INTO packages (
    code,
    name,
    description,
    price_amount,
    currency_code,
    billing_cycle_months,
    is_active,
    max_staff,
    purchasable
)
VALUES (
    'TRIAL',
    'Dùng thử',
    'Full-feature 35-day trial for new restaurants',
    0,
    'VND',
    1,
    TRUE,
    6,
    FALSE
)
ON CONFLICT (code) DO NOTHING;

INSERT INTO package_features (package_id, feature_id)
SELECT p.id, f.id
FROM packages p
CROSS JOIN features f
WHERE p.code = 'TRIAL' AND f.is_active = TRUE
ON CONFLICT (package_id, feature_id) DO NOTHING;
