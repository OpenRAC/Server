package com.openrac.api;

import com.openrac.api.net.hub.HubLink;
import com.openrac.common.net.packets.model.admin.AdminCommand;
import com.openrac.common.net.packets.model.servers.NetworkSnapshot;

import java.util.List;

/**
 * A hub without servers. It accepts every command and remembers the last one.
 */

public class SilentHub implements HubLink {
    public static final String BOOT = "boot";
    private static final String ACCEPTED = "OK";
    private AdminCommand lastCommand;

    /**
     * @param after Ignored, because nothing ever happens.
     * @return An empty network.
     */

    @Override
    public NetworkSnapshot snapshot(long after) {
        return new NetworkSnapshot(BOOT, List.of(), List.of(), List.of());
    }

    /**
     * @param command The command to remember.
     * @return Always a success.
     */

    @Override
    public String execute(AdminCommand command) {
        lastCommand = command;
        return ACCEPTED;
    }

    /**
     * Nothing to close.
     */

    @Override
    public void close() {}

    /**
     * @return The last command the API sent, null before the first.
     */

    public AdminCommand getLastCommand() {
        return lastCommand;
    }
}
