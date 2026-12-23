-- Preserve the targeted player's right of appeal without disclosing device or network identifiers.
CREATE TABLE sanction_accounts (
    ban_id TEXT PRIMARY KEY REFERENCES bans(id) ON DELETE CASCADE,
    account_id BIGINT NOT NULL
);
CREATE INDEX sanction_accounts_owner ON sanction_accounts(account_id);
