package com.openrac.api.service.history;

import com.openrac.api.database.Storage;
import com.openrac.api.model.message.moderation.BanResponse;
import com.openrac.api.model.message.players.ActivityResponse;
import com.openrac.api.model.message.players.LadderResponse;
import com.openrac.api.model.message.players.LoginResponse;
import com.openrac.api.model.message.players.NoteResponse;
import com.openrac.api.model.message.players.PlayerMuteResponse;
import com.openrac.api.model.message.players.ProfileResponse;
import com.openrac.api.model.message.players.TotalsResponse;
import com.openrac.api.model.message.staff.AuditResponse;
import com.openrac.api.net.http.ApiException;
import com.openrac.api.service.moderation.BanService;
import com.openrac.api.service.network.EventService;
import com.openrac.api.service.network.SessionService;
import com.openrac.api.service.staff.AuditService;
import com.openrac.api.system.constants.HistoryConstants;
import com.openrac.api.utils.GameNames;
import com.openrac.api.utils.TimeUtils;
import com.openrac.common.database.Sql;
import com.openrac.common.database.audit.AuditDao;
import com.openrac.common.database.history.MatchFilter;
import com.openrac.common.database.moderation.BanDao;
import com.openrac.common.database.moderation.MuteDao;
import com.openrac.common.database.players.IdentityLogDao;
import com.openrac.common.database.players.LoginDao;
import com.openrac.common.database.players.PlayerActivityDao;
import com.openrac.common.database.players.PlayerActivityRow;
import com.openrac.common.database.players.PlayerDao;
import com.openrac.common.database.players.PlayerNoteDao;
import com.openrac.common.database.players.PlayerRow;
import com.openrac.common.database.stats.StatsDao;
import com.openrac.common.net.packets.model.admin.AdminAction;

import java.util.ArrayList;
import java.util.List;

/**
 * Gathers everything staff may know about one player.
 */

public final class ProfileService {
    private final Storage storage;
    private final SessionService sessions;
    private final EventService events;
    private final MatchService matches;

    /**
     * @param storage Holds the player's stats.
     * @param sessions Knows where it plays right now.
     * @param events Knows its incidents.
     * @param matches Knows its matches.
     */

    public ProfileService(Storage storage, SessionService sessions, EventService events, MatchService matches) {
        this.storage = storage;
        this.sessions = sessions;
        this.events = events;
        this.matches = matches;
    }

    /**
     * @param sql The request's transaction.
     * @param account The player.
     * @return Its identity, activity, restrictions and results.
     */

    public ProfileResponse getProfile(Sql sql, long account) {
        PlayerRow player = new PlayerDao(sql).find(account);
        if (player == null) throw ApiException.missing();

        IdentityHistory identity = findIdentity(sql, player);
        List<ActivityResponse> activity = getActivity(sql, account);
        StatsDao stats = storage.getStats(sql);

        return new ProfileResponse(PlayerService.describe(player, activity.isEmpty() ? null : activity.getFirst().lastSeen()), getNames(player, identity),
                identity == null ? List.of() : identity.getKeys(), identity == null ? List.of() : identity.getEntries(), activity,
                sessions.getSessions(account), getNotes(sql, account), getBans(sql, player), getMutes(sql, account), getKicks(sql, account),
                events.getIncidents(sql, account), getTotals(stats, account), getLadders(stats, account), getLogins(sql, account),
                matches.getMatches(sql, MatchFilter.byAccount(account, System.currentTimeMillis()), HistoryConstants.PROFILE_MATCHES));
    }

    /**
     * @param sql The request's transaction.
     * @param player The player.
     * @return What the identity log says about it, or null without a key.
     */

    private static IdentityHistory findIdentity(Sql sql, PlayerRow player) {
        String playerKey = player.playerKey();
        // An older account never appeared in the log.
        if (playerKey == null) return null;

        return new IdentityHistory(playerKey, new IdentityLogDao(sql).findContaining(IdentityHistory.getMarker(playerKey)));
    }

    /**
     * @param player The player.
     * @param identity What the identity log says about it, or null.
     * @return Every name it had, including the one it has now.
     */

