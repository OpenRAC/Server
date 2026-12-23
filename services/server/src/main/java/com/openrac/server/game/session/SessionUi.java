package com.openrac.server.game.session;

import com.openrac.server.game.ui.HookCalls;
import com.openrac.server.game.ui.UiHook;

/**
 * The menus one player has open: whose screens it asked for, the newest description it reads, and
 * the questions about it that wait for the host's own program.
 */

public final class SessionUi {
    private volatile String family; // The family whose screens it last asked for.
    private volatile int schema; // The newest description schema it reads.
    private final HookCalls calls = new HookCalls();

    /**
     * Notes the screens the player asked for. The schema goes first, as others read the family first.
     * @param family The family whose UI description this session asked for.
     * @param schema The newest description schema its client reads.
     */

    public void open(String family, int schema) {
        this.schema = schema;
        this.family = family;
    }

    /**
     * @return The family whose UI description this session last asked for, or null.
     */

    public String getFamily() {
        return family;
    }

    /**
     * @return The newest UI description schema this session's client reads.
     */

    public int getSchema() {
        return schema;
    }

    /**
     * @return The questions about this session waiting for the host's own program.
     */

    public HookCalls getCalls() {
        return calls;
    }
}
