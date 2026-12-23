package com.openrac.hub.home;

import com.openrac.hub.accounts.identity.Change;
import com.openrac.net.packets.model.InputBuffer;

import java.nio.BufferUnderflowException;

/** Exercise identity records, signed updates and the profile fields themselves. */
public final class ProfileFuzz {
    /** The bare value format lets mutations reach the endpoint checks independently. */
    public static void fuzzerTestOneInput(byte[] bytes) {
        try {
            String text = new InputBuffer(bytes).readUtf8(bytes.length, 8192);
            if (text.startsWith("openrac-id-")) Change.read(text);
            else if (text.startsWith("openrac-social-")) {
                ProfileStore.Command command = ProfileStore.Command.parse(text, text.split("\\|", -1));
                if (command.action().equals("profile")) ProfileStore.profileHomes(command.value(), "Nick");
            } else ProfileStore.profileHomes(text, "Nick");
        } catch (BufferUnderflowException | IllegalArgumentException refused) {
            // These are the same validation failures returned to the client.
        }
    }
}
