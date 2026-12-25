package com.openrac.api.database;

import org.h2.jdbcx.JdbcDataSource;
import org.h2.tools.RunScript;

import com.openrac.common.database.Sql;

import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.List;
import java.util.UUID;

/**
 * An in-memory database with the tables this service uses, for a LAN party without PostgreSQL. It
 * vanishes with the process.
 */

final class MemoryDatabase implements AutoCloseable {
    private static final List<String> MIGRATIONS = List.of("V5__administration", "V7__telemetry_cursor", "V20__signed_results",
            "V30__server_moderation", "V40__ban_list_subscriptions", "V50__fair_play", "V62__fair_play_result_reference",
            "V63__result_receipts", "V65__game_report_details", "V66__website_reservations", "V67__website_accounts", "V68__sanction_owners",
            "V70__result_weights", "V71__launcher_staff_sessions", "V72__rankings_per_game");
    private static final String SANCTION_MIGRATION = "V30__server_moderation";
    private static final String RESERVATION_MIGRATION = "V66__website_reservations";

    private final Sql sql;
    private final Connection keeper; // The database lives as long as one connection does.

    /**
     * Opens an empty database that only this process can reach.
     */

    MemoryDatabase() {
        JdbcDataSource source = new JdbcDataSource();
        source.setURL("jdbc:h2:mem:" + UUID.randomUUID() + ";MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE");
        source.setPassword(UUID.randomUUID().toString());
        sql = new Sql(source);

        try {
            keeper = source.getConnection();
            create();
        } catch (IOException | SQLException failure) {
            throw new IllegalStateException("Cannot initialize in-memory administration.", failure);
        }
    }

    /**
     * Forgets everything.
     */

    @Override
    public void close() {
        try {
            keeper.close();
        } catch (SQLException failure) {
            throw new IllegalStateException(failure);
        }
    }

    /**
     * Creates the hub's own tables, then replays the shared migrations.
     */

    private void create() throws IOException, SQLException {
        MemorySchemaDao schema = new MemorySchemaDao(sql);
        schema.createTables();

        for (String migration : MIGRATIONS) {
            nameConstraints(schema, migration);
            try (InputStreamReader script = new InputStreamReader(MemoryDatabase.class.getResourceAsStream("/db/migration/" + migration + ".sql"),
                    StandardCharsets.UTF_8)) {
                RunScript.execute(keeper, script);
            }
        }
    }

    /**
     * PostgreSQL names an inline check after its table, and later migrations drop it by that name. This
     * database picks a random name instead.
     * @param schema The tables so far.
     * @param migration The migration about to run.
     */

    private static void nameConstraints(MemorySchemaDao schema, String migration) {
        if (migration.equals(SANCTION_MIGRATION)) schema.renameCheck("bans", "bans_target_check");

        if (migration.equals(RESERVATION_MIGRATION)) {
            schema.addAccountCheck();
            schema.renameCheck("server_roles", "server_roles_role_name_check");
        }
    }

    /**
     * @return Runs statements on this database.
     */

    Sql getSql() {
        return sql;
    }
}
