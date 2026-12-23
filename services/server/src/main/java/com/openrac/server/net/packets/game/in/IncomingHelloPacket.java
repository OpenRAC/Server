package com.openrac.server.net.packets.game.in;

import com.openrac.common.controllers.ModStateController;
import com.openrac.common.net.packets.model.InputBuffer;
import com.openrac.common.net.packets.model.events.EventKind;
import com.openrac.common.net.packets.model.hello.HelloDetails;
import com.openrac.common.system.constants.CapabilityConstants;
import com.openrac.server.controllers.GreetingController;
import com.openrac.server.controllers.TelemetryController;
import com.openrac.server.game.party.AdmissionRules;
import com.openrac.server.game.session.Greeting;
import com.openrac.server.net.Connection;
import com.openrac.server.net.packets.model.IncomingPacket;
import com.openrac.server.system.constants.IntegrityConstants;
import com.openrac.server.system.constants.SessionConstants;

/**
 * Reads the client's version and display name, and what it says it plays: its relay protocol,
 * build, disc and widest room, which newer clients add at the end.
 */

public class IncomingHelloPacket extends IncomingPacket {
    private final boolean requiresIntegrity;

    /**
     * Creates the packet; the greeting is the one packet that needs no session.
     */

    public IncomingHelloPacket() {
        this(IntegrityConstants.REQUIRE_INTEGRITY);
    }

    /**
     * Creates the packet with a given rule on game data checks.
     * @param requiresIntegrity Whether clients of the current protocol must check their data.
     */

    public IncomingHelloPacket(boolean requiresIntegrity) {
        super(false);
        this.requiresIntegrity = requiresIntegrity;
    }

    /**
     * Reads the greeting and opens the session.
     * @param connection The connection that said hello.
     * @param payload The hello packet's payload.
     */

    @Override
    public void handle(Connection connection, InputBuffer payload) {
        // One greeting per connection.
        if (connection.getSession() != null) {
            connection.reject("sent a second hello");
            return;
        }

        String version = payload.readString();
        String name = payload.readStrictString(SessionConstants.MAX_GREETING_NAME_BYTES).strip();
        HelloDetails details = HelloDetails.read(payload);
        boolean declaresMods = payload.size() > 0;

        // The check reads the client's mods and answers a modded one.
        if (!ModStateController.admit(connection.getChannel(), payload, details.features())) {
            TelemetryController.logEvent(EventKind.MOD_REFUSAL, null, null, "MODS", 0);
            return;
        }

        // Only clients that set the flag send an extension word.
        int extensions = (details.features() & CapabilityConstants.CLIENT_EXTENDED) != 0 ? payload.readInt() : 0;
        int allowed = Greeting.limitExtensions(extensions, details.features(), AdmissionRules.isSecure(connection.getChannel()));

        GreetingController.open(connection, new Greeting(version, name, details, allowed, declaresMods), requiresIntegrity);
    }
}
