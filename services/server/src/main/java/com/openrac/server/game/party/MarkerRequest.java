package com.openrac.server.game.party;

import com.openrac.common.net.packets.model.InputBuffer;
import com.openrac.common.system.constants.NetworkConstants;
import com.openrac.server.system.constants.MarkerConstants;

/**
 * One request to place or remove a map marker, as the client wrote it.
 * @param generation The marker generation the client was told of.
 * @param id The client's number for the marker, never zero.
 * @param flags The local player, the cancel bit and the kind.
 * @param point Where it points.
 */

public record MarkerRequest(int generation, int id, int flags, Point point) {
    /**
     * Reads a request.
     * @param payload The PING packet's payload.
     * @return The request, or null when it has the wrong size.
     */

    public static MarkerRequest read(InputBuffer payload) {
        // A request has one size; anything else is not one.
        if (payload.size() != NetworkConstants.MARKER_LENGTH) return null;

        return new MarkerRequest(payload.readInt(), payload.readUnsignedByte(), payload.readUnsignedByte(),
                new Point(payload.readUnsignedShort(), payload.readUnsignedShort(), payload.readUnsignedShort()));
    }

    /**
     * @return Whether the marker has a number and lies on the map.
     */

    boolean isValid() {
        return id != 0 && point.isOnMap();
    }

    /**
     * @return Whether the client asks for the marker to be removed.
     */

    boolean isCancel() {
        return (flags & NetworkConstants.MARKER_CANCEL) != 0;
    }

    /**
     * @return Which of the console's players placed it.
     */

    int getLocal() {
        return flags >> NetworkConstants.MARKER_LOCAL_SHIFT;
    }

    /**
     * @return The marker's kind bits.
     */

    int getKind() {
        return flags & NetworkConstants.MARKER_KIND_MASK;
    }

    /**
     * A place on the map, as the game rounds it.
     * @param x The x coordinate.
     * @param y The y coordinate.
     * @param z The z coordinate.
     */

    public record Point(int x, int y, int z) {
        /**
         * Compares two points. One world unit in any direction counts as the same spot, which
         * covers rounding edges.
         * @param other The other point.
         * @return Whether the two are the same spot.
         */

        boolean isNear(Point other) {
            long deltaX = x - other.x;
            long deltaY = y - other.y;
            long deltaZ = z - other.z;

            return deltaX * deltaX + deltaY * deltaY + deltaZ * deltaZ <= MarkerConstants.SAME_SPOT * MarkerConstants.SAME_SPOT;
        }

        /**
         * @return Whether no coordinate is past the edge of the map.
         */

        boolean isOnMap() {
            return Math.max(x, Math.max(y, z)) <= NetworkConstants.MAX_MARKER_COORDINATE;
        }
    }
}
