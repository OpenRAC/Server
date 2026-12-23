package com.openrac.hub.net.packets.in;

import com.openrac.net.packets.out.UiPacket;
import com.openrac.net.packets.model.Admin;
import com.openrac.hub.admin.AdminController;
import com.openrac.hub.Constants;
import com.openrac.hub.net.Connection;
import com.openrac.hub.net.packets.model.IncomingPacket;
import com.openrac.identity.Login;
import com.openrac.identity.ServerKeys;
import com.openrac.hub.indexer.Ingest;
import com.openrac.hub.stats.StatsController;
import com.openrac.net.NetworkConstants;
import com.openrac.net.packets.Opcodes;
import com.openrac.net.packets.model.AdmissionPolicy;
import com.openrac.net.packets.model.HelloDetails;
import com.openrac.net.packets.model.InputBuffer;
import com.openrac.net.packets.out.HelloPacket;
import com.openrac.net.packets.out.UdpPacket;
import com.openrac.utils.Utils;
import com.openrac.utils.logger.Log;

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
        if (!Utils.isValid(version, Constants.MAX_VERSION_LENGTH) || !Utils.isValid(name, Constants.MAX_NAME_LENGTH)) {
            connection.reject("sent an invalid hello");
            return;
        }

        // The hub reads the same trailer but admits every relay protocol.
        HelloDetails details = HelloDetails.read(payload);

        // Clients the admission policy refuses get no guest session.
        if (!AdminController.admit(connection.getChannel())) return;

        if (!AdmissionPolicy.admit(connection.getChannel(), payload, details.features())) {
            AdminController.publish(0, new Admin.Event(Admin.Kind.MOD_REFUSAL, "", 0, 0, "MODS", "HELLO", 1, 0, System.currentTimeMillis()));
            return;
        }
        int keys = Login.feature(connection.getChannel(), ServerKeys.forChannel(connection.getChannel()), details.features());

        connection.setGuest(true);

        int id = nextGuestId.getAndIncrement();

        Log.info("Guest " + id + " (" + name + ", version " + version + ") connection=" + connection.getChannel().id().asShortText() + ".");

        connection.getContext().write(new HelloPacket(id));

        // The hub takes no datagrams, so token and port are 0.
        connection.getContext().writeAndFlush(new UdpPacket(0, 0, NetworkConstants.FEATURE_REGIONS | NetworkConstants.FEATURE_SERVERS | keys, 0));
        String motd = AdminController.policy().settings().motd();
        if (!motd.isEmpty()) connection.getContext().writeAndFlush(new UiPacket(Opcodes.Ui.NOTICE, motd));

        Ingest index = Ingest.current();
        // Only opted-in key clients understand verified ladder reads.
        if (keys != 0 && index != null && (details.features() & NetworkConstants.CLIENT_EXTENDED) != 0
                && payload.size() == 4 && (payload.readInt() & Opcodes.EXT_RESULTS) != 0)
            StatsController.verified(connection.getChannel(), index);
    }
}
