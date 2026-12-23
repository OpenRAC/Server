package com.openrac.api;

import com.google.gson.JsonObject;

import com.openrac.api.controllers.ControllerRegistry;
import com.openrac.api.database.Storage;
import com.openrac.api.net.http.ApiResponse;
import com.openrac.api.net.http.HttpCall;
import com.openrac.api.net.http.Router;
import com.openrac.api.net.hub.HubLink;
import com.openrac.api.service.ServiceRegistry;
import com.openrac.api.worker.NetworkWorker;
import com.openrac.common.utils.auth.ServerKey;

import java.time.Clock;

/**
 * The API without its transport: every service and controller over one database and a stand-in hub.
 */

public final class TestApi {
    private static final String BASE32 = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567";
    private static final int SEED_BYTES = 20;
    private final ServiceRegistry services;
    private final Router router;
    private final NetworkWorker network;

    /**
     * @param storage The administrative database.
     * @param identity The API's own key.
     * @param hub A stand-in for the hub.
     * @param clock Tells the time to everything that expires.
     */

    public TestApi(Storage storage, ServerKey identity, HubLink hub, Clock clock) {
        services = new ServiceRegistry(storage, identity, hub, clock);
        router = ControllerRegistry.createRouter(services);
        network = new NetworkWorker(services);
    }

    /**
     * @param method The verb.
     * @param uri The request target.
     * @param ip The caller's address.
     * @param authorization The Authorization header.
     * @param administrative Whether the administrative header is present.
     * @param content The body.
     * @return The router's answer.
     */

    public ApiResponse handle(String method, String uri, String ip, String authorization, boolean administrative, String content) {
        return handle(method, uri, ip, authorization, administrative, content, "");
    }

    /**
     * @param method The verb.
     * @param uri The request target.
     * @param ip The caller's address.
     * @param authorization The Authorization header.
     * @param administrative Whether the administrative header is present.
     * @param content The body.
     * @param origin The Origin header.
     * @return The router's answer.
     */

    public ApiResponse handle(String method, String uri, String ip, String authorization, boolean administrative, String content, String origin) {
        return router.handle(new HttpCall(method, uri, ip, authorization, administrative, origin, content));
    }

    /**
     * Asks the hub once, as the API does on a timer.
     */

    public void poll() {
        network.run();
    }

    /**
     * @return The router, for tests that add a transport.
     */

    public Router getRouter() {
        return router;
    }

    /**
     * @return The services behind the controllers.
     */

    public ServiceRegistry getServices() {
        return services;
    }

    /**
     * Reads an authenticator's seed the way an authenticator app does.
     * @param login A staff sign-in that asks for enrollment.
     * @return The seed its codes derive from.
     */

    public static byte[] readSeed(JsonObject login) {
        String secret = login.get("provisioningUri").getAsString().split("secret=")[1].split("&")[0];
        byte[] seed = new byte[SEED_BYTES];
        int buffer = 0;
        int bits = 0;
        int index = 0;

        for (char symbol : secret.toCharArray()) {
            buffer = buffer << 5 | BASE32.indexOf(symbol);
            bits += 5;

            // Symbols carry five bits, so most bytes span two.
            if (bits >= 8) {
                bits -= 8;
                seed[index++] = (byte) (buffer >> bits);
            }
        }

        return seed;
    }
}
