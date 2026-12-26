package com.openrac.server.net.packets.hub.in;

import io.netty.channel.ChannelHandlerContext;

import com.openrac.common.net.packets.Opcodes;
import com.openrac.common.net.packets.model.InputBuffer;
import com.openrac.common.net.packets.model.RoutedPacket;
import com.openrac.common.system.constants.AdminConstants;
import com.openrac.common.system.constants.ResultConstants;
import com.openrac.common.utils.logger.Log;
import com.openrac.server.controllers.HubController;
import com.openrac.server.controllers.TokenController;
import com.openrac.server.game.match.ResultOutbox;
import com.openrac.server.game.session.NameFeed;
import com.openrac.server.system.constants.MatchConstants;

/**
 * What the hub says on the link: that this server is listed, and whose session a token is.
 */

public class IncomingHubPacket extends RoutedPacket<ChannelHandlerContext> {
    /**
     * Creates the packet; the link is the server's own, so it needs no introduction or limit.
     */

    public IncomingHubPacket() {
        super(false);
    }

    /**
     * Reads the opcode and runs it.
     * @param connection The link to the hub.
     * @param payload The hub packet's payload.
     */

    @Override
    public void handle(ChannelHandlerContext connection, InputBuffer payload) {
        Opcodes.Hub opcode = Opcodes.Hub.get(payload.readUnsignedByte());

        switch (opcode) {
            case REGISTERED -> handleRegistered(connection, payload);
            case VERIFIED -> handleVerified(payload);
            case NAME_SNAPSHOT -> NameFeed.receiveSnapshot(connection.channel(), payload);
            case NAMES -> NameFeed.receivePage(connection.channel(), payload);
            case NAMES_CHANGED -> NameFeed.refresh(connection.channel());
            // An opcode the hub should never send means a broken link.
            case null, default -> connection.close();
        }
    }

    /**
     * Sets the link up once the hub has listed this server.
     * @param connection The link to the hub.
     * @param payload The REGISTERED payload after its opcode.
     */

    private void handleRegistered(ChannelHandlerContext connection, InputBuffer payload) {
        Log.notice("Listed by the hub as server " + payload.readInt() + ".");

        // An older hub returns only the registration id.
        int extensions = payload.size() >= Integer.BYTES ? payload.readInt() : 0;
        boolean ranked = payload.size() == 1 && payload.readUnsignedByte() == ResultConstants.RESULT_SCHEMA;
        ResultOutbox results = ResultOutbox.getCurrent();

        HubController.negotiate(connection.channel(), extensions);

        // The hub keeps signed results of the same version.
        if (ranked && results != null) results.connect(MatchConstants.HUB_ACCOUNT, null, connection.channel());

        NameFeed.subscribe(connection.channel(), (extensions & AdminConstants.NAME_SNAPSHOT) != 0);
    }

    /**
     * Passes the hub's answer to the player that waits on it.
     * @param payload The VERIFIED payload after its opcode.
     */

    private void handleVerified(InputBuffer payload) {
        int request = payload.readInt();
        long accountId = payload.readLong();
        String name = payload.readString();

        TokenController.complete(request, accountId, name);
    }
}
