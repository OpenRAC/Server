package com.openrac.api;

import com.openrac.api.database.Storage;
import com.openrac.api.model.auth.Role;
import com.openrac.api.model.moderation.BanTarget;
import com.openrac.api.service.staff.StaffService;
import com.openrac.api.utils.JsonUtils;
import com.openrac.api.utils.auth.Passwords;
import com.openrac.common.database.Sql;
import com.openrac.common.database.audit.AuditDao;
import com.openrac.common.database.audit.AuditRow;
import com.openrac.common.database.moderation.BanDao;
import com.openrac.common.database.moderation.BanRow;
import com.openrac.common.database.moderation.MuteDao;
import com.openrac.common.database.moderation.MuteRow;
import com.openrac.common.database.moderation.ReportDao;
import com.openrac.common.database.moderation.ReportRow;
import com.openrac.common.database.staff.StaffDao;
import com.openrac.common.database.staff.StaffPolicyDao;
import com.openrac.common.database.staff.StaffPolicyRow;
import com.openrac.common.net.packets.Packets;
import com.openrac.common.net.packets.model.OutgoingPacket;
import com.openrac.common.net.packets.model.party.GameResult;
import com.openrac.common.net.packets.model.web.WebOperation;
import com.openrac.common.net.packets.model.web.WebRequest;
import com.openrac.common.net.packets.values.ChatChannel;
import com.openrac.common.net.packets.values.ChatFormat;
import com.openrac.common.utils.Utils;
import com.openrac.hub.controllers.DirectoryController;
import com.openrac.hub.controllers.StatsController;
import com.openrac.hub.directory.Directory;
import com.openrac.server.controllers.EvidenceController;
import com.openrac.server.system.constants.ConnectionConstants;
import com.openrac.server.system.constants.RegionConstants;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Fills the demo with players, clans, staff, sanctions, reports and a few games.
 */

final class WebDemoData {
    private static final List<String> players = List.of("Nick", "Clank", "River", "Cedar", "Maple", "Moss", "Fern");
    private static final List<Role> staff = List.of(Role.OWNER, Role.ADMIN, Role.MODERATOR, Role.VIEWER); // Cedar, Maple, Moss, Fern.
    private static final int FIRST_STAFF_ACCOUNT = 4;
    private static final int ADMIN = 5; // Maple
    private static final int MODERATOR = 6; // Moss
    private static final int GAMES = 6;
    private static final long HOUR = Duration.ofHours(1).toMillis();
    private static final long DAY = Duration.ofDays(1).toMillis();
    private final Engine api;
    private final String password;
    private final long now = System.currentTimeMillis();

    /**
     * @param api The demo's API.
     * @param password Every player's password.
     */

    WebDemoData(Engine api, String password) {
        this.api = api;
        this.password = password;
    }

    /**
     * Writes everything, in memory only.
     */

    void insert() {
        Storage storage = api.getStorage();
        // Real accounts must never meet these passwords.
        if (!storage.isMemory()) throw new IllegalStateException("Demo requires ephemeral storage.");

        List<String> hashes = insertAccounts();
        createClans();
        storage.refreshImmediately();
        storage.getSql().transaction(sql -> {
            new StaffDao(sql).lock();
            insertProfiles(sql, hashes);
            insertStaff(sql);
            insertSanctions(sql);
            insertReports(sql);
            sql.update("UPDATE admin_settings SET max_players = 64 WHERE id = 1");
        });
        insertGames();
        api.getServices().getNetworkServices().getPolicy().refresh();
    }

    /**
     * @return Each player's password hash, in account order.
     */

    private List<String> insertAccounts() {
        Directory directory = DirectoryController.getDirectory();
        List<String> hashes = new ArrayList<>();

        for (String name : players) {
            String hash = Passwords.hash(password);
            hashes.add(hash);
            directory.web(new WebRequest(WebOperation.REGISTER, 0, 0, name, hash), now / 1000);
        }

        return hashes;
    }

    /**
     * Moves Nick and Clank onto launcher keys and gives each a clan.
     */

