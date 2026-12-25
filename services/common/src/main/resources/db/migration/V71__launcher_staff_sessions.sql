-- Sessions from before this column count as opened with a password.
ALTER TABLE admin_sessions ADD COLUMN launcher BOOLEAN NOT NULL DEFAULT FALSE;