    private static List<String> getNames(PlayerRow player, IdentityHistory identity) {
        List<String> names = identity == null ? new ArrayList<>() : new ArrayList<>(identity.getNames());
        if (!names.contains(player.name())) names.add(player.name());

        return names;
    }

    /**
     * @param sql The request's transaction.
     * @param account The player.
     * @return Which discs, versions and mods it played with, the latest first.
     */

    private static List<ActivityResponse> getActivity(Sql sql, long account) {
        return new PlayerActivityDao(sql).findByAccount(account, HistoryConstants.PROFILE_ROWS).stream().map(ProfileService::describe).toList();
    }

    /**
     * @param activity One day's use of a disc, version and mod set.
     * @return It as staff see it.
     */

    private static ActivityResponse describe(PlayerActivityRow activity) {
        return new ActivityResponse(activity.disc(), GameNames.getDiscName(activity.disc()), activity.version(), activity.modSet(),
                GameNames.getModSetName(activity.modSet()), TimeUtils.toIso(activity.firstSeen()), TimeUtils.toIso(activity.lastSeen()));
    }

    /**
     * @param sql The request's transaction.
     * @param account The player.
     * @return What staff wrote about it, the latest first.
     */

    private static List<NoteResponse> getNotes(Sql sql, long account) {
        return new PlayerNoteDao(sql).findByAccount(account, HistoryConstants.PROFILE_ROWS).stream()
                .map(note -> new NoteResponse(note.actor(), TimeUtils.toIso(note.issued()), note.note())).toList();
    }

    /**
     * @param sql The request's transaction.
     * @param player The player.
     * @return Every ban that names it, the latest first.
     */

    private static List<BanResponse> getBans(Sql sql, PlayerRow player) {
        String playerKey = player.playerKey() == null ? "" : player.playerKey();
        return new BanDao(sql).findByPlayer(player.id(), playerKey, HistoryConstants.PROFILE_ROWS).stream().map(BanService::describe).toList();
    }

    /**
     * @param sql The request's transaction.
     * @param account The player.
     * @return Its mutes, the latest first.
     */

    private static List<PlayerMuteResponse> getMutes(Sql sql, long account) {
        return new MuteDao(sql).findByAccount(account, HistoryConstants.PROFILE_ROWS).stream()
                .map(mute -> new PlayerMuteResponse(mute.actor(), TimeUtils.toIso(mute.expires()), mute.chat(), mute.voice(), mute.reason())).toList();
    }

    /**
     * @param sql The request's transaction.
     * @param account The player.
     * @return Every kick staff made, the latest first.
     */

    private static List<AuditResponse> getKicks(Sql sql, long account) {
        return new AuditDao(sql).findSuccessful(Long.toString(account), AdminAction.KICK.name(), HistoryConstants.PROFILE_ROWS).stream()
                .map(AuditService::describe).toList();
    }

    /**
     * @param stats The hub's stats.
     * @param account The player.
     * @return Its totals in each game.
     */

    private static List<TotalsResponse> getTotals(StatsDao stats, long account) {
        return stats.findAllTotals(account).stream().map(row -> new TotalsResponse(row.family(), row.totals().games(), row.totals().wins(),
                row.totals().kills(), row.totals().deaths(), row.totals().score(), GameNames.getGameName(row.family()))).toList();
    }

    /**
     * @param stats The hub's stats.
     * @param account The player.
     * @return Its place on each game's own ladders.
     */

    private static List<LadderResponse> getLadders(StatsDao stats, long account) {
        return stats.findAllLadders(account).stream()
                .map(row -> new LadderResponse(row.family(), row.type(), row.stats(), GameNames.getGameName(row.family()))).toList();
    }

    /**
     * @param sql The request's transaction.
     * @param account The player.
     * @return Its hub sign-ins, or null when a memory hub keeps them to itself.
     */

    private List<LoginResponse> getLogins(Sql sql, long account) {
        if (storage.isMemory()) return null;

        return new LoginDao(sql).findByAccount(account, HistoryConstants.PROFILE_ROWS).stream()
                .map(login -> new LoginResponse(login.created().toString(), login.expires().toString())).toList();
    }
}
