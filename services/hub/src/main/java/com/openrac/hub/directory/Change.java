package com.openrac.hub.directory;

import com.openrac.common.utils.auth.PlayerKeys;
import com.openrac.common.utils.auth.ServerKey;
import com.openrac.hub.model.Refusal;
import com.openrac.hub.system.constants.DirectoryConstants;

import java.nio.charset.StandardCharsets;
import java.util.HexFormat;

/**
 * One owner or moderator instruction, signed independently of the ordering hub.
 * @param root The identity it changes.
 * @param version The revision it creates.
 * @param action What it does.
 * @param author The key that signed it.
 * @param value The action's argument: a device key or hex text.
 * @param signed The exact wire text.
 */

public record Change(String root, long version, ChangeAction action, String author, String value, String signed) {
    /**
     * Parses an immutable record and verifies its signature and work.
     * @param signed The exact wire text.
     * @return The record, still subject to authorization.
     */

    public static Change read(String signed) {
        Refusal.INVALID.unless(signed.length() <= DirectoryConstants.MAX_CHANGE_LENGTH);
        String[] fields = signed.split(":", -1);

        Refusal.INVALID.unless(fields.length == 8 && fields[0].equals(DirectoryConstants.CHANGE_DOMAIN) && PlayerKeys.isValid(fields[1]));
        Refusal.INVALID.unless(fields[2].matches("[1-9][0-9]{0,17}") && fields[6].matches("[0-9]{1,20}"));
        String body = signed.substring(0, signed.lastIndexOf(':'));
        ChangeAction action = ChangeAction.get(fields[3]);

        // Work binds each registration and claim to this exact account revision.
        if (action.isWorkRequired()) Refusal.WORK.unless(PlayerKeys.hash(body).startsWith(DirectoryConstants.WORK_PREFIX));

        Refusal.SIGNATURE.unless(PlayerKeys.verify(fields[4], body, fields[7]));

        return new Change(fields[1], Long.parseLong(fields[2]), action, fields[4], fields[5], signed);
    }

    /**
     * Signs an instruction, for the authorities that need no work.
     * @param signer The author's key.
     * @param root The identity it changes.
     * @param version The revision it creates.
     * @param action What it does.
     * @param value The action's argument.
     * @return The record.
     */

    public static Change sign(ServerKey signer, String root, long version, ChangeAction action, String value) {
        String body = String.join(":", DirectoryConstants.CHANGE_DOMAIN, root, Long.toString(version), action.getCode(), signer.publicKey(), value, "0");

        return read(body + ":" + signer.sign(body.getBytes(StandardCharsets.UTF_8)));
    }

    /**
     * @return The printable text carried by a name or moderation record.
     */

    public String getText() {
        return new String(HexFormat.of().parseHex(value), StandardCharsets.US_ASCII);
    }
}
