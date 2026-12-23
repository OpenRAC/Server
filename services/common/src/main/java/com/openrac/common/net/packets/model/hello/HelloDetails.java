package com.openrac.common.net.packets.model.hello;

import com.openrac.common.net.packets.model.InputBuffer;

/**
 * Optional HELLO fields after the display name, in wire order.
 * @param features Client capability bits, including the request for player keys.
 * @param protocol Relay protocol.
 * @param build Client build label.
 * @param region Disc region.
 * @param width Maximum supported room size.
 */

public record HelloDetails(int features, int protocol, String build, DiscRegion region, int width) {
    /**
     * Old clients can stop after the name or any complete field. The launcher sends only flags.
     * @param payload Remaining HELLO bytes.
     * @return The advertised capabilities and defaults for omitted fields.
     */

    public static HelloDetails read(InputBuffer payload) {
        // Each field is optional, so an exhausted payload takes the default.
        int features = payload.size() > 0 ? payload.readUnsignedByte() : 0;
        int protocol = payload.size() > 0 ? payload.readUnsignedShort() : 0;
        String build = payload.size() > 0 ? payload.readString() : "";
        DiscRegion region = payload.size() > 0 ? DiscRegion.get(payload.readUnsignedByte()) : DiscRegion.UNKNOWN;
        int width = payload.size() > 0 ? payload.readUnsignedByte() : 0;

        return new HelloDetails(features, protocol, build, region, width);
    }
}
