package com.openrac.hub.social;

import com.openrac.common.utils.auth.PlayerKeys;
import com.openrac.hub.directory.Profile;
import com.openrac.hub.model.Refusal;
import com.openrac.hub.social.model.RecoveryMethod;
import com.openrac.hub.system.constants.RecoveryConstants;

import java.util.Arrays;

/**
 * A new device's signed request to start or finish a recovery. The fields stay text until the
 * identity they name is known.
 * @param root The identity it wants back into.
 * @param version The identity revision it saw.
 * @param policy The recovery settings it saw. Empty when it finishes.
 * @param candidate The new device's key.
 * @param deadline When the request stops counting. Empty when it finishes.
 * @param method How it is authorized. Null when it finishes.
 * @param body The signed text.
 * @param signature The new device's signature.
 * @param approvals The backup's signature, or the friends' keys and signatures.
 */

record RecoveryRequest(String root, String version, String policy, String candidate, String deadline, RecoveryMethod method, String body,
                       String signature, String approvals) {
    /**
     * @param fields The fields of a recovery request.
     * @return The request, not yet verified.
     */

    static RecoveryRequest read(String[] fields) {
        // A start names its policy, deadline and method too.
        if (isStart(fields)) {
            Refusal.STALE.unless(fields.length == 9);

            return new RecoveryRequest(fields[1], fields[2], fields[3], fields[4], fields[5], getMethod(fields[6]), join(fields, 7), fields[7], fields[8]);
        }

        Refusal.STALE.unless(fields.length == 5);

        return new RecoveryRequest(fields[1], fields[2], "", fields[3], "", null, join(fields, 4), fields[4], "");
    }

    /**
     * Verifies the claim of a device whose wait is over.
     * @param account The identity.
     * @param now Epoch second.
     */

    void verifyFinish(Profile account, long now) {
        Refusal.STALE.unless(isFor(account));
        String waiting = account.waitState().finish(now);

        Refusal.OWNER.unless(waiting.equals(candidate) && PlayerKeys.verify(waiting, body, signature));
    }

    /**
     * @param fields A request's fields.
     * @param count How many of them are signed.
     * @return The signed text.
     */

    private static String join(String[] fields, int count) {
        return String.join("|", Arrays.copyOf(fields, count));
    }

    /**
     * @param code The method as signed.
     * @return The method, or UNKNOWN, which no check accepts.
     */

    private static RecoveryMethod getMethod(String code) {
        return switch (code) {
            case "password" -> RecoveryMethod.PASSWORD;
            case "friends" -> RecoveryMethod.TRUSTEES;
            default -> RecoveryMethod.UNKNOWN;
        };
    }

    /**
     * @param fields A request's fields.
     * @return Whether it starts or finishes a recovery.
     */

    static boolean isRecovery(String[] fields) {
        return isStart(fields) || fields[0].equals(RecoveryConstants.FINISH_DOMAIN);
    }

    /**
     * @param fields A request's fields.
     * @return Whether it starts a recovery.
     */

    private static boolean isStart(String[] fields) {
        return fields[0].equals(RecoveryConstants.REQUEST_DOMAIN);
    }

    /**
     * @param account An identity.
     * @return Whether the request saw its current revision.
     */

    boolean isFor(Profile account) {
        return root.equals(account.root()) && version.equals(Long.toString(account.version()));
    }

    /**
     * @return Whether it starts the wait rather than ending it.
     */

    boolean isStart() {
        return method != null;
    }
}
