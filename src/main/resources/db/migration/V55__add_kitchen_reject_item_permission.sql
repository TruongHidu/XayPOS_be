INSERT INTO permissions (code, module, name, description, is_active)
VALUES (
    'KITCHEN_REJECT_ITEM',
    'KITCHEN',
    'Báo hết / từ chối món tại bếp',
    'Từ chối dòng món đang chờ hoặc đang nấu khi bếp hết nguyên liệu hoặc gặp sự cố chế biến.',
    true
)
ON CONFLICT (code) DO UPDATE
SET module = EXCLUDED.module,
    name = EXCLUDED.name,
    description = EXCLUDED.description,
    is_active = EXCLUDED.is_active,
    updated_at = now();

INSERT INTO role_permissions (role_id, permission_id)
SELECT r.id, p.id
FROM roles r
CROSS JOIN permissions p
WHERE r.restaurant_id IS NULL
  AND r.is_system
  AND r.code IN ('OWNER', 'MANAGER', 'KITCHEN')
  AND p.code = 'KITCHEN_REJECT_ITEM'
ON CONFLICT (role_id, permission_id) DO NOTHING;

-- Allow kitchen staff to mark items out-of-stock or back in stock during service; explicit user DENY still applies.
INSERT INTO role_permissions (role_id, permission_id)
SELECT r.id, p.id
FROM roles r
CROSS JOIN permissions p
WHERE r.restaurant_id IS NULL
  AND r.is_system
  AND r.code = 'KITCHEN'
  AND p.code = 'MENU_AVAILABILITY_UPDATE'
ON CONFLICT (role_id, permission_id) DO NOTHING;
