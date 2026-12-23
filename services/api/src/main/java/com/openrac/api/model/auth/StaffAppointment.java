package com.openrac.api.model.auth;

import com.openrac.api.model.message.staff.AppointmentResponse;
import com.openrac.api.net.http.ApiException;
import com.openrac.api.utils.TimeUtils;
import com.openrac.common.database.staff.StaffPolicyRow;

import java.util.List;

/**
 * Which servers a role covers, and until when.
 * @param scopes The server registrations, empty for the whole network.
 * @param expires When it ends in milliseconds since 1970, zero for never.
 */

public record StaffAppointment(List<String> scopes, long expires) {
    public static final StaffAppointment UNLIMITED = new StaffAppointment(List.of(), 0);

    private static final String SEPARATOR = ",";

    /**
     * @param scopes The stored registrations, comma separated, or null from before they existed.
     * @param expires When it ends, zero for never.
     * @return The appointment.
     */

    public static StaffAppointment parse(String scopes, long expires) {
        boolean everywhere = scopes == null || scopes.isEmpty();
        return new StaffAppointment(everywhere ? List.of() : List.of(scopes.split(SEPARATOR)), expires);
    }

    /**
     * @return Whether it covers the whole network.
     */

    public boolean isNetworkWide() {
        return scopes.isEmpty();
    }

    /**
     * @return Whether it covers the whole network and never ends.
     */

    public boolean isUnlimited() {
        return isNetworkWide() && expires == 0;
    }

    /**
     * Refuses the request when this appointment does not reach a server.
     * @param scope The server's registration, empty for the whole network.
     */

    public void require(String scope) {
        boolean ended = expires > 0 && System.currentTimeMillis() >= expires;
        if (ended || !isNetworkWide() && !scopes.contains(scope)) throw ApiException.forbidden();
    }

    /**
     * @return The registrations a sanction is stored for. One empty name stands for every server.
     */

    public List<String> getSanctionScopes() {
        return isNetworkWide() ? List.of("") : scopes;
    }

    /**
     * @return It as the database keeps it.
     */

    public StaffPolicyRow toRow() {
        return new StaffPolicyRow(String.join(SEPARATOR, scopes), expires);
    }

    /**
     * @return It as answers show it.
     */

    public AppointmentResponse toResponse() {
        return new AppointmentResponse(scopes, TimeUtils.toOptionalIso(expires));
    }
}
