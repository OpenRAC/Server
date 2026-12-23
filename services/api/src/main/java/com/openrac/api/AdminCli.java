package com.openrac.api;

import com.openrac.hub.Constants;
import com.openrac.hub.database.Sql;
import com.openrac.system.Environment;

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
import java.util.Map;

/** Host-only role management. In memory mode a private local socket reaches the running store. */

public final class AdminCli {
    /** @param args grant account owner or list. */

    public static void main(String[] args) {
        Environment.load(new String[0]);
        try {
            String[] fields = validate(args);
            String answer;
            if (Constants.DATABASE_URL.isBlank()) answer = local(fields);
            else {
                try (Storage storage = new Storage()) {
                    answer = run(storage, fields);
                }
            }
            System.out.println(answer);
            if (!answer.equals("OK") && !answer.startsWith("ACCOUNT ")) System.exit(1);
        } catch (Exception failure) {
            System.err.println("Check hub storage, terminal access and usage: grant <account> owner or list.");
            System.exit(1);
        }
    }

    /**
     * @param args Host command and operands.
     * @return Fixed fields for local or database role management.
     */

    private static String[] validate(String[] args) {
        if (args.length == 1 && args[0].equals("list")) return new String[]{"list", "", "", ""};
        if (args.length == 3 && args[0].equals("grant") && args[2].equals("owner")) return new String[]{"grant", args[1], "owner", ""};

        throw Problem.invalid();
    }

    /**
     * @param storage Local or persistent role store.
     * @param fields Validated local command and operands.
     * @return An operator list or the audited outcome.
     */

    private static String run(Storage storage, String[] fields) {
        storage.refresh();
        Sql sql = storage.sql;
        String operation = fields[0];
        if (operation.equals("list")) {
            StringBuilder lines = new StringBuilder("ACCOUNT USERNAME ROLE");
            for (Map<String, Object> entry : Operators.list(sql))
                lines.append(System.lineSeparator()).append(entry.get("account")).append(" ").append(entry.get("username")).append(" ").append(entry.get("role"));
            return lines.toString();
        }
        String action = "GRANT";
        try {
            sql.transaction(tx -> {
                Operators.lock(tx);
                // The socket follows the same bootstrap rule as the CLI.
                if (!operation.equals("grant") || !fields[2].equals("owner") || !fields[3].isEmpty() ||
                        tx.queryOne("SELECT account_id FROM admin_roles WHERE role_name = 'OWNER' LIMIT 1", row -> row.getLong(1)) != null)
                    throw Problem.forbidden();

                long account = Operators.resolve(tx, fields[1]);
                Operators.change(tx, null, account, Role.OWNER, null, new Operators.Policy("", 0));
                storage.retain(tx, account);
                Operators.audit(tx, "HOST", action, Long.toString(account), fields[2], "OK", "LOCAL");
            });
            return "OK";
        } catch (Problem problem) {
            Operators.audit(sql, "HOST", action, fields[1], fields[2], problem.code, "LOCAL");
            return problem.code;
        }
    }

    /** @return Private service socket underneath the API identity directory. */

    private static Path path() {
        return Path.of(Environment.getString("TLS_DIRECTORY", "data/tls"), "api", "local", "roles.sock");
    }

    static String local(String[] fields) throws IOException {
        try (SocketChannel channel = SocketChannel.open(UnixDomainSocketAddress.of(path()))) {
            DataOutputStream output = new DataOutputStream(Channels.newOutputStream(channel));
            for (String field : fields) output.writeUTF(field);
            return new DataInputStream(Channels.newInputStream(channel)).readUTF();
        }
    }

    /** Only the service user may reach the in-memory role manager. */

    static AutoCloseable listen(Storage storage) throws IOException {
        Path socket = path();
        Files.createDirectories(socket.getParent());
        Files.setPosixFilePermissions(socket.getParent(), PosixFilePermissions.fromString("rwx------"));
        ServerSocketChannel server = ServerSocketChannel.open(StandardProtocolFamily.UNIX);
        server.bind(UnixDomainSocketAddress.of(socket));
        Thread.startVirtualThread(() -> {
            while (server.isOpen()) {
                try (SocketChannel channel = server.accept()) {
                    DataInputStream input = new DataInputStream(Channels.newInputStream(channel));
                    String[] fields = {input.readUTF(), input.readUTF(), input.readUTF(), input.readUTF()};
                    new DataOutputStream(Channels.newOutputStream(channel)).writeUTF(run(storage, fields));
                } catch (IOException | RuntimeException ignored) {
                    // A closed terminal cannot receive an error.
                }
            }
        });
        return () -> {
            server.close();
            Files.deleteIfExists(socket);
        };
    }
}
