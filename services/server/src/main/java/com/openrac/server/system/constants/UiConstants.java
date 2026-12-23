package com.openrac.server.system.constants;

import com.openrac.common.system.Environment;

/**
 * A host's own menu pages: where their descriptions and the program behind them are, and what a
 * client may send from them.
 */

public final class UiConstants {
    // Hosts' UI descriptions, one file per family or game.
    public static final String UI_DIRECTORY = Environment.getString("UI_DIRECTORY", "ui");

    // The http(s) address of the host's own program, or empty.
    public static final String UI_HOOK = Environment.getString("UI_HOOK", "");

    public static final int MAX_UI_KEY_LENGTH = 32; // A UI action key, an identifier of the description.
    public static final int MAX_UI_TEXT_LENGTH = 200; // Characters typed into a page's field.

    // Requests per connection: a burst, then the steady rate per second.
    public static final int UI_BURST = Environment.getInt("UI_BURST", 5);
    public static final int UI_PER_SECOND = Environment.getInt("UI_PER_SECOND", 1);

    // Calls to the host's program. A slow or wrong one changes nothing.
    public static final int MAX_HOOK_CALLS = 8; // Waiting per session. Past them a choice is dropped.
    public static final int MAX_HOOK_REPLY_BYTES = 65_536;
    public static final int MAX_HOOK_NOTICE_BYTES = 256;
    public static final int HOOK_CONNECT_SECONDS = 2;
    public static final int HOOK_TIMEOUT_SECONDS = 5;
}
