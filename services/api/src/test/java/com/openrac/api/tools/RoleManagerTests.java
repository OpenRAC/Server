package com.openrac.api.tools;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.openrac.api.StaffGrants;
import com.openrac.api.StaffTestBase;
import com.openrac.api.net.http.ApiException;

import java.util.List;

/**
 * What the host's role command does once it reaches the API.
 */

@DisplayName("Host role command")
class RoleManagerTests extends StaffTestBase {
    private RoleManager roles;

    @BeforeEach
    void prepare() {
        StaffGrants.revoke(storage, OPERATOR);
        roles = new RoleManager(storage, api.getServices().getStaffServices().getMembers());
    }

    @Test
    @DisplayName("The host names the first owner by name or number, and nobody after that")
    void testGrant() {
        Assertions.assertFalse(RoleManager.isSuccess(run("grant", "Nobody", "owner")));
        String granted = run("grant", "Player", "owner");
        Assertions.assertEquals("OK", granted);
        Assertions.assertTrue(RoleManager.isSuccess(granted));
        Assertions.assertEquals("FORBIDDEN", run("grant", "1", "owner"));

        Assertions.assertEquals(List.of("NOT_FOUND", "OK", "FORBIDDEN"),
                sql.queryAll("SELECT result FROM admin_audit WHERE actor = 'HOST' AND action = 'GRANT' ORDER BY id", row -> row.getString(1)));
        Assertions.assertEquals(1, count("SELECT count(*) FROM staff_history WHERE actor = 'HOST' AND account_id = 2 AND role_name = 'OWNER'"));

        StaffGrants.revoke(storage, PLAYER);
        Assertions.assertEquals("OK", run("grant", "1", "owner"));
    }

    @Test
    @DisplayName("The list names every operator with its role")
    void testList() {
        String empty = run("list");
        Assertions.assertTrue(RoleManager.isSuccess(empty));
        run("grant", "Operator", "owner");
        Assertions.assertEquals(empty + System.lineSeparator() + "1 Operator owner", run("list"));
    }

    @Test
    @DisplayName("The host gives no other role")
    void testUnknownCommands() {
        for (String[] typed : List.of(new String[]{"grant", "Operator", "admin"}, new String[]{"revoke", "Operator"}, new String[]{}))
            Assertions.assertThrows(ApiException.class, () -> RoleCommand.parse(typed));
    }

    /**
     * @param typed What the host types.
     * @return The answer.
     */

    private String run(String... typed) {
        return roles.run(RoleCommand.parse(typed));
    }
}
