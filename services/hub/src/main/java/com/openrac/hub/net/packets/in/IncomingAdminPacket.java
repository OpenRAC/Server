package com.openrac.hub.net.packets.in;

import io.netty.channel.Channel;
import io.netty.handler.ssl.SslHandler;

import com.openrac.hub.Background;
import com.openrac.hub.accounts.AccountController;
import com.openrac.hub.admin.AdminController;
import com.openrac.hub.net.Connection;
import com.openrac.hub.net.packets.model.IncomingPacket;
import com.openrac.identity.PlayerKeys;
import com.openrac.net.packets.model.Admin;
import com.openrac.net.packets.model.InputBuffer;
import com.openrac.net.packets.out.AdminPacket;

import java.nio.BufferUnderflowException;

/** Keeps signed administrator requests separate from untrusted telemetry. */

public final class IncomingAdminPacket extends IncomingPacket {
    /** BEGIN precedes identification on a new TLS channel. */

    public IncomingAdminPacket() {
        super(false);
    }

    /**
     * @param connection Peer sending a control message.
     * @param payload One frame.
     */

    @Override
    public void handle(Connection connection, InputBuffer payload) {
        Channel channel = connection.getChannel();
        SslHandler tls = channel.pipeline().get(SslHandler.class);
        // Legacy transport never carries administrative traffic.
        if (tls == null || !tls.handshakeFuture().isSuccess() || connection.isGuest() || !connection.fragments.take()) throw new BufferUnderflowException();

        Admin.Op op = AdminPacket.opcode(payload);
        try {
            if (connection.getServer() != null) region(connection, payload, op);
            else if (connection.admin) request(connection, payload, op);
            else authenticate(connection, payload, op);
        } catch (RuntimeException malformed) {
            connection.reject("sent an invalid administrative message");
        }
    }

    /** The hello deadline bounds this one-use signing challenge. */

    private void authenticate(Connection connection, InputBuffer payload, Admin.Op op) {
        if (op == Admin.Op.BEGIN && connection.challenge == null && payload.size() == 0) {
            connection.challenge = AdminController.nonce();
            connection.getChannel().writeAndFlush(new AdminPacket(Admin.Op.CHALLENGE, connection.challenge));
            return;
        }
        String challenge = connection.challenge;
        connection.challenge = null;
        String key = payload.readStrictString(64);
        String signature = payload.readStrictString(128);
        if (op != Admin.Op.PROOF || challenge == null || payload.size() != 0 || !AdminController.authorized(key)
                || !PlayerKeys.verify(key, Admin.DOMAIN + challenge, signature)) throw new BufferUnderflowException();

        connection.admin = true;
        AdminPacket ready = new AdminPacket(Admin.Op.READY, AccountController.directory().networkKey());
        ready.writeUnsignedByte(Admin.READY_REMOVE_NAME | Admin.READY_SOCIAL_ADDRESS);
        connection.getChannel().writeAndFlush(ready);
    }

    /** Only the API may request live details or initiate an action. */

    private void request(Connection connection, InputBuffer payload, Admin.Op op) {
        switch (op) {
            case REMOVE_NAME -> {
                Admin.RemoveName query = connection.adminReader.read(payload, Admin.RemoveName.class, 1024);
                if (query != null) Background.run(connection.getChannel(), () -> {
                    String status = AccountController.directory().removeName(query, System.currentTimeMillis() / 1000);
                    AdminPacket.send(connection.getChannel(), Admin.Op.RESPONSE, new Admin.Reply(0, status));
                });
            }
            case MENUS -> {
                Admin.MenuRequest query = connection.adminReader.read(payload, Admin.MenuRequest.class, 1024);
                // A fragmented request must be complete before lookup.
                if (query != null) AdminPacket.send(connection.getChannel(), Admin.Op.RESPONSE, AdminController.menus(query));
            }
            case WEB -> {
                Admin.WebRequest query = connection.adminReader.read(payload, Admin.WebRequest.class, 2048);
                // The directory serializes launcher approvals and website reservations.
                if (query != null) Background.run(connection.getChannel(), () -> {
                    Admin.WebReply result = AccountController.directory().web(query, System.currentTimeMillis() / 1000);
                    AdminPacket.send(connection.getChannel(), Admin.Op.RESPONSE, result);
                });
            }
            case SOCIAL -> {
                Admin.SocialRequest query = connection.adminReader.read(payload, Admin.SocialRequest.class, 1024);
                // Directory writes can touch several sealed homes and PostgreSQL.
                if (query != null) Background.run(connection.getChannel(), () -> {
                    Admin.SocialReply result = AccountController.directory().administer(query, System.currentTimeMillis() / 1000);
                    AdminPacket.send(connection.getChannel(), Admin.Op.RESPONSE, result);
                });
            }
            case DIRECTORY -> {
                if (payload.size() != 0) throw new BufferUnderflowException();

                AdminPacket.send(connection.getChannel(), Admin.Op.RESPONSE, AdminController.directory());
            }
            case SNAPSHOT -> {
                long after = payload.readLong();
                if (payload.size() != 0) throw new BufferUnderflowException();

                AdminPacket.send(connection.getChannel(), Admin.Op.RESPONSE, AdminController.snapshot(after));
            }
            case COMMAND -> {
                Admin.Command command = connection.adminReader.read(payload, Admin.Command.class, Admin.REPORT_BYTES);
                if (command != null) AdminController.execute(connection.getChannel(), command);
            }
            default -> throw new BufferUnderflowException();
        }
    }

    /** Only a registered reporting region can publish a sample or acknowledge. */

    private void region(Connection connection, InputBuffer payload, Admin.Op op) {
        if ((connection.getServer().getCapabilities() & Admin.TELEMETRY_V1) == 0) throw new BufferUnderflowException();

        switch (op) {
            case MENUS -> {
                Admin.Menus publication = connection.adminReader.read(payload, Admin.Menus.class, Admin.MENU_BYTES);
                // Bind the publication to the sender, never a supplied id.
                if (publication != null) connection.getServer().publish(publication);
            }
            case REPORT -> {
                Admin.Report sample = connection.adminReader.read(payload, Admin.Report.class, Admin.REPORT_BYTES);
                if (sample == null) return;

                if (!connection.reports.take()) throw new BufferUnderflowException();

                AdminController.accept(connection.getServer(), sample);
            }
            case GAME -> {
                Admin.GameAction action = connection.adminReader.read(payload, Admin.GameAction.class, Admin.GAME_ACTION_BYTES);
                if (action != null) AdminController.submit(connection.getServer(), action);
            }
            case ACK -> {
                Admin.Reply reply = connection.adminReader.read(payload, Admin.Reply.class, 1024);
                if (reply != null) AdminController.acknowledge(connection.getServer(), reply);
            }
            default -> throw new BufferUnderflowException();
        }
    }
}
