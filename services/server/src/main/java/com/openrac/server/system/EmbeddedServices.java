package com.openrac.server.system;

import com.openrac.api.Engine;
import com.openrac.common.net.tls.ServerTls;
import com.openrac.common.utils.Utils;
import com.openrac.hub.controllers.CredentialController;
import com.openrac.server.controllers.HubController;
import com.openrac.server.game.moderation.ServerModeration;
import com.openrac.server.system.constants.ConnectionConstants;
import com.openrac.server.system.constants.RegionConstants;

/**
 * The hub and the API that "all" mode runs in the server's own process. The region registers with
 * that hub over the network like any other, on trusted keys.
 */

public final class EmbeddedServices {
    private final EmbeddedHub hub = new EmbeddedHub();
    private Engine api; // Null until it started.

    /**
     * Runs the API alone, with a main of its own.
     * @param args The command line arguments.
     * @throws InterruptedException If binding the port is interrupted.
     */

    public static void runApi(String[] args) throws InterruptedException {
        Engine.main(args);
    }

    /**
     * Starts the hub, then the API that manages it.
     * @param host The address the hub listens on.
     * @param region The certificate of this process's own region.
     * @throws InterruptedException If binding a port is interrupted.
     */

    public void start(String host, ServerTls region) throws InterruptedException {
        hub.start(host, region);

        ServerTls identity = ServerTls.load("api");

        HubController.setLocalCredential(CredentialController.trustLocal(identity.getIdentity().publicKey()));

        api = new Engine(identity, hub.getTls(), HubController.getAddress(Mode.ALL));

        // Reports in the game and on the website share one queue.
        String scope = Utils.getScope(RegionConstants.REGION.name(), RegionConstants.SERVER_NAME, ConnectionConstants.PORT);

        ServerModeration.local.attachQueue(decision -> api.gameReports(scope, decision));
        api.start();
    }

    /**
     * Stops both, the API first since it needs the hub.
     */

    public void stop() {
        // The API is missing when the start failed half-way.
        if (api != null) {
            ServerModeration.local.detachQueue();
            api.close();
        }

        hub.stop();
    }

    /**
     * @return The API, or null while it is not running.
     */

    public Engine getApi() {
        return api;
    }

    /**
     * @return The hub's certificate, or null while it is not running.
     */

    public ServerTls getHubTls() {
        return hub.getTls();
    }
}
