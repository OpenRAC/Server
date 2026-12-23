package com.openrac.api.tools;

import com.openrac.api.net.http.ApiException;
import com.openrac.common.system.constants.TlsConstants;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.net.StandardProtocolFamily;
import java.net.UnixDomainSocketAddress;
import java.nio.channels.Channels;
import java.nio.channels.ServerSocketChannel;
import java.nio.channels.SocketChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;

/**
 * Lets the host command reach a service that keeps everything in memory. Only the service's own user
 * can open the socket.
 */

public final class RoleSocket implements AutoCloseable {
    private static final String OWNER_ONLY = "rwx------";

    private final RoleManager roles;
    private final Path path = getPath();
    private final ServerSocketChannel server;

    /**
     * Starts listening.
     * @param roles Carries the commands out.
     */

    public RoleSocket(RoleManager roles) throws IOException {
        this.roles = roles;
        Files.createDirectories(path.getParent());
        Files.setPosixFilePermissions(path.getParent(), PosixFilePermissions.fromString(OWNER_ONLY));
        server = ServerSocketChannel.open(StandardProtocolFamily.UNIX);
        server.bind(UnixDomainSocketAddress.of(path));
        Thread.startVirtualThread(this::listen);
    }

    /**
     * Stops listening.
     */

    @Override
    public void close() throws IOException {
        server.close();
        Files.deleteIfExists(path);
    }

    /**
     * Sends a command to the running service.
     * @param command What the host asks.
     * @return The answer.
     */

    static String send(RoleCommand command) throws IOException {
        try (SocketChannel channel = SocketChannel.open(UnixDomainSocketAddress.of(getPath()))) {
            command.write(new DataOutputStream(Channels.newOutputStream(channel)));
            return new DataInputStream(Channels.newInputStream(channel)).readUTF();
        }
    }

    /**
     * Answers one command after another until the socket closes.
     */

    private void listen() {
        while (server.isOpen()) {
            try (SocketChannel channel = server.accept()) {
                String answer = answer(new DataInputStream(Channels.newInputStream(channel)));
                new DataOutputStream(Channels.newOutputStream(channel)).writeUTF(answer);
            } catch (IOException | RuntimeException ignored) {
                // A closed terminal cannot receive an error.
            }
        }
    }

    /**
     * @param input The command.
     * @return What to answer.
     */

    private String answer(DataInputStream input) throws IOException {
        try {
            return roles.run(RoleCommand.read(input));
        } catch (ApiException refused) {
            return refused.code;
        }
    }

    /**
     * @return Where both ends meet, under the API's own identity.
     */

    private static Path getPath() {
        return Path.of(TlsConstants.DIRECTORY, "api", "local", "roles.sock");
    }
}
