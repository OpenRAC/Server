package com.openrac.api.service.moderation;

import com.openrac.api.model.auth.StaffPrincipal;
import com.openrac.api.service.staff.AuthorityService;
import com.openrac.common.database.Sql;
import com.openrac.common.database.players.PlayerNoteDao;
import com.openrac.common.database.players.PlayerNoteRow;

/**
 * What operators write down about a player for one another.
 */

public final class NoteService {
    private final AuthorityService authority;

    /**
     * @param authority Decides who may write about whom.
     */

    public NoteService(AuthorityService authority) {
        this.authority = authority;
    }

    /**
     * @param sql The request's transaction.
     * @param actor The operator writing it.
     * @param account The player.
     * @param note The text.
     */

    public void add(Sql sql, StaffPrincipal actor, long account, String note) {
        authority.requirePlayer(sql, account);
        authority.requireAuthorityOver(sql, actor, account);
        new PlayerNoteDao(sql).insert(new PlayerNoteRow(account, actor.id(), System.currentTimeMillis(), note));
    }
}
