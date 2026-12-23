package com.openrac.api.service.moderation;

import com.openrac.api.database.Storage;
import com.openrac.api.net.hub.HubLink;
import com.openrac.api.service.ReportService;
import com.openrac.api.service.staff.AuthorityService;
import com.openrac.api.service.staff.StaffServiceRegistry;

/**
 * Builds the services that decide about players, clans and their claims.
 */

public final class ModerationServiceRegistry {
    private final NoteService notes;
    private final MuteService mutes;
    private final BanService bans;
    private final BanListService banLists = new BanListService();
    private final AppealService appeals = new AppealService();
    private final ReportReviewService reports;
    private final GameActionService gameActions;
    private final ClanService clans;
    private final RecoveryService recoveries;
    private final MirrorService mirrors;
    private volatile ReportService gameReports; // Null without a game server in this process.

    /**
     * @param storage The administrative database.
     * @param hub The authenticated link to the hub.
     * @param staff Knows the operators who decide.
     */

    public ModerationServiceRegistry(Storage storage, HubLink hub, StaffServiceRegistry staff) {
        AuthorityService authority = staff.getAuthority();
        notes = new NoteService(authority);
        mutes = new MuteService(authority);
        bans = new BanService(storage, authority);
        reports = new ReportReviewService(authority);
        gameActions = new GameActionService(authority, staff.getServerRoles());

        SocialHubService social = new SocialHubService(hub);
        clans = new ClanService(social, authority);
        recoveries = new RecoveryService(social);
        mirrors = new MirrorService(social);
    }

    /**
     * @return The service that keeps notes about players.
     */

    public NoteService getNotes() {
        return notes;
    }

    /**
     * @return The service that silences players.
     */

    public MuteService getMutes() {
        return mutes;
    }

    /**
     * @return The service that bans players.
     */

    public BanService getBans() {
        return bans;
    }

    /**
     * @return The service that subscribes to the ban lists of other communities.
     */

    public BanListService getBanLists() {
        return banLists;
    }

    /**
     * @return The service that decides appeals.
     */

    public AppealService getAppeals() {
        return appeals;
    }

    /**
     * @return The service that decides reports.
     */

    public ReportReviewService getReports() {
        return reports;
    }

    /**
     * @return The service that decides what players ask for in the game.
     */

    public GameActionService getGameActions() {
        return gameActions;
    }

    /**
     * @return The service that moderates clans.
     */

    public ClanService getClans() {
        return clans;
    }

    /**
     * @return The service that cancels account recoveries.
     */

    public RecoveryService getRecoveries() {
        return recoveries;
    }

    /**
     * @return The service that lists the mirrors of the name directory.
     */

    public MirrorService getMirrors() {
        return mirrors;
    }

    /**
     * @return The queue of reports it shares with the game server, or null.
     */

    public ReportService getGameReports() {
        return gameReports;
    }

    /**
     * @param gameReports The queue of the game server in this process.
     */

    public void setGameReports(ReportService gameReports) {
        this.gameReports = gameReports;
    }
}
