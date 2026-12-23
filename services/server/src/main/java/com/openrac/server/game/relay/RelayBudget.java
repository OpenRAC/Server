package com.openrac.server.game.relay;

import com.openrac.common.net.limits.RateLimit;
import com.openrac.server.system.constants.RelayConstants;

/**
 * How much one session may relay. The TCP and the authenticated UDP loop spend the same budgets,
 * which this object's own lock guards.
 */

public final class RelayBudget {
    private final RateLimit movement = new RateLimit(RelayConstants.RELAY_BURST, RelayConstants.RELAY_PER_SECOND);
    private final RateLimit frames = new RateLimit(RelayConstants.RELAY_FLOOD_BURST, RelayConstants.RELAY_FLOOD_PER_SECOND);
    private final RateLimit bytes = new RateLimit(RelayConstants.RELAY_BYTES_BURST, RelayConstants.RELAY_BYTES_PER_SECOND);

    /**
     * Spends one frame of the movement and aggregate budgets.
     * @param frame One relay, before the party checks its contents.
     * @return The reason to refuse it, or null when within budget.
     */

    public synchronized DropReason take(RelayFrame frame) {
        // Every relay counts against the shared flood budgets.
        if (!frames.take() || !bytes.take(frame.getLength())) return DropReason.FLOOD;

        // Only replaceable movement has its own tighter rate.
        if (frame.isReplaceable() && !movement.take()) return DropReason.RATE;

        return null;
    }
}
