package com.openrac.server.game.moderation.evidence;

/**
 * What the server keeps about one player for a report: the messages it received, what its game saw
 * and how it moved. It all ends with the session.
 */

public final class SessionEvidence {
    private final ReceiptLedger receipts = new ReceiptLedger();
    private final SampleSeals samples = new SampleSeals();
    private final MovementTrace movement = new MovementTrace();

    /**
     * Forgets what is past its evidence window.
     * @param now Elapsed milliseconds from Clock.now().
     */

    public void expire(long now) {
        receipts.expire(now);
        samples.expire(now);
        movement.expire(now);
    }

    /**
     * @return The messages and events the player received.
     */

    public ReceiptLedger getReceipts() {
        return receipts;
    }

    /**
     * @return The samples of other players its game took.
     */

    public SampleSeals getSamples() {
        return samples;
    }

    /**
     * @return How the player itself moved.
     */

    public MovementTrace getMovement() {
        return movement;
    }
}
