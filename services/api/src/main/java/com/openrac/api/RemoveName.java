package com.openrac.api;

import io.netty.channel.EventLoopGroup;
import io.netty.channel.MultiThreadIoEventLoopGroup;
import io.netty.channel.nio.NioIoHandler;

import com.openrac.net.packets.model.Admin;
import com.openrac.net.tls.ServerTls;
import com.openrac.system.Environment;

import java.util.concurrent.TimeUnit;

/** Host command using the same authenticated TLS link as the administrative API. */
public final class RemoveName {
    /** @param args Account number, exact current spelling and public reason. */
    public static void main(String[] args) {
        Environment.load(new String[0]);
        if (args.length != 3 || !args[0].matches("[1-9][0-9]{0,9}") || !args[1].matches("[ -~]{1,16}")
                || !args[2].matches("[ -~]{1,128}") || args[2].isBlank()) {
            System.err.println("Usage: scripts/remove-name.sh ACCOUNT CURRENT_NAME PUBLIC_REASON");
            System.exit(2);
        }
        Admin.RemoveName removal = new Admin.RemoveName(Long.parseLong(args[0]), args[1], args[2]);
        String status = execute(removal);
        System.out.println(status);
        if (!"OK".equals(status)) System.exit(1);
    }

    /** Connect as the local API operator and wait for the hub's decision. */
    static String execute(Admin.RemoveName removal) {
        EventLoopGroup group = new MultiThreadIoEventLoopGroup(1, NioIoHandler.newFactory());
        String status;
        try {
            boolean local = Environment.getString("MODE", "").equalsIgnoreCase("all");
            String host = local ? "127.0.0.1:" + com.openrac.hub.Constants.PORT : Environment.getString("HUB_ADDRESS", "hub.openrac.dev:7177");
            try (AdminClient client = new AdminClient(group, ServerTls.load("api").getIdentity(),
                    ServerTls.hubClient(local ? ServerTls.load("hub") : null), host)) {
                status = client.removeName(removal);
            }
        } catch (RuntimeException failure) {
            status = "No confirmation. Check the name and the API connection to the hub.";
        } finally {
            group.shutdownGracefully(0, 2, TimeUnit.SECONDS).syncUninterruptibly();
        }
        return status;
    }
}
