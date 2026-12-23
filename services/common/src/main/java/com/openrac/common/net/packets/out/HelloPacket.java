package com.openrac.common.net.packets.out;

import com.openrac.common.net.packets.Packets;
import com.openrac.common.net.packets.model.OutgoingPacket;
import com.openrac.common.net.packets.model.hello.DiscRegion;

/**
 * The greeting that opens every connection. The client introduces itself, and the server answers
 * with the session id it assigned.
 */

public class HelloPacket extends OutgoingPacket {
    /**
     * Client to server: who is connecting.
     * @param version The client's version.
     * @param name The player's display name.
     */

    public HelloPacket(String version, String name) {
        super(Packets.HELLO.ordinal());

        writeString(version);
        writeString(name);
    }

    /**
     * Client to server: who is connecting, and what it can do.
     * @param version The client's version.
     * @param name The player's display name.
     * @param features The client's bits.
     */

    public HelloPacket(String version, String name, int features) {
        this(version, name);

        writeUnsignedByte(features);
    }

    /**
     * Client to server: who is connecting, what it can do, and what it plays, so a server can keep
     * builds that cannot play together apart.
     * @param version The client's version.
     * @param name The player's display name.
     * @param features The client's bits.
     * @param protocol The client's relay protocol, which every member of a party shares.
     * @param build The client's build, logged only.
     * @param region The disc the client plays.
     * @param width The most players a room of its game may hold.
     */

    public HelloPacket(String version, String name, int features, int protocol, String build, DiscRegion region, int width) {
        this(version, name, features);

        writeShort((short) protocol);
        writeString(build);
        writeUnsignedByte(region.ordinal());
        writeUnsignedByte(width);
    }

    /**
     * Server to client: the session id assigned to the connection.
     * @param sessionId The new session id.
     */

    public HelloPacket(int sessionId) {
        super(Packets.HELLO.ordinal());

        writeInt(sessionId);
    }
}
