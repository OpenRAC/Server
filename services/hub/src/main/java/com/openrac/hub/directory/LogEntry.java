package com.openrac.hub.directory;

import com.openrac.common.utils.auth.PlayerKeys;
import com.openrac.common.utils.auth.ServerKey;
import com.openrac.hub.model.Refusal;
import com.openrac.hub.system.constants.DirectoryConstants;

import java.nio.charset.StandardCharsets;
import java.time.Instant;

/**
 * One line of the public log: a change, ordered and countersigned by the hub, chained to the line
 * before it.
 * @param number Its place in the log, from 1.
 * @param previous The hash of the line before it.
 * @param time When the hub ordered it.
 * @param account The numeric account it belongs to, or 0.
 * @param change The signed change.
 * @param signed The exact line.
 */

public record LogEntry(long number, String previous, long time, long account, Change change, String signed) {
    /**
     * Orders a change.
     * @param signer The hub's key.
     * @param number Its place in the log.
     * @param previous The hash of the line before it.
     * @param time When the hub orders it.
     * @param account The numeric account it belongs to.
     * @param change The verified change.
     * @return The signed line.
     */

    static LogEntry sign(ServerKey signer, long number, String previous, long time, long account, Change change) {
        String body = DirectoryConstants.ENTRY_DOMAIN + ":" + number + ":" + previous + ":" + time + ":" + account + ":" + change.signed();

        return new LogEntry(number, previous, time, account, change, body + ":" + signer.sign(body.getBytes(StandardCharsets.UTF_8)));
    }

    /**
     * Reads the next line of a log and checks the hub's signature.
     * @param line The signed and sequenced public text.
     * @param hub The hub's public key.
     * @param number The place it must have.
     * @param previous The hash it must follow.
     * @return The line.
     */

    static LogEntry read(String line, String hub, long number, String previous) {
        int end = line.lastIndexOf(':');

        Refusal.INVALID.unless(line.length() <= DirectoryConstants.MAX_ENTRY_LENGTH && end > 0);
        String body = line.substring(0, end);
        String[] fields = body.split(":", 6);

        Refusal.CHAIN.unless(fields.length == 6 && fields[0].equals(DirectoryConstants.ENTRY_DOMAIN) && fields[1].equals(Long.toString(number))
                && previous.equals(fields[2]) && PlayerKeys.verify(hub, body, line.substring(end + 1)));

        return new LogEntry(number, previous, Long.parseLong(fields[3]), Long.parseLong(fields[4]), Change.read(fields[5]), line);
    }

    /**
     * Reads only the change of a line this log already verified.
     * @param line The line.
     * @return Its change.
     */

    public static Change readChange(String line) {
        String signed = line.split(":", 6)[5];

        return Change.read(signed.substring(0, signed.lastIndexOf(':')));
    }

    /**
     * @param line A verified line.
     * @return When the hub ordered it.
     */

    static Instant readTime(String line) {
        return Instant.ofEpochSecond(Long.parseLong(line.split(":", 5)[3]));
    }

    /**
     * @return What the next line must name as its previous hash.
     */

    String getHash() {
        return PlayerKeys.hash(signed);
    }
}
