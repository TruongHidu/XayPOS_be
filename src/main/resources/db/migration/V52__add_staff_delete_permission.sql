INSERT INTO permissions (code, module, name, description, is_active)
VALUES (
    'STAFF_DELETE',
    'STAFF',
    'Xoá nhân viên',
    'Xoá vĩnh viễn tài khoản nhân viên khỏi nhà hàng; giải phóng email và giữ nguyên lịch sử đơn hàng, thu chi.',
    true
)
ON CONFLICT (code) DO UPDATE
SET module = EXCLUDED.module,
    name = EXCLUDED.name,
    description = EXCLUDED.description,
    is_active = EXCLUDED.is_active,
    updated_at = now();

-- Destructive staff administration defaults to OWNER only; OWNER may still grant it explicitly to a MANAGER.
INSERT INTO role_permissions (role_id, permission_id)
SELECT r.id, p.id
FROM roles r
CROSS JOIN permissions p
WHERE r.restaurant_id IS NULL
  AND r.is_system
  AND r.code = 'OWNER'
  AND p.code = 'STAFF_DELETE'
ON CONFLICT (role_id, permission_id) DO NOTHING;
