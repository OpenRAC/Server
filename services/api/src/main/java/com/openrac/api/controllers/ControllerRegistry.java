package com.openrac.api.controllers;

import com.openrac.api.net.http.RouteTable;
import com.openrac.api.net.http.Router;
import com.openrac.api.net.http.StaffSessionAuthenticator;
import com.openrac.api.net.http.WebSessionAuthenticator;
import com.openrac.api.service.ServiceRegistry;
import com.openrac.api.service.history.HistoryServiceRegistry;
import com.openrac.api.service.moderation.ModerationServiceRegistry;
import com.openrac.api.service.network.EventService;
import com.openrac.api.service.network.NetworkServiceRegistry;
import com.openrac.api.service.staff.StaffServiceRegistry;
import com.openrac.api.service.web.WebServiceRegistry;

import java.util.List;
import java.util.stream.Stream;

/**
 * Lists every controller, and builds the router over what they declare.
 */

public final class ControllerRegistry {
    private ControllerRegistry() {}

    /**
     * @param services What the controllers call.
     * @return Every operation of the API.
     */

    public static RouteTable createRoutes(ServiceRegistry services) {
        NetworkServiceRegistry network = services.getNetworkServices();
        ChangeNotifier notifier = new ChangeNotifier(network.getPolicy(), network.getStream());
        RouteTable routes = new RouteTable();
        Stream.of(createStaffControllers(services.getStaffServices(), services.getWebsite(), notifier),
                createNetworkControllers(network, notifier),
                createModerationControllers(services.getModerationServices(), notifier),
                createHistoryControllers(services.getHistoryServices(), network.getEvents(), notifier),
                createWebsiteControllers(services.getWebsite()))
                .flatMap(List::stream).forEach(controller -> controller.register(routes));
        return routes;
    }

    /**
     * @param services What the controllers call.
     * @return The router over every operation.
     */

    public static Router createRouter(ServiceRegistry services) {
        StaffServiceRegistry operators = services.getStaffServices();
        StaffSessionAuthenticator staff = new StaffSessionAuthenticator(operators.getSessions(), operators.getAuthority(), operators.getAttempts());
        WebSessionAuthenticator website = new WebSessionAuthenticator(services.getWebsite().getSessions());
        return new Router(services.getStorage(), createRoutes(services), staff, website);
    }

    /**
     * @param services What the controllers call.
     * @param website Trades a website session for a staff session.
     * @param notifier Tells the servers and dashboards.
     * @return Who the operators are, what they did and what they decided for everyone.
     */

    private static List<Controller> createStaffControllers(StaffServiceRegistry services, WebServiceRegistry website, ChangeNotifier notifier) {
        return List.of(
                new StaffSignInController(services.getSignIns(), website.getSessions()),
                new StaffSessionController(services.getSessions(), notifier),
                new StaffController(services.getMembers(), notifier),
                new ServerRoleController(services.getServerRoles(), notifier),
                new SettingsController(services.getSettings(), notifier),
                new AuditController(services.getAudit()));
    }

    /**
     * @param services What the controllers call.
     * @param notifier Tells the servers and dashboards.
     * @return What goes on right now.
     */

    private static List<Controller> createNetworkControllers(NetworkServiceRegistry services, ChangeNotifier notifier) {
        return List.of(
                new HealthController(services.getHealth(), services.getMetrics()),
                new CatalogController(),
                new LiveController(services.getOverview(), services.getSessions()),
                new ServerController(services.getServers(), services.getMenus(), services.getCommands(), notifier),
                new RoomController(services.getRooms(), services.getCommands(), notifier));
    }

    /**
     * @param services What the controllers call.
     * @param notifier Tells the servers and dashboards.
     * @return What staff decide about players.
     */

    private static List<Controller> createModerationControllers(ModerationServiceRegistry services, ChangeNotifier notifier) {
        return List.of(
                new NoteController(services.getNotes(), notifier),
                new MuteController(services.getMutes(), notifier),
                new BanController(services.getBans(), notifier),
                new BanListController(services.getBanLists(), notifier),
                new ReportController(services.getReports(), services::getGameReports, notifier),
                new AppealController(services.getAppeals(), notifier),
                new ClanController(services.getClans(), notifier),
                new RecoveryController(services.getRecoveries(), notifier),
                new MirrorController(services.getMirrors()));
    }

    /**
     * @param services What the controllers call.
     * @param events Reads what servers reported.
     * @param notifier Tells the servers and dashboards.
     * @return What happened before.
     */

    private static List<Controller> createHistoryControllers(HistoryServiceRegistry services, EventService events, ChangeNotifier notifier) {
        return List.of(
                new PlayerController(services.getPlayers(), services.getProfiles()),
                new MatchController(services.getMatches()),
                new ResultController(services.getResults()),
                new RankingController(services.getRankings()),
                new AnalyticsController(services.getAnalytics()),
                new FairPlayController(events, services.getFairPlay(), notifier));
    }

    /**
     * @param services What the controllers call.
     * @return Everything players use themselves.
     */

    private static List<Controller> createWebsiteControllers(WebServiceRegistry services) {
        return List.of(
                new WebAuthController(services),
                new WebAccountController(services),
                new WebSocialController(services),
                new WebDirectoryController(services));
    }
}
