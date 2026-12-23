package com.openrac.server.game.fairplay;

import com.openrac.common.net.packets.model.InputBuffer;
import com.openrac.common.system.constants.EvidenceConstants;
import com.openrac.server.system.constants.FairPlayConstants;

/**
 * What one player reports of another: which player, where, which checks failed and the samples.
 * @param target The session id of the player it is about.
 * @param slot That player's slot.
 * @param overlay The map the reporter's game has loaded.
 * @param mode The mode the reporter's game plays.
 * @param mask The checks that failed, one bit each.
 * @param rows How many samples follow.
 * @param samples The raw samples, whatever their size.
 */

record PlayerClaim(int target, int slot, int overlay, int mode, int mask, int rows, byte[] samples) {

    /**
     * Reads a claim after its generation.
     * @param body The rest of the packet, at least a header long.
     * @return The claim, not yet checked.
     */

    static PlayerClaim read(InputBuffer body) {
        return new PlayerClaim(body.readInt(), body.readUnsignedByte(), body.readUnsignedByte(), body.readUnsignedByte(),
                body.readUnsignedByte(), body.readUnsignedByte(), body.readRemainingBytes());
    }

    /**
     * Compares the reporter's game with the one the server runs.
     * @param map The map the settings name.
     * @param mode The mode the settings name.
     * @return Whether both are the same game.
     */

    boolean isFrom(int map, int mode) {
        return Flags.isMultiplayerMap(overlay) && overlay % FairPlayConstants.MAPS_PER_MODE == map % FairPlayConstants.MAPS_PER_MODE
                && this.mode == mode;
    }

    /**
     * @return Whether as many samples follow as the claim says.
     */

    boolean isComplete() {
        return rows <= EvidenceConstants.MAX_ROWS && rows * EvidenceConstants.ROW_BYTES == samples.length;
    }
}
