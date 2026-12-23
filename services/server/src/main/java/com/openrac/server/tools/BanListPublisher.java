package com.openrac.server.tools;

import com.google.gson.Gson;

import com.openrac.common.moderation.BanList;
import com.openrac.common.utils.auth.PlayerKeys;
import com.openrac.common.utils.auth.ServerKey;
import com.openrac.hub.directory.Change;
import com.openrac.server.system.constants.PublisherConstants;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.security.GeneralSecurityException;
import java.util.HexFormat;
import java.util.Locale;

/** Offline list publisher and signed name removal client. The private key stays in the operator's directory. */

public final class BanListPublisher {
    private BanListPublisher() {}

    /**
     * Creates an issuer, signs a release or submits a public removal.
     * @param args Command, private directory and operation arguments.
     * @throws IOException If a file or the hub fails.
     * @throws GeneralSecurityException If the key files hold no key.
     */

    public static void main(String[] args) throws IOException, GeneralSecurityException {
        // Every command works on the operator's folder.
        if (args.length < 2) throw new IllegalArgumentException("Use key, sign or remove followed by the key directory");

        Command command = Command.get(args[0]);

        // The rest differs by command.
        if (command == null || args.length != command.length) throw new IllegalArgumentException("Check the publishing arguments");

        Path folder = Path.of(args[1]);

        switch (command) {
            case KEY -> System.out.println(IssuerKey.create(folder).publicKey());
            case SIGN -> sign(folder, Path.of(args[2]), Path.of(args[3]));
            case REMOVE -> submitRemoval(folder, args[2], Integer.parseInt(args[3]), args[4], Long.parseLong(args[5]), args[6]);
        }
    }

    /**
     * Signs a draft into a new file.
     * @param folder The issuer's folder.
     * @param draft The unsigned list.
     * @param release The file to write, which must not exist yet.
     * @throws IOException If a file cannot be read or written.
     * @throws GeneralSecurityException If the key files hold no key.
     */

    private static void sign(Path folder, Path draft, Path release) throws IOException, GeneralSecurityException {
        String document = createRelease(IssuerKey.load(folder), Files.readString(draft));

        Files.writeString(release, document, StandardOpenOption.CREATE_NEW);
    }

    /**
     * Signs a removal, submits it and prints it.
     * @param folder The issuer's folder.
     * @param host The hub's name.
     * @param port The hub's port.
     * @param root The player key whose name goes.
     * @param version The next version of that player's record.
     * @param reason The public reason.
     * @throws IOException If the hub refuses.
     * @throws GeneralSecurityException If the key files hold no key.
     */

    private static void submitRemoval(Path folder, String host, int port, String root, long version, String reason) throws IOException, GeneralSecurityException {
        String signed = createRemoval(IssuerKey.load(folder), root, version, reason);

        try (RemovalClient client = new RemovalClient(host, port)) {
            client.submit(signed, version);
        }

        System.out.println(signed);
    }

    /**
     * Signs a ban list and verifies the result as a server would.
     * @param signer The issuer's key.
     * @param draft The unsigned list as JSON.
     * @return The signed document.
     */

    static String createRelease(ServerKey signer, String draft) {
        BanList list = new Gson().fromJson(draft, BanList.class);
        String document = list.sign(signer);

        BanList.verify(document, list.issuer(), signer.publicKey());

        return document;
    }

    /**
     * Signs the removal of a player's name and checks it as the directory would.
     * @param signer The issuer's key.
     * @param root The player key whose name goes.
     * @param version The next version of that player's record.
     * @param reason The public reason.
     * @return The signed change.
     */

    static String createRemoval(ServerKey signer, String root, long version, String reason) {
        // The directory stores the reason for everyone to read.
        if (!PlayerKeys.isValid(root) || version < 1 || !reason.matches(PublisherConstants.REASON_PATTERN) || reason.isBlank())
            throw new IllegalArgumentException("Invalid removal");

        String value = HexFormat.of().formatHex(reason.getBytes(StandardCharsets.US_ASCII));
        String body = "openrac-id-v1:" + root + ":" + version + ":remove:" + signer.publicKey() + ":" + value + ":0";

        return Change.read(body + ":" + signer.sign(body.getBytes(StandardCharsets.US_ASCII))).signed();
    }

    /** What the publisher can do, and how many arguments each command takes. */

    private enum Command {
        KEY(2),
        SIGN(4),
        REMOVE(7);

        private final int length;

        Command(int length) {
            this.length = length;
        }

        /**
         * @param name The command as typed.
         * @return The command, or null for an unknown one.
         */

        private static Command get(String name) {
            for (Command command : values())
                // Commands are typed in lower case.
                if (command.name().toLowerCase(Locale.ROOT).equals(name)) return command;

            return null;
        }
    }
}
