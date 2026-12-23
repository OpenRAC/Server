package com.openrac.common.net.packets.model.social;

/**
 * What the API may read or change in the hub's social homes.
 */

public enum SocialOperation {
    CLANS, // A page of clans.
    CLAN, // One clan.
    CLEAR_NOTICE, // Empty a clan's notice.
    REMOVE_MEMBER, // Take a member out of a clan.
    DISBAND, // End a clan.
    RECOVERIES, // A page of account recoveries.
    RECOVERY, // One account's recovery.
    CANCEL_RECOVERY, // Stop a recovery.
    MIRRORS // How every mirror is doing.
}
