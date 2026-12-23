package com.openrac.api.net.http;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.openrac.api.StaffTestBase;
import com.openrac.api.model.auth.Role;

/**
 * Who sees players' addresses, and what is recorded when somebody does.
 */

@DisplayName("Personal data")
class PersonalDataTests extends StaffTestBase {
    private static final String MASKED = "MASKED";
    private static final String REVEALED_SESSIONS = "sessions/live?reveal=true";

    @Test
    @DisplayName("Addresses stay masked and unaudited until a privileged reader asks for them")
    void testReveal() {
        connect();
        int before = countReveals();
        Assertions.assertEquals(MASKED, getAddress("sessions/live"));
        get("servers");
        Assertions.assertEquals(before, countReveals());
        Assertions.assertNotEquals(MASKED, getAddress(REVEALED_SESSIONS));
        Assertions.assertEquals(before + 1, countReveals());

        setRole(Role.VIEWER);
        Assertions.assertEquals(MASKED, getAddress(REVEALED_SESSIONS));
        Assertions.assertEquals(MASKED, get("servers/1").get("host").getAsString());
        Assertions.assertEquals(before + 1, countReveals());
        request(422, "GET", "sessions/live?reveal=false", null);
    }

    /**
     * @param path A list of sessions.
     * @return The first one's address as shown.
     */

    private String getAddress(String path) {
        return getItem(path, 0).get("ip").getAsString();
    }

    /**
     * @return How often the audit says somebody looked.
     */

    private int countReveals() {
        return count("SELECT count(*) FROM admin_audit WHERE action = 'REVEAL'");
    }
}
