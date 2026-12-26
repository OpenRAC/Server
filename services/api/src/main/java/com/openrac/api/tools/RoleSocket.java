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
import java.nio.file.attribute.AclEntry;
import java.nio.file.attribute.AclEntryFlag;
import java.nio.file.attribute.AclEntryPermission;
import java.nio.file.attribute.AclEntryType;
import java.nio.file.attribute.AclFileAttributeView;
import java.nio.file.attribute.PosixFileAttributeView;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.EnumSet;
import java.util.List;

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
        restrict(path.getParent());
        // A killed service leaves its socket behind, which blocks the next one.
        Files.deleteIfExists(path);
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
     * Leaves a folder, and what is created in it, to its owner alone.
     * @param folder The folder of the socket.
     */

    private static void restrict(Path folder) throws IOException {
        PosixFileAttributeView posix = Files.getFileAttributeView(folder, PosixFileAttributeView.class);

        // Windows has no POSIX permissions, only access lists.
        if (posix != null) {
            posix.setPermissions(PosixFilePermissions.fromString(OWNER_ONLY));
            return;
        }

        AclFileAttributeView access = Files.getFileAttributeView(folder, AclFileAttributeView.class);

        // Anybody who reaches the socket can name an owner.
        if (access == null) throw new IOException("The folder cannot be restricted to its owner");

        access.setAcl(List.of(AclEntry.newBuilder().setType(AclEntryType.ALLOW).setPrincipal(access.getOwner())
                .setPermissions(EnumSet.allOf(AclEntryPermission.class)).setFlags(AclEntryFlag.FILE_INHERIT, AclEntryFlag.DIRECTORY_INHERIT).build()));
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
