package com.openrac.api.model.request;

import com.openrac.api.net.http.ApiException;
import com.openrac.api.net.http.RequestBody;
import com.openrac.api.system.constants.LiveConstants;

/**
 * Names one room across the network.
 * @param server The server's registration.
 * @param code The room's code there.
 */

public record RoomAddress(long server, String code) {
    private static final String SEPARATOR = "-";

    /**
     * @param text A registration and a code, as the room lists spell them.
     * @return The address.
     */

    public static RoomAddress parse(String text) {
        String[] parts = text.split(SEPARATOR, -1);
        if (parts.length != 2 || !parts[1].matches(LiveConstants.ROOM_CODE_PATTERN)) throw ApiException.invalid();

        return new RoomAddress(RequestBody.parseId(parts[0]), parts[1]);
    }
}
