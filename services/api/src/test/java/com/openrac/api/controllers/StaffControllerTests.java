package com.openrac.api.controllers;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.openrac.api.StaffGrants;
import com.openrac.api.StaffTestBase;
import com.openrac.api.model.auth.Role;
import com.openrac.api.model.auth.StaffAppointment;
import com.openrac.api.model.auth.StaffPrincipal;
import com.openrac.api.net.http.ApiException;
import com.openrac.api.utils.auth.Secrets;
import com.openrac.common.database.staff.StaffSessionDao;
import com.openrac.common.utils.auth.PlayerKeys;

import java.util.Map;

/**
 * Giving and taking staff roles.
 */

@DisplayName("Staff")
class StaffControllerTests extends StaffTestBase {
    private static final Map<String, Object> APPOINTMENT = Map.of("account", 2, "role", "admin");

    @BeforeEach
    void prepare() {
        connect();
    }

    @Test
    @DisplayName("Only an owner manages administrators, and nobody manages itself")
    void testHierarchy() {
        post("admins", APPOINTMENT);
        post("admins/2/totp/reset", Map.of("reason", "Re-enroll"));
        request(403, "POST", "admins/1/totp/reset", Map.of("reason", "Self"));

        setRole(Role.ADMIN);
        request(403, "POST", "admins/2/totp/reset", Map.of("reason", "Denied"));
        request(403, "POST", "admins", APPOINTMENT);
        request(403, "DELETE", "admins", Map.of("account", 2));

        setRole(Role.OWNER);
        request(403, "DELETE", "admins", Map.of("account", 1));
        StaffGrants.grant(storage, PLAYER, Role.OWNER);
        setRole(Role.ADMIN);
        request(403, "POST", "admins", Map.of("account", 2, "role", "viewer"));
    }

    @Test
    @DisplayName("Losing a role ends every session")
    void testRevocation() {
        post("admins", APPOINTMENT);
        new StaffSessionDao(sql).insert(PlayerKeys.hash(Secrets.createToken()), PLAYER, false, clock.millis());
        request(200, "DELETE", "admins", Map.of("account", 2));
        Assertions.assertEquals(0, count("SELECT count(*) FROM admin_sessions WHERE account_id = 2"));
    }

    @Test
    @DisplayName("The last owner stays")
    void testLastOwner() {
        StaffPrincipal other = new StaffPrincipal(PLAYER, "Player", Role.OWNER, "");
        ApiException refusal = Assertions.assertThrows(ApiException.class,
                () -> api.getServices().getStaffServices().getMembers().change(sql, other, OPERATOR, null, StaffAppointment.UNLIMITED));
        Assertions.assertEquals("LAST_OWNER", refusal.code);
    }
}
