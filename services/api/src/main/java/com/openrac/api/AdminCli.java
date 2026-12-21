package com.openrac.api;

import at.favre.lib.crypto.bcrypt.BCrypt;

import com.openrac.hub.Constants;
import com.openrac.hub.database.Sql;
import com.openrac.net.packets.model.Roles;
import com.openrac.system.Environment;

import java.io.Console;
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
import java.util.Arrays;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** Host-only role management. In memory mode a private local socket reaches the running store. */

public final class AdminCli {
    /** @param args grant account role, revoke account or list. */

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
            if (answer.equals("HOST_PASSWORD_REQUIRED")) {
                Console console = System.console();
                if (console == null) throw new IllegalArgumentException("Interactive terminal required.");

                char[] password = console.readPassword("Set a separate admin password for this key-only account (12-32 characters) ");
                if (password == null || password.length < 12 || password.length > 32) throw Problem.invalid();

                try {
                    fields[3] = BCrypt.withDefaults().hashToString(Constants.PASSWORD_COST, password);
                } finally {
                    Arrays.fill(password, (char) 0);
                }
                if (Constants.DATABASE_URL.isBlank()) answer = local(fields);
                else try (Storage storage = new Storage()) {
                    answer = run(storage, fields);
                }
            }
            System.out.println(answer);
            if (!answer.equals("OK") && !answer.startsWith("ACCOUNT ")) System.exit(1);
        } catch (Exception failure) {
            System.err.println("Check hub storage, terminal access and usage: grant <account> <role>, revoke <account>, list, server-role <account> <scope> <owner|admin|player>.");
            System.exit(1);
        }
    }

    /**
     * @param args Host command and operands.
     * @return Fixed fields for local or database role management.
     */

    private static String[] validate(String[] args) {
        if (args.length == 1 && args[0].equals("list")) return new String[]{"list", "", "", ""};
        if (args.length == 2 && args[0].equals("revoke")) return new String[]{"revoke", args[1], "", ""};
        if (args.length == 3 && args[0].equals("grant")) return new String[]{"grant", args[1], Role.parse(args[2]).wire(), ""};

        if (args.length == 4 && args[0].equals("server-role") && Set.of("owner", "admin", "player").contains(args[3]))
            return new String[]{"server-role", args[1], args[2], args[3]};
        throw Problem.invalid();
    }

    /**
     * @param storage Local or persistent role store.
     * @param fields Validated command and optional bcrypt hash.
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
        String action = operation.equals("server-role") ? "SERVER_ROLE" : operation.equals("grant") ? "GRANT" : "REVOKE";
        try {
            sql.transaction(tx -> {
                Operators.lock(tx);
                long account = Operators.resolve(tx, fields[1]);
                if (operation.equals("server-role")) {
                    Roles role = Roles.valueOf(fields[3].toUpperCase(Locale.ROOT));
                    AdminService.assign(tx, fields[2], account, role);
                    Operators.audit(tx, "HOST", "SERVER_ROLE", fields[2] + "/" + account, role.name(), "OK", "LOCAL");
                    return;
                }
                Role role = operation.equals("grant") ? Role.parse(fields[2]) : null;
                Operators.change(tx, null, account, role, fields[3].isEmpty() ? null : fields[3]);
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
