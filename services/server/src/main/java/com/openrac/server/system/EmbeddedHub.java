package com.openrac.server.system;

import com.openrac.common.net.tls.ServerTls;
import com.openrac.common.system.constants.NetworkConstants;
import com.openrac.common.utils.auth.ServerKeys;
import com.openrac.hub.Engine;
import com.openrac.hub.controllers.ReplicaController;
import com.openrac.server.game.session.NameFeed;
import com.openrac.server.game.session.NameReplica;
import com.openrac.server.system.constants.Constants;

/** The hub that "all" mode runs beside the region that registers with it. */

final class EmbeddedHub {
    private Engine engine; // Null until it started.

    /**
     * Starts the hub, which trusts this process's own region.
     * @param host The address to listen on.
     * @param region The region's certificate.
     * @throws InterruptedException If binding the port is interrupted.
     */

    void start(String host, ServerTls region) throws InterruptedException {
        ServerTls authority = ServerTls.load("hub");

        // An official build must not run a hub players' games would refuse.
        if (Constants.OFFICIAL) NameReplica.requireOfficialKey(ServerKeys.resolve(authority.getIdentity()).publicKey());

        engine = new Engine(authority);
        engine.trustLocal(ServerKeys.resolve(region.getIdentity()).publicKey());
        ReplicaController.setListener(NameFeed::announce);
        engine.start(host, NetworkConstants.HUB_PORT);
    }

    /**
     * Stops the hub, if it started.
     */

    void stop() {
        // Every other mode never starts one.
        if (engine != null) engine.stop();
    }

    /**
     * @return The hub's certificate, or null while it is not running.
     */

    ServerTls getTls() {
        return engine == null ? null : engine.getTls();
    }
}
