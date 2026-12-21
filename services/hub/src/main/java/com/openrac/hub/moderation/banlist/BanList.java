package com.openrac.hub.moderation.banlist;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonParseException;
import com.google.gson.Strictness;

import com.openrac.identity.PlayerKeys;
import com.openrac.identity.ServerKey;

import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** One complete revision. Account roots survive device replacement and have no hub-local numeric namespace. */

public record BanList(String issuer, long serial, long issuedAt, long expiresAt, List<Entry> entries) {
    private static final String DOMAIN = "openrac-ban-list-v1:";
    private static final long MAX_TIME = 253402300799L;
    private static final Gson json = new GsonBuilder().setStrictness(Strictness.STRICT).disableHtmlEscaping().create();
    static final int MAX_BYTES = 1 << 20;

    /** Only the existing account policy actions can leave the issuing network. */

    public enum Action { BAN, MUTE_CHAT, MUTE_VOICE }

    /** Signed times and durations use whole seconds. Renewing a document preserves each sentence's start. */

    public record Entry(String account, Action action, String reason, long startsAt, long duration, String appeal, boolean revoked) {
        /** @return First unrestricted instant, in the admin policy's Unix milliseconds. */

        public long deadline(long listExpiry) {
            return Math.min(listExpiry, startsAt + duration) * 1000;
        }
    }

    /** Domain separation covers the complete list. The signature lives outside the signed bytes. */

    private record Envelope(BanList list, String signature) {}

    /** @return Whether this is a stable issuer identifier suitable for an API path. */

    public static boolean validIssuer(String name) {
        return name != null && name.matches("[a-z][a-z0-9_-]{0,63}");
    }

    /** @return A complete canonical UTF-8 document signed by the publisher. */

    public String sign(ServerKey signer) {
        validate();
        String signature = signer.sign((DOMAIN + json.toJson(this)).getBytes(StandardCharsets.UTF_8));
        return json.toJson(new Envelope(this, signature));
    }

    /**
     * Require an exact round trip to reject duplicate fields, alternate encodings, coercion and unknown scopes.
     * @param document Complete response or persisted last good copy.
     * @param issuer Expected feed identity.
     * @param publicKey Locally pinned Ed25519 key.
     * @return Verified content, including expired entries for the operator preview.
     */

    public static BanList verify(String document, String issuer, String publicKey) {
        Envelope envelope;
        try {
            envelope = json.fromJson(document, Envelope.class);
        } catch (JsonParseException malformed) {
            throw new IllegalArgumentException("INVALID_DOCUMENT");
        }
        if (envelope == null || envelope.list == null || envelope.signature == null || !envelope.signature.matches("[a-f0-9]{128}"))
            throw new IllegalArgumentException("INVALID_DOCUMENT");

        BanList list = envelope.list;
        list.validate();
        if (!document.equals(json.toJson(envelope))) throw new IllegalArgumentException("INVALID_DOCUMENT");
        if (!issuer.equals(list.issuer)) throw new IllegalArgumentException("WRONG_ISSUER");
        if (!PlayerKeys.verify(publicKey, DOMAIN + json.toJson(list), envelope.signature)) throw new IllegalArgumentException("BAD_SIGNATURE");

        return list;
    }

    /** Reject ambiguous releases, unbounded text and arithmetic outside the policy clock. */

    private void validate() {
        if (!validIssuer(issuer) || serial < 1 || issuedAt < 1 || issuedAt >= expiresAt || expiresAt > MAX_TIME
                || entries == null || entries.size() > 256) throw new IllegalArgumentException("INVALID_DOCUMENT");

        Set<String> seen = new HashSet<>();
        for (Entry entry : entries) {
            // One decision per root and scope makes releases unambiguous.
            if (entry == null || entry.account == null || !PlayerKeys.valid(entry.account) || entry.action == null
                    || !seen.add(entry.account + entry.action) || entry.startsAt < 1 || entry.startsAt > issuedAt
                    || entry.duration < 1 || entry.duration > MAX_TIME - entry.startsAt
                    || !text(entry.reason) || !text(entry.appeal)) throw new IllegalArgumentException("INVALID_DOCUMENT");
        }
    }

    /** @return Whether operators can display the signed reason or appeal instructions verbatim. */

    private static boolean text(String value) {
        return value != null && !value.isBlank() && value.length() <= 512
                && value.codePoints().noneMatch(c -> Character.isISOControl(c) || Character.getType(c) == Character.SURROGATE);
    }
}
