package com.openrac.common.net.packets.model.policy;

/**
 * One restriction in force. Only a digest of the subject crosses the region link.
 * @param subject The subject's digest, as {@link SubjectKind#digest(Object)} makes it.
 * @param expires When it ends, in Unix milliseconds.
 * @param ban Whether the subject may not play.
 * @param chat Whether the subject may not chat.
 * @param voice Whether the subject may not speak.
 * @param scope The server it holds on, empty for the whole network.
 * @param prefix The network's prefix length, zero for an exact subject.
 * @param author Who decided it, as players see it, or null.
 * @param reason Why, or null.
 * @param appeal Where to appeal, or null.
 */

public record PolicyRule(String subject, long expires, boolean ban, boolean chat, boolean voice, String scope, int prefix,
                         String author, String reason, String appeal) {
    /**
     * A scoped restriction without a public explanation.
     * @param subject The subject's digest.
     * @param expires When it ends, in Unix milliseconds.
     * @param ban Whether the subject may not play.
     * @param chat Whether the subject may not chat.
     * @param voice Whether the subject may not speak.
     * @param scope The server it holds on, empty for the whole network.
     * @param prefix The network's prefix length, zero for an exact subject.
     */

    public PolicyRule(String subject, long expires, boolean ban, boolean chat, boolean voice, String scope, int prefix) {
        this(subject, expires, ban, chat, voice, scope, prefix, null, null, null);
    }

    /**
     * Creates a hub-wide restriction for an exact subject digest.
     * @param subject The subject's digest.
     * @param expires When it ends, in Unix milliseconds.
     * @param ban Whether the subject may not play.
     * @param chat Whether the subject may not chat.
     * @param voice Whether the subject may not speak.
     */

    public PolicyRule(String subject, long expires, boolean ban, boolean chat, boolean voice) {
        this(subject, expires, ban, chat, voice, "", 0);
    }

    /**
     * @return The same restriction for the one server it is sent to, which needs no scope.
     */

    PolicyRule withoutScope() {
        return new PolicyRule(subject, expires, ban, chat, voice, "", prefix, author, reason, appeal);
    }

    /**
     * @return Whether it holds on every server that has it.
     */

    boolean isUnscoped() {
        return scope == null || scope.isEmpty();
    }
}
