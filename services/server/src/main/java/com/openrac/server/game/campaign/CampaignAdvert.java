package com.openrac.server.game.campaign;

import com.openrac.common.system.constants.CampaignConstants;

/**
 * What a host lists a campaign with: its level, its difficulty and its mission.
 */

public final class CampaignAdvert {
    private CampaignAdvert() {}

    /**
     * @param advert The host's bytes.
     * @param size The players the room holds.
     * @return How many players may join, none while the advert is broken.
     */

    public static int limit(byte[] advert, int size) {
        // Another version may mean anything.
        if (advert.length != CampaignConstants.ADVERT_BYTES || advert[0] != CampaignConstants.ADVERT_VERSION) return 0;

        int level = advert[CampaignConstants.ADVERT_LEVEL_OFFSET];
        int difficulty = advert[CampaignConstants.ADVERT_DIFFICULTY_OFFSET];

        // Menus look these up in their own tables.
        if (level < CampaignConstants.FIRST_LEVEL || level > CampaignConstants.LAST_LEVEL || difficulty < 0 || difficulty >= CampaignConstants.DIFFICULTIES)
            return 0;

        return size;
    }
}
