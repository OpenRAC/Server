package com.openrac.server.game.relay;

import com.openrac.common.net.limits.RateLimit;
import com.openrac.server.system.constants.CampaignLimits;
import com.openrac.server.system.constants.RelayConstants;
import com.openrac.server.system.constants.RepeatConstants;

/**
 * How much one session may relay. The TCP and the authenticated UDP loop spend the same budgets,
 * which this object's own lock guards.
 */

public final class RelayBudget {
    private final RateLimit movement = new RateLimit(RelayConstants.RELAY_BURST, RelayConstants.RELAY_PER_SECOND);
    private final RateLimit copies = new RateLimit(RepeatConstants.COPY_BURST, RepeatConstants.COPIES_PER_SECOND);
    private final RateLimit frames = new RateLimit(RelayConstants.RELAY_FLOOD_BURST, RelayConstants.RELAY_FLOOD_PER_SECOND);
    private final RateLimit bytes = new RateLimit(RelayConstants.RELAY_BYTES_BURST, RelayConstants.RELAY_BYTES_PER_SECOND);

    // The channels of Deadlocked's campaign.
    private final RateLimit input = new RateLimit(CampaignLimits.INPUT_BURST, CampaignLimits.INPUT_PER_SECOND);
    private final RateLimit control = new RateLimit(CampaignLimits.CONTROL_BURST, CampaignLimits.CONTROL_PER_SECOND);
    private final RateLimit state = new RateLimit(CampaignLimits.STATE_BURST, CampaignLimits.STATE_PER_SECOND);

    /**
     * Spends one frame of the aggregate budgets and of the one for its kind.
     * @param frame One relay, before the party checks its contents.
     * @param stamped Whether it came with the movement, where only copies of events are not movement.
     * @return The reason to refuse it, or null when within budget.
     */

    public synchronized DropReason take(RelayFrame frame, boolean stamped) {
        // Every relay counts against the shared flood budgets.
        if (!frames.take() || !bytes.take(frame.getLength())) return DropReason.FLOOD;

        // A campaign's channels never use each other's share.
        if (frame.getCampaign() != null) return takeCampaign(frame) ? null : DropReason.RATE;

        // A copy costs far more than the event on TCP.
        if (stamped && !frame.isMovement()) return copies.take() ? null : DropReason.RATE;

        // Only replaceable movement has its own tighter rate.
        if (frame.isReplaceable() && !movement.take()) return DropReason.RATE;

        return null;
    }

    /**
     * @param frame A frame of Deadlocked's campaign.
     * @return Whether its channel had room for it.
     */

    private boolean takeCampaign(RelayFrame frame) {
        return switch (frame.getCampaign()) {
            case INPUT -> input.take();
            case CONTROL -> control.take();
            // A copy of the game's memory counts by its bytes.
            case STATE -> state.take(frame.getLength());
        };
    }
}
