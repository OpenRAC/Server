package com.openrac.common.net.packets.model.social;

import java.util.List;

/**
 * One clan as staff see it. Public account numbers only: private invitations stay at the home.
 * @param id The clan.
 * @param name Its name.
 * @param revision The revision an edit must name.
 * @param leader The leading account.
 * @param members Every member's account.
 * @param noticeRevision The notice's own revision.
 * @param notice The notice its members read, or empty.
 */

public record ClanSummary(long id, String name, long revision, long leader, List<Long> members, int noticeRevision, String notice) {}
