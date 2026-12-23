package com.openrac.common.database.social;

import java.util.List;

/**
 * Friendships from before player keys, imported once both sides have one.
 */

public interface FriendshipDao {
    /**
     * @return Confirmed pairs whose accounts both hold a key, in order.
     */

    List<FriendshipRow> findBound();
}
