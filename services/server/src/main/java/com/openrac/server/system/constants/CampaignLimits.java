package com.openrac.server.system.constants;

/**
 * How much one player of a campaign may send, on each channel: a burst, then the steady rate per
 * second. What is over it is dropped without a strike, as the games ask for it again.
 */

public final class CampaignLimits {
    public static final int INPUT_BURST = 120;
    public static final int INPUT_PER_SECOND = 90; // The game's sixty, and room for a hitch.
    public static final int CONTROL_BURST = 60;
    public static final int CONTROL_PER_SECOND = 30;
    public static final int STATE_BURST = 524_288; // Bytes, as is the next.
    public static final int STATE_PER_SECOND = 262_144;
}