    private void createClans() {
        Directory directory = DirectoryController.getDirectory();
        long seconds = now / 1000;
        TestIdentity.nick().bind(directory, password, seconds);
        TestIdentity.nick().createClan(directory, "Fireflies,FIREF", seconds);
        TestIdentity.clank().bind(directory, password, seconds);
        TestIdentity.clank().createClan(directory, "Icebreakers,ICE", seconds);
    }

    /**
     * @param sql The API's database.
     * @param hashes Each player's password hash, in account order.
     */

    private void insertProfiles(Sql sql, List<String> hashes) {
        for (int i = 0; i < players.size(); i++) {
            sql.update("INSERT INTO web_credentials VALUES (?, ?)", i + 1, hashes.get(i));
            sql.update("INSERT INTO web_profiles VALUES (?, 'public', 'public', 'public', true, ?)", i + 1, "Practice squad " + (i + 1));
        }
    }

    /**
     * @param sql The API's database.
     */

    private void insertStaff(Sql sql) {
        for (int i = 0; i < staff.size(); i++) {
            int account = i + FIRST_STAFF_ACCOUNT;
            new StaffDao(sql).insert(account, staff.get(i).name(), now);
            new StaffPolicyDao(sql).insert(account, new StaffPolicyRow("", 0));
            new AuditDao(sql).insert(new AuditRow(StaffService.HOST, "GRANT", Integer.toString(account), staff.get(i).getWireName(), AuditRow.OK, "127.0.0.1"));
        }
    }

    /**
     * Mutes Nick, bans River and leaves Clank an expired mute.
     * @param sql The API's database.
     */

    private void insertSanctions(Sql sql) {
        MuteDao mutes = new MuteDao(sql);
        mutes.insert(new MuteRow(UUID.randomUUID().toString(), 1, true, false, "Repeated lobby messages", MODERATOR, now, now + HOUR, ""));
        mutes.insert(new MuteRow(UUID.randomUUID().toString(), 2, false, true, "Open microphone", MODERATOR, now - 2 * HOUR, now - HOUR, ""));
        new BanDao(sql).insert(new BanRow(UUID.randomUUID().toString(), BanTarget.ACCOUNT.name(), "3", "Unsporting play", ADMIN, now, now + DAY, null, ""));
    }

    /**
     * Files a report with a chat line for evidence, and one without any.
     * @param sql The API's database.
     */

    private void insertReports(Sql sql) {
        OutgoingPacket line = new OutgoingPacket(Packets.CHAT2.ordinal());
        line.writeInt(1);
        line.writeUnsignedByte(ChatChannel.PARTY.ordinal());
        line.writeUnsignedByte(ChatFormat.TEXT.ordinal());
        line.writeInt(1);
        line.writeBytes("Everyone leave this room".getBytes(StandardCharsets.UTF_8));
        String evidence = JsonUtils.toJson(List.of(EvidenceController.createRecord(line.toByteArray(), now - HOUR)));
        String scope = Utils.getScope(RegionConstants.REGION.name(), RegionConstants.SERVER_NAME, ConnectionConstants.PORT);
        ReportDao reports = new ReportDao(sql);
        reports.insert(new ReportRow(UUID.randomUUID().toString(), scope, 2, 1, 2, 1, "DEMO", "Repeated insults", now - HOUR, evidence, "demo-insults"));
        reports.insert(new ReportRow(UUID.randomUUID().toString(), scope, 1, 3, 1, 3, "DEMO", "Left the match", now - 2 * HOUR, "[]", "demo-leaver"));
    }

    /**
     * Reports six games in rotating modes.
     */

    private void insertGames() {
        for (int i = 0; i < GAMES; i++) {
            List<GameResult.Player> roster = new ArrayList<>();

            for (int j = 0; j < players.size(); j++)
                roster.add(new GameResult.Player(j + 1, players.get(j), j % 2, 10 + i + j, i + 3, (j + 1) * (i + 1), j % 2 == i % 2));

            StatsController.getMemory().insertGame("LOCAL", "Practice", new GameResult("rac3-60-1", "Round " + (i + 1), i % 3, 40 + i, 420, i % 2, roster));
        }
    }
}
