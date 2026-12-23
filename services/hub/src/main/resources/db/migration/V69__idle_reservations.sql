-- Restore the latest successful sign-in even after logout or session expiry.
UPDATE accounts a SET last_login = GREATEST(a.created_at, a.last_login, recent.signed_in)
FROM (
    SELECT actor, to_timestamp(max(happened) / 1000.0) AS signed_in FROM admin_audit
    WHERE action IN ('WEB_REGISTER', 'WEB_LOGIN', 'WEB_RESET', 'WEB_PASSWORD') AND result = 'OK'
    GROUP BY actor
) recent
WHERE a.player_key IS NULL AND a.password_hash IS NULL AND recent.actor = CAST(a.id AS VARCHAR);

CREATE INDEX accounts_reservations ON accounts(id) WHERE player_key IS NULL AND password_hash IS NULL;
CREATE INDEX server_roles_account ON server_roles(account_id);
