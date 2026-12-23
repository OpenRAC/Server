package com.openrac.api;

import org.h2.jdbcx.JdbcDataSource;
import org.h2.tools.RunScript;

import com.openrac.net.packets.model.Admin;
import com.openrac.hub.Constants;
import com.openrac.hub.accounts.Account;
import com.openrac.hub.accounts.AccountController;
import com.openrac.hub.accounts.MemoryAccountStore;
import com.openrac.hub.database.Database;
import com.openrac.hub.database.Sql;

import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

/** Uses the hub schema, or a private in-memory SQL database for LAN mode. */

final class Storage implements AutoCloseable {
    final Sql sql;
    private final Database database;
    private final Connection keeper;
    private final Set<Long> mirrored = new HashSet<>();
    private int entries;
    private String remoteBoot;
    private AdminClient remote;
    private long refreshed;

    /** Only a hub process may run migrations on PostgreSQL. */

    Storage() {
        this(Constants.DATABASE_URL, Constants.DATABASE_USER, Constants.DATABASE_PASSWORD);
    }

    /** Tests can choose a private database independently of service configuration. */

    Storage(String url, String user, String password) {
        if (!url.isBlank()) {
            database = new Database(url, user, password, Constants.DATABASE_POOL_SIZE, false);
            sql = new Sql(database.getPool());
            keeper = null;
            return;
        }
        database = null;
        JdbcDataSource source = new JdbcDataSource();
        source.setURL("jdbc:h2:mem:" + UUID.randomUUID() + ";MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE");
        source.setPassword(UUID.randomUUID().toString());
        sql = new Sql(source);
        try {
            keeper = source.getConnection();
            sql.update("CREATE TABLE accounts(id BIGINT PRIMARY KEY, name TEXT, password_hash TEXT, player_key TEXT, created_at TIMESTAMP, last_login TIMESTAMP)");
            sql.update("CREATE TABLE identity_log(sequence_number BIGINT PRIMARY KEY, entry TEXT)");
            for (String name : java.util.List.of("V5__administration", "V7__telemetry_cursor", "V20__signed_results", "V30__server_moderation",
                    "V40__ban_list_subscriptions", "V50__fair_play", "V62__fair_play_result_reference", "V63__result_receipts",
                    "V65__game_report_details", "V66__website_reservations", "V67__website_accounts", "V68__sanction_owners", "V70__result_weights")) {
                try (InputStreamReader schema = new InputStreamReader(Storage.class.getResourceAsStream("/db/migration/" + name + ".sql"), StandardCharsets.UTF_8)) {
                    // PostgreSQL names the original inline CHECK. H2 assigns a random name.
                    if (name.startsWith("V30")) {
                        String check = sql.queryOne("SELECT constraint_name FROM information_schema.table_constraints WHERE table_name = 'bans' AND constraint_type = 'CHECK'",
                                row -> row.getString(1));
                        sql.update("ALTER TABLE bans RENAME CONSTRAINT \"" + check + "\" TO bans_target_check");
                    }
                    // Match the PostgreSQL constraint names before extending the allowed ranks.
                    if (name.startsWith("V66")) {
                        sql.update("ALTER TABLE accounts ADD CONSTRAINT account_auth CHECK (password_hash IS NULL OR player_key IS NULL)");
                        String check = sql.queryOne("SELECT constraint_name FROM information_schema.table_constraints WHERE table_name = 'server_roles' AND constraint_type = 'CHECK'",
                                row -> row.getString(1));
                        sql.update("ALTER TABLE server_roles RENAME CONSTRAINT \"" + check + "\" TO server_roles_role_name_check");
                    }
                    RunScript.execute(keeper, schema);
                }
            }
        } catch (Exception failure) {
            throw new IllegalStateException("Cannot initialize in-memory administration.", failure);
        }
        refresh();
    }

    /** Release the pool or the final in-memory connection. */

    @Override
    public void close() {
        if (database != null) database.close();
        try {
            if (keeper != null) keeper.close();
        } catch (SQLException failure) {
            throw new IllegalStateException(failure);
        }
    }

    /** A separate memory-only API obtains names over the signed admin link. */

    void remote(AdminClient client) {
        remote = client;
    }

    /** Keep the memory hub from expiring a name between grant and policy delivery. */

    void retain(Sql tx, long id) {
        if (!memory() || tx.queryOne("""
                SELECT a.id FROM accounts a JOIN web_credentials w ON a.id = w.account_id
                WHERE a.id = ? AND a.player_key IS NULL AND a.password_hash IS NULL
                """, row -> row.getLong(1), id) == null) return;

        if (remote != null) {
            Admin.WebReply reply = remote.web(new Admin.WebRequest(Admin.WebOp.RETAIN, id, 0, "", ""));
            if (!reply.result().equals("ok")) throw Problem.unavailable();
        } else if (AccountController.getStore() instanceof MemoryAccountStore accounts) accounts.retain(id);
    }

    /** Changes made through the writer must be visible immediately. */

    synchronized void changed() {
        refreshed = 0;
        refresh();
    }

    /** Reflect local identity changes without ever transporting account credentials. */

    synchronized void refresh() {
        if (!memory()) return;

        if (remote != null) {
            // Do not issue a full directory request for each HTTP resource.
            if (refreshed < System.currentTimeMillis() - 5000) mirror(remote.directory());
            return;
        }
        if (!(AccountController.getStore() instanceof MemoryAccountStore accounts)) return;

        Set<Long> current = new HashSet<>();
        for (MemoryAccountStore.Entry entry : accounts.entries()) {
            Account account = entry.account();
            current.add(account.id());
            sql.update("MERGE INTO accounts KEY(id) VALUES (?, ?, ?, ?, ?, ?)", account.id(), account.name(), account.passwordHash(), entry.key(),
                    Timestamp.from(entry.created()), entry.login() == null ? null : Timestamp.from(entry.login()));
        }
        sync(current, accounts.history());
    }

    /**
     * Apply one public directory from the trusted hub.
     * @param directory Public players and identity entries for this hub lifetime.
     */

    private void mirror(Admin.Directory directory) {
        if (!directory.boot().equals(remoteBoot)) {
            // A new memory hub can reuse ids for unrelated players.
            sql.update("DELETE FROM accounts");
            sql.update("DELETE FROM identity_log");
            entries = 0;
            remoteBoot = directory.boot();
        }

        Set<Long> current = new HashSet<>();
        for (Admin.Player player : directory.players()) {
            current.add(player.id());
            sql.update("MERGE INTO accounts KEY(id) VALUES (?, ?, NULL, ?, ?, ?)", player.id(), player.name(), player.playerKey(),
                    new Timestamp(player.created()), player.login() == 0 ? null : new Timestamp(player.login()));
        }
        sync(current, directory.log());
        refreshed = System.currentTimeMillis();
    }

    /**
     * Discard vanished accounts and append unseen identity entries.
     * @param current Present account ids.
     * @param history Ordered identity log.
     */

    private void sync(Set<Long> current, java.util.List<String> history) {
        mirrored.removeAll(current);
        for (long deleted : mirrored) sql.update("DELETE FROM accounts WHERE id = ?", deleted);
        mirrored.clear();
        mirrored.addAll(current);

        while (entries < history.size()) {
            sql.update("INSERT INTO identity_log VALUES (?, ?)", entries + 1, history.get(entries));
            entries++;
        }
    }

    /** @return Whether this database is scoped to one process. */

    boolean memory() {
        return keeper != null;
    }
}
