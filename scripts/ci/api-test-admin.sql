-- Tài khoản ADMIN cho kiểm thử API tự động trên database tạm của CI. KHÔNG chạy trên database thật.
-- psql ... -v email=... -v password=... -f scripts/ci/api-test-admin.sql
CREATE EXTENSION IF NOT EXISTS pgcrypto;

WITH admin AS (
  INSERT INTO app_users(email, password_hash, role, enabled, full_name)
  VALUES (:'email', crypt(:'password', gen_salt('bf')), 'ADMIN', TRUE, 'Admin kiểm thử')
  RETURNING id
)
INSERT INTO user_roles(user_id, role_id)
SELECT admin.id, roles.id FROM admin, roles WHERE roles.name = 'ADMIN';
