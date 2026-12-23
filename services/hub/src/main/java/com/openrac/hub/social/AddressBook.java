package com.openrac.hub.social;

import com.openrac.hub.model.Refusal;
import com.openrac.hub.social.model.SocialAction;
import com.openrac.hub.social.model.SocialCommand;
import com.openrac.hub.system.constants.SocialConstants;

import java.util.Base64;

/**
 * The launcher's own encrypted lists, which no hub can read. The signed clear record retains the
 * previous writer's version floor. The components are part of the stored home.
 * @param version The home revision that wrote it.
 * @param signed The signed command that carries it.
 */

record AddressBook(long version, String signed) {
    static final AddressBook empty = new AddressBook(0, "");

    /**
     * @param command A signed write or clear.
     * @return The next address book.
     */

    AddressBook write(SocialCommand command) {
        Refusal.STALE.unless(command.version() > version);

        // A clear carries nothing.
        if (command.action() == SocialAction.CLEAR) Refusal.INVALID.unless(command.value().isEmpty());
        else {
            int length = Base64.getDecoder().decode(command.value()).length;

            Refusal.QUOTA.unless(length >= SocialConstants.MIN_ADDRESS_BOOK_BYTES && length <= SocialConstants.MAX_ADDRESS_BOOK_BYTES);
        }

        return new AddressBook(command.version(), command.signed());
    }
}
