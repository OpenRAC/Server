package com.openrac.api.model.request;

import com.openrac.api.net.http.RequestBody;
import com.openrac.api.system.constants.ModerationConstants;

/**
 * A staff note to add to a player.
 * @param note The text.
 */

public record NoteRequest(String note) {

    /**
     * @param body The request's fields.
     * @return The note.
     */

    public static NoteRequest parse(RequestBody body) {
        body.requireOnly("note");
        return new NoteRequest(body.getText("note", ModerationConstants.MAX_NOTE_LENGTH));
    }
}
