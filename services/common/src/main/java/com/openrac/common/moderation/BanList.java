package com.openrac.common.moderation;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonParseException;
import com.google.gson.Strictness;

import com.openrac.common.system.constants.SubscriptionConstants;
import com.openrac.common.utils.auth.PlayerKeys;
import com.openrac.common.utils.auth.ServerKey;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * One complete, signed revision of a ban list. It names accounts by their root key, which survives a new device
 * and means the same on every network.
 * @param issuer The publisher's stable name.
 * @param serial The revision, counting up.
 * @param issuedAt When it was published, in seconds since 1970.
 * @param expiresAt When it stops counting, in seconds since 1970.
 * @param entries The decisions.
 */

public record BanList(String issuer, long serial, long issuedAt, long expiresAt, List<Entry> entries) {
    private static final String DOMAIN = "openrac-ban-list-v1:";
    private static final String ISSUER_PATTERN = "[a-z][a-z0-9_-]{0,63}";
    private static final String SIGNATURE_PATTERN = "[a-f0-9]{128}";
    private static final String INVALID = "INVALID_DOCUMENT";

    private static final Gson json = new GsonBuilder().setStrictness(Strictness.STRICT).disableHtmlEscaping().create();

    /**
     * Checks a document from outside. Only an exact copy of what the publisher writes counts, which refuses
     * duplicate fields, other encodings and unknown actions.
     * @param document The whole answer, or the stored copy of one.
     * @param issuer The publisher it must come from.
     * @param publicKey The key pinned here for that publisher.
     * @return The verified list, which may have expired.
     */

    public static BanList verify(String document, String issuer, String publicKey) {
        Envelope envelope = readEnvelope(document);
        BanList list = envelope.list;

        list.validate();

        // One document has exactly one spelling, so its signature covers every byte.
        if (!document.equals(json.toJson(envelope))) throw new IllegalArgumentException(INVALID);
        if (!issuer.equals(list.issuer)) throw new IllegalArgumentException("WRONG_ISSUER");
        if (!PlayerKeys.verify(publicKey, DOMAIN + json.toJson(list), envelope.signature)) throw new IllegalArgumentException("BAD_SIGNATURE");

        return list;
    }

    /**
     * Signs the whole list. The domain in front keeps the signature from meaning anything else.
     * @param signer The publisher's key.
     * @return The document to publish.
     */

    public String sign(ServerKey signer) {
        validate();

        String signature = signer.sign((DOMAIN + json.toJson(this)).getBytes(StandardCharsets.UTF_8));
        return json.toJson(new Envelope(this, signature));
    }

    /**
     * @param document A document from outside.
     * @return Its list and signature, both present.
     */

    private static Envelope readEnvelope(String document) {
        Envelope envelope;

        try {
            envelope = json.fromJson(document, Envelope.class);
        } catch (JsonParseException malformed) {
            throw new IllegalArgumentException(INVALID);
        }

        // An empty document parses to nothing.
        if (envelope == null || envelope.list == null || envelope.signature == null || !envelope.signature.matches(SIGNATURE_PATTERN))
            throw new IllegalArgumentException(INVALID);

        return envelope;
    }

    /**
     * Refuses unbounded text, times outside the clock and two decisions about the same thing.
     */

    private void validate() {
        // A list must name its publisher and a real period.
        if (!isValidIssuer(issuer) || serial < 1 || issuedAt < 1 || issuedAt >= expiresAt || expiresAt > SubscriptionConstants.MAX_TIME
                || entries == null || entries.size() > SubscriptionConstants.MAX_ENTRIES) throw new IllegalArgumentException(INVALID);

        Set<String> seen = new HashSet<>();

        // One decision per account and action leaves no doubt about a release.
        for (Entry entry : entries)
            if (entry == null || !entry.isValid(issuedAt) || !seen.add(entry.account + entry.action)) throw new IllegalArgumentException(INVALID);
    }

    /**
     * @param name A publisher's name.
     * @return Whether it is well formed. It appears in the API's paths.
     */

    public static boolean isValidIssuer(String name) {
        return name != null && name.matches(ISSUER_PATTERN);
    }

    /**
     * @return When it was published, in milliseconds since 1970.
     */

    long getStart() {
        return Duration.ofSeconds(issuedAt).toMillis();
    }

    /**
     * @return When it stops counting, in milliseconds since 1970.
     */

    long getExpiry() {
        return Duration.ofSeconds(expiresAt).toMillis();
    }

    /**
     * What a list may ask other networks to do.
     */

    public enum Action { BAN, MUTE_CHAT, MUTE_VOICE }

    /**
     * One decision. Publishing a list again keeps when each decision began.
     * @param account The player's root key.
     * @param action What it asks for.
     * @param reason Why, for operators.
     * @param startsAt When it began, in seconds since 1970.
     * @param duration How long it lasts, in seconds.
     * @param appeal How the player can appeal.
     * @param revoked Whether it was taken back.
     */

    public record Entry(String account, Action action, String reason, long startsAt, long duration, String appeal, boolean revoked) {

        /**
         * @param issuedAt When the list was published, in seconds since 1970.
         * @return Whether the decision is complete and had begun by then.
         */

        private boolean isValid(long issuedAt) {
            return account != null && PlayerKeys.isValid(account) && action != null && startsAt >= 1 && startsAt <= issuedAt && duration >= 1
                    && duration <= SubscriptionConstants.MAX_TIME - startsAt && isDisplayable(reason) && isDisplayable(appeal);
        }

        /**
         * @param value A text from the publisher.
         * @return Whether staff can be shown it as it is.
         */

        private static boolean isDisplayable(String value) {
            return value != null && !value.isBlank() && value.length() <= SubscriptionConstants.MAX_TEXT_LENGTH
                    && value.codePoints().noneMatch(point -> Character.isISOControl(point) || Character.getType(point) == Character.SURROGATE);
        }

        /**
         * @param listExpiry When the list stops counting, in seconds since 1970.
         * @return When the player is free again, in milliseconds since 1970.
         */

        public long getDeadline(long listExpiry) {
            return Duration.ofSeconds(Math.min(listExpiry, startsAt + duration)).toMillis();
        }
    }

    /**
     * What is published: the signature covers the whole list and stands outside it.
     */

    private record Envelope(BanList list, String signature) {}
}
