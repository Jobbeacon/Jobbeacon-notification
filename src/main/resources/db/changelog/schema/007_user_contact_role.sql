-- ---------- USER_CONTACT.role: who receives system alerts (ADMIN_ALERT) -----------
-- Copied from user.upserted like the other columns. Rows synced before this column existed default to USER
-- until the backend sends them again (any change, or the startup backfill).
ALTER TABLE user_contact ADD COLUMN IF NOT EXISTS role VARCHAR(20) NOT NULL DEFAULT 'USER';

CREATE INDEX IF NOT EXISTS idx_user_contact_active_admin
    ON user_contact (user_id) WHERE role = 'ADMIN' AND status = 'ACTIVE';
