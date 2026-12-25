package com.openrac.common.net.packets.values;

/**
 * Why the server passed a CHAT2 line to nobody. It goes back to the sender only.
 */

public enum ChatRefusal {
    MUTED, // A moderator muted the sender's chat.
    QUICK_ONLY // The key has too few finished games for typed text; phrases still go out.
}
