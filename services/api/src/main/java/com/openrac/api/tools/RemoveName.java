package com.openrac.api.tools;

import io.netty.channel.EventLoopGroup;
import io.netty.channel.MultiThreadIoEventLoopGroup;
import io.netty.channel.nio.NioIoHandler;

import com.openrac.api.net.hub.HubClient;
import com.openrac.api.system.constants.HubConstants;
import com.openrac.common.net.packets.model.players.NameRemoval;
import com.openrac.common.net.tls.ServerTls;
import com.openrac.common.system.Environment;

import java.util.concurrent.TimeUnit;

/**
 * The host's command for taking an offensive name away from its account.
 */

public final class RemoveName {
    private static final String ACCOUNT_PATTERN = "[1-9][0-9]{0,9}";
    private static final String NAME_PATTERN = "[ -~]{1,16}";
    private static final String REASON_PATTERN = "[ -~]{1,128}"; // The reason is published in the identity log.
    private static final String CONFIRMED = "OK";

    private RemoveName() {}

    /**
     * @param args The account's number, its exact name and the public reason.
     */

    public static void main(String[] args) {
        Environment.load(new String[0]);
        if (!isValid(args)) {
            System.err.println("Usage: scripts/remove-name.sh ACCOUNT CURRENT_NAME PUBLIC_REASON");
            System.exit(2);
        }
        String status = execute(new NameRemoval(Long.parseLong(args[0]), args[1], args[2]));
        System.out.println(status);
        if (!CONFIRMED.equals(status)) System.exit(1);
    }

    /**
     * Asks the hub, signed with the API's own key.
     * @param removal The name to take away.
     * @return OK, or why the hub refused.
     */

    public static String execute(NameRemoval removal) {
        EventLoopGroup group = new MultiThreadIoEventLoopGroup(1, NioIoHandler.newFactory());
        try {
            // In all mode the hub here has its own certificate.
            ServerTls localHub = HubConstants.LOCAL ? ServerTls.load("hub") : null;
            String address = HubConstants.LOCAL ? "127.0.0.1:" + HubConstants.LOCAL_PORT : HubConstants.ADDRESS;
            try (HubClient client = new HubClient(group, ServerTls.load("api").getIdentity(), ServerTls.hubClient(localHub), address)) {
                return client.removeName(removal);
            }
        } catch (RuntimeException failure) {
            return "No confirmation. Check the name and the API connection to the hub.";
        } finally {
            group.shutdownGracefully(0, 2, TimeUnit.SECONDS).syncUninterruptibly();
        }
    }

    /**
     * @param args What was typed.
     * @return Whether it can be a removal.
     */

    private static boolean isValid(String[] args) {
        return args.length == 3 && args[0].matches(ACCOUNT_PATTERN) && args[1].matches(NAME_PATTERN) && args[2].matches(REASON_PATTERN)
                && !args[2].isBlank();
    }
}
