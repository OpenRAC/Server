package com.openrac.hub.directory;

/**
 * A claimed name or a recent release, as the replica file and the checkpoints keep it.
 * @param name The spelling.
 * @param root The identity that holds it, or held it last. Zeros after a moderator took it.
 * @param until The first second anyone else may claim it.
 */

record NameHold(String name, String root, long until) {
    /**
     * @param now The ordering time.
     * @return Whether it is a release that still counts. Current names travel with their owners.
     */

    boolean isReleased(long now) {
        return until > now && until < Long.MAX_VALUE;
    }
}
