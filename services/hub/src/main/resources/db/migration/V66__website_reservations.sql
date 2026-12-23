-- Unbound website accounts have neither a game password nor a player key.
ALTER TABLE accounts DROP CONSTRAINT account_auth;
ALTER TABLE accounts ADD CONSTRAINT account_auth CHECK (password_hash IS NULL OR player_key IS NULL);
ALTER TABLE server_roles DROP CONSTRAINT server_roles_role_name_check;
ALTER TABLE server_roles ADD CONSTRAINT server_roles_role_name_check CHECK (role_name IN ('OWNER','ADMIN','MODERATOR'));
