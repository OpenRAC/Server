package com.openrac.hub.social;

import com.openrac.hub.directory.ChangeAction;
import com.openrac.hub.social.model.RecoveryMethod;

/**
 * Writes the hub's own recovery decisions to the identity journal, once a home has verified them.
 */

public interface RecoveryJournal {
    /**
     * Signs and applies a decision.
     * @param root The identity.
     * @param action The decision.
     * @param candidate The verified replacement device.
     * @param method How it was authorized.
     * @param now Epoch second.
     */

    void order(String root, ChangeAction action, String candidate, RecoveryMethod method, long now);
}
