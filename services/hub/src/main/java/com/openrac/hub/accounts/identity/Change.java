package com.openrac.hub.accounts.identity;

import com.openrac.identity.PlayerKeys;

import java.nio.charset.StandardCharsets;
import java.util.HexFormat;

/**
 * One owner or moderator instruction, signed independently of the ordering hub.
 */

public record Change(String root, long version, String action, String author, String value, String signed) {
    /**
     * Parses an immutable record and verifies its signature and work.
     * @param signed The exact wire text.
     * @return The record, still subject to authorization.
     */

    public static Change read(String signed) {
        require(signed.length() <= 1024, "invalid");
        String[] fields = signed.split(":", -1);

        require(fields.length == 8 && fields[0].equals("openrac-id-v1") && PlayerKeys.valid(fields[1]), "invalid");
        require(fields[2].matches("[1-9][0-9]{0,17}") && fields[6].matches("[0-9]{1,20}"), "invalid");
        String body = signed.substring(0, signed.lastIndexOf(':'));

        // Work binds each registration and claim to this exact account revision.
        if (fields[3].equals("start") || fields[3].equals("claim") || fields[3].equals("migrate"))
            require(PlayerKeys.hash(body).startsWith("000000"), "work");

        require(PlayerKeys.verify(fields[4], body, fields[7]), "signature");
        return new Change(fields[1], Long.parseLong(fields[2]), fields[3], fields[4], fields[5], signed);
    }

    /**
     * @param accepted Whether a protocol rule holds.
     * @param code Safe refusal code for the launcher.
     */

    static void require(boolean accepted, String code) {
        // Never echo untrusted fields into replies or logs.
        if (!accepted) throw new IllegalArgumentException(code);
    }

    /**
     * @return The printable text carried by a name or moderation record.
     */

    public String text() {
        return new String(HexFormat.of().parseHex(value), StandardCharsets.US_ASCII);
    }
}
