package com.openrac.hub.social.model;

import java.util.List;

/**
 * An account's current private social projection.
 * @param revision The home's revision.
 * @param blob The address book's revision.
 * @param hash The address book's hash.
 * @param visible Whether friends see it online.
 * @param friends Every friend.
 * @param blocks Every blocked player.
 * @param inbox Open invitations.
 * @param trusted The trustees' keys.
 * @param clan The clan, or null.
 * @param unsynced How many mirrors are behind.
 */

public record HomeView(long revision, long blob, String hash, boolean visible, List<Person> friends, List<Person> blocks,
                       List<Note> inbox, List<String> trusted, Roster clan, int unsynced) {}
