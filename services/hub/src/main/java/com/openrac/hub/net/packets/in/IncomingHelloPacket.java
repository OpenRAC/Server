package com.openrac.hub.net.packets.in;

import com.openrac.common.controllers.ModStateController;
import com.openrac.common.net.packets.Opcodes;
import com.openrac.common.net.packets.model.InputBuffer;
import com.openrac.common.net.packets.model.events.EventKind;
import com.openrac.common.net.packets.model.events.ServerEvent;
import com.openrac.common.net.packets.model.hello.HelloDetails;
import com.openrac.common.net.packets.out.HelloPacket;
import com.openrac.common.net.packets.out.UdpPacket;
import com.openrac.common.net.packets.out.UiPacket;
import com.openrac.common.system.constants.CapabilityConstants;
import com.openrac.common.utils.Utils;
import com.openrac.common.utils.auth.LoginProof;
import com.openrac.common.utils.auth.ServerKeys;
import com.openrac.common.utils.logger.Log;
import com.openrac.hub.controllers.PolicyController;
import com.openrac.hub.controllers.RankingController;
import com.openrac.hub.controllers.StatsController;
import com.openrac.hub.controllers.TelemetryController;
import com.openrac.hub.net.Connection;
import com.openrac.hub.net.packets.model.IncomingPacket;
import com.openrac.hub.system.constants.ConnectionConstants;

import java.util.concurrent.atomic.AtomicInteger;

/**
 * Greets a player's client: an id, and the bits of what the hub takes.
 */

public class IncomingHelloPacket extends IncomingPacket {
    private static final AtomicInteger nextGuestId = new AtomicInteger(1);

    /**
     * Creates the packet; a hello is how a client introduces itself.
     */

    public IncomingHelloPacket() {
        super(false);
    }

    /**
     * Marks the connection as a client and answers with its id and the hub's feature bits.
     * @param connection The connection that said hello.
     * @param payload The hello packet's payload.
     */

    @Override
    public void handle(Connection connection, InputBuffer payload) {
        // One introduction per connection.
        if (connection.isKnown()) {
            connection.reject("sent a second hello");
            return;
        }

        String version = payload.readString();
        String name = payload.readString().strip();

        // Blank or oversized fields only come from a broken client.
        if (!Utils.isValid(version, ConnectionConstants.MAX_VERSION_LENGTH) || !Utils.isValid(name, ConnectionConstants.MAX_NAME_LENGTH)) {
            connection.reject("sent an invalid hello");
            return;
        }

        // The hub reads the same trailer but admits every relay protocol.
        HelloDetails details = HelloDetails.read(payload);

        // Clients the admission policy refuses get no guest session.
        if (!PolicyController.admit(connection.getChannel())) return;

        // The API counts the clients whose mods are not allowed.
        if (!ModStateController.admit(connection.getChannel(), payload, details.features())) {
            TelemetryController.publish(0, new ServerEvent(EventKind.MOD_REFUSAL, "", 0, 0, "MODS", "HELLO", 1, 0, System.currentTimeMillis()));
            return;
        }

        int keys = LoginProof.feature(connection.getChannel(), ServerKeys.forChannel(connection.getChannel()), details.features());

        connection.setGuest(true);

        int id = nextGuestId.getAndIncrement();

        Log.info("Guest " + id + " (" + name + ", version " + version + ") connection=" + connection.getChannel().id().asShortText() + ".");
        greet(connection, id, keys);

        // Only opted-in key clients understand verified ladder reads.
        if (keys != 0 && RankingController.isActive() && isReadingRanking(details, payload))
            StatsController.offerRanking(connection.getChannel(), RankingController.getIndex());
    }

    /**
     * Answers with the client's id, the hub's features and the message of the day.
     * @param connection The client's connection.
     * @param id Its guest id.
     * @param keys The feature bit for player keys, or 0.
     */

    private static void greet(Connection connection, int id, int keys) {
        String motd = PolicyController.getPolicy().settings().motd();

        connection.getContext().write(new HelloPacket(id));

        // The hub takes no datagrams, so token and port are 0.
        connection.getContext().writeAndFlush(new UdpPacket(0, 0, CapabilityConstants.FEATURE_REGIONS | CapabilityConstants.FEATURE_SERVERS | keys, 0));

        // Most operators set none.
        if (!motd.isEmpty()) connection.getContext().writeAndFlush(new UiPacket(Opcodes.Ui.NOTICE, motd));
    }

    /**
     * @param details What the client says about itself.
     * @param payload The rest of the hello: the extension word, if there is one.
     * @return Whether it reads verified ladders.
     */

    private static boolean isReadingRanking(HelloDetails details, InputBuffer payload) {
        return (details.features() & CapabilityConstants.CLIENT_EXTENDED) != 0 && payload.size() == Integer.BYTES
                && (payload.readInt() & CapabilityConstants.EXT_RESULTS) != 0;
    }
}
