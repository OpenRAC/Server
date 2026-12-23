package com.openrac.common.system.constants;

import com.openrac.common.system.Environment;

/**
 * The mod declaration at the end of a HELLO.
 */

public class ModConstants {
    public static final boolean ALLOW_MISSING_STATE = Environment.getBoolean("ALLOW_MISSING_MOD_STATE", true); // Clients from before it.
    public static final String NO_MODS = "none"; // The only declaration that may play online.
}
