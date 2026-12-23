package com.openrac.api.net.http;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.openrac.api.SilentHub;
import com.openrac.api.controllers.ControllerRegistry;
import com.openrac.api.database.Storage;
import com.openrac.api.service.ServiceRegistry;
import com.openrac.common.utils.auth.TestKeys;

import java.time.Clock;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;

/**
 * Pins every staff operation to its path, permission, audit action and reach. The website, the
 * launcher and existing audit filters depend on each of them.
 */

@DisplayName("Route contract")
class RouteContractTests {
    /** Method, path, access, permission, audit action, and whether regional staff may use it. */

    private static final String CONTRACT = """
            GET /v1/health OPEN - HEALTH regional
            GET /v1/version OPEN - VERSION regional
            GET /metrics OPEN - METRICS regional
            POST /v1/auth/login STAFF_GUEST - AUTH_LOGIN global
            POST /v1/auth/totp STAFF_GUEST - AUTH_TOTP global
            POST /v1/auth/totp/setup STAFF_GUEST - AUTH_TOTP_SETUP global
            POST /v1/auth/web STAFF_GUEST - AUTH_WEB global
            GET /v1/auth/me STAFF - ME regional
            POST /v1/auth/logout STAFF - LOGOUT regional
            GET /v1/overview STAFF - OVERVIEW regional
            GET /v1/catalog STAFF - CATALOG regional
            GET /v1/servers STAFF - SERVERS regional
            GET /v1/servers/{} STAFF - SERVER regional
            GET /v1/servers/{}/ui STAFF READ SERVER_UI regional
            POST /v1/servers/{}/drain STAFF DRAIN DRAIN regional
            POST /v1/servers/{}/notice STAFF NOTICE NOTICE regional
            GET /v1/rooms STAFF - ROOMS regional
            GET /v1/rooms/{} STAFF - ROOM regional
            POST /v1/rooms/{}/close STAFF CLOSE_ROOM CLOSE_ROOM regional
            POST /v1/rooms/{}/members/{}/kick STAFF KICK KICK regional
            GET /v1/sessions/live STAFF - SESSIONS regional
            GET /v1/events/stream STAFF - STREAM regional
            GET /v1/players STAFF - PLAYERS regional
            GET /v1/players/{} STAFF - PLAYER regional
            POST /v1/players/{}/notes STAFF NOTES NOTES global
            POST /v1/players/{}/mute STAFF MUTE MUTE regional
            GET /v1/ban-lists STAFF READ BAN_LIST_SUBSCRIPTIONS regional
            POST /v1/ban-lists STAFF SETTINGS BAN_LIST_ADD global
            DELETE /v1/ban-lists/{} STAFF SETTINGS BAN_LIST_REMOVE global
            PATCH /v1/ban-lists/{} STAFF SETTINGS BAN_LIST_ROTATE global
            GET /v1/ban-lists/{}/status STAFF READ BAN_LIST_STATUS regional
            GET /v1/ban-lists/{}/preview STAFF READ BAN_LIST_PREVIEW regional
            GET /v1/ban-lists/{}/exceptions STAFF READ BAN_LIST_EXCEPTIONS regional
            POST /v1/ban-lists/{}/exceptions STAFF SETTINGS BAN_LIST_EXEMPT global
            DELETE /v1/ban-lists/{}/exceptions STAFF SETTINGS BAN_LIST_RESTORE global
            POST /v1/ban-list-revocations STAFF SETTINGS BAN_LIST_REVOKE global
            GET /v1/reports STAFF KICK REPORTS regional
            POST /v1/reports/{}/review STAFF PERSONAL_DATA REPORT_REVIEW regional
            GET /v1/appeals STAFF BAN APPEALS regional
            POST /v1/appeals STAFF BAN APPEAL global
            GET /v1/server-roles STAFF MANAGE_ADMINS SERVER_ROLES regional
            POST /v1/server-roles STAFF MANAGE_ADMINS SERVER_ROLE global
            GET /v1/bans STAFF - BANS regional
            POST /v1/bans STAFF BAN BAN regional
            DELETE /v1/bans/{} STAFF BAN UNBAN regional
            GET /v1/clans STAFF READ CLANS regional
            GET /v1/clans/{} STAFF READ CLAN regional
            POST /v1/clans/{}/moderate STAFF MODERATE_CLANS MODERATE_CLAN global
            GET /v1/recoveries STAFF READ RECOVERIES regional
            GET /v1/recoveries/{} STAFF READ RECOVERY regional
            POST /v1/recoveries/{}/cancel STAFF KEYS CANCEL_RECOVERY global
            GET /v1/mirrors STAFF READ MIRRORS regional
            GET /v1/signed-results STAFF READ SIGNED_RESULTS regional
            GET /v1/signed-results/{} STAFF READ SIGNED_RESULT regional
            GET /v1/signed-results/{}/receipts STAFF READ RESULT_RECEIPTS regional
            GET /v1/verified-rankings/{} STAFF READ VERIFIED_RANKING regional
            GET /v1/matches STAFF - MATCHES regional
            GET /v1/matches/{} STAFF - MATCH regional
            GET /v1/analytics/{} STAFF - ANALYTICS regional
            GET /v1/fairplay/events STAFF - FAIRPLAY regional
            GET /v1/fairplay/flags STAFF - FAIRPLAY_FLAGS regional
            GET /v1/fairplay/flags/{}/evidence STAFF - FAIRPLAY_EVIDENCE regional
            POST /v1/fairplay/flags/{}/review STAFF FAIRPLAY_REVIEW FAIRPLAY_REVIEW global
            GET /v1/audit STAFF - AUDIT regional
            GET /v1/admins STAFF MANAGE_MODERATORS ADMINS regional
            PUT /v1/admins STAFF MANAGE_MODERATORS GRANT global
            POST /v1/admins STAFF MANAGE_MODERATORS GRANT global
            DELETE /v1/admins STAFF MANAGE_MODERATORS REVOKE global
            GET /v1/admins/{}/history STAFF MANAGE_MODERATORS ROLE_HISTORY regional
            POST /v1/admins/{}/totp/reset STAFF KEYS RESET_TOTP global
            GET /v1/settings STAFF - SETTINGS regional
            PATCH /v1/settings STAFF SETTINGS UPDATE_SETTINGS global
            """;

    private final Storage storage = new Storage("", "", "");
    private ServiceRegistry services;

    @BeforeEach
    void prepare() throws Exception {
        services = new ServiceRegistry(storage, TestKeys.create(), new SilentHub(), Clock.systemUTC());
    }

    @AfterEach
    void release() {
        storage.close();
    }

    @Test
    @DisplayName("Every staff route keeps its path, permission, audit action and reach, and there are no others")
    void testStaffRoutes() {
        List<Route> routes = ControllerRegistry.createRoutes(services).getRoutes();
        Set<String> declared = routes.stream().filter(route -> !route.getAccess().isWebsite()).map(RouteContractTests::describe)
                .collect(Collectors.toCollection(TreeSet::new));
        Set<String> expected = CONTRACT.lines().collect(Collectors.toCollection(TreeSet::new));
        Assertions.assertEquals(String.join("\n", expected), String.join("\n", declared));
    }

    /**
     * @param route A declared route.
     * @return Its line of the contract.
     */

    private static String describe(Route route) {
        String permission = route.getPermission() == null ? "-" : route.getPermission().name();
        // A read never exercises global administration.
        String reach = route.isRegional() || !route.isMutation() ? "regional" : "global";
        return String.join(" ", route.getMethod().name(), route.getShape(), route.getAccess().name(), permission, route.getAction(), reach);
    }
}
