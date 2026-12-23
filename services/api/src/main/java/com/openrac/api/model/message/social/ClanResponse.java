package com.openrac.api.model.message.social;

import com.openrac.api.model.message.MessageResponse;

import java.util.List;

/**
 * A clan, without its invitations.
 * @param id Its number.
 * @param name Its name.
 * @param revision What a change must name, so nobody edits an old state.
 * @param leader The leader's account.
 * @param members Everyone's account.
 * @param noticeRevision Counts the changes of the notice.
 * @param notice What the leader tells the members.
 */

public record ClanResponse(long id, String name, long revision, long leader, List<Long> members, int noticeRevision, String notice)
        implements MessageResponse {}
