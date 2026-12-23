package com.openrac.common.net.packets.model.web;

import java.util.List;

/**
 * Public clan membership, independent of any player's private inbox.
 * @param id The clan.
 * @param name Its name.
 * @param tag Its tag.
 * @param members Every member's account.
 */

public record WebClan(long id, String name, String tag, List<Long> members) {}
