package com.openrac.hub.social.model;

import com.openrac.common.utils.auth.PlayerKeys;
import com.openrac.hub.model.Refusal;
import com.openrac.hub.system.constants.SocialConstants;

/**
 * A signed request against an expected social revision.
 * @param root The identity whose home it changes.
 * @param author The device that signed it, or empty for the website.
 * @param action What it asks for.
 * @param version The revision it creates, or the time of a read.
 * @param value The action's argument.
 * @param signed The exact signed text.
 */

public record SocialCommand(String root, String author, SocialAction action, long version, String value, String signed) {
    /**
     * Reads a command and verifies its signature.
     * @param text The exact signed text.
     * @return The command, still subject to authorization.
     */

    public static SocialCommand read(String text) {
        String[] fields = text.split("\\|", -1);

        Refusal.INVALID.unless(fields.length == 7 && fields[0].equals(SocialConstants.COMMAND_DOMAIN) && PlayerKeys.isValid(fields[1])
                && fields[4].matches("0|[1-9][0-9]{0,17}"));
        Refusal.OWNER.unless(PlayerKeys.verify(fields[2], text.substring(0, text.lastIndexOf('|')), fields[6]));

        return new SocialCommand(fields[1], fields[2], SocialAction.get(fields[3]), Long.parseLong(fields[4]), fields[5], text);
    }

    /**
     * Reads carry the time instead of a revision.
     * @param now Epoch second.
     * @return Whether it was signed just now.
     */

    public boolean isRecent(long now) {
        return Math.abs(now - version) <= SocialConstants.COMMAND_SECONDS;
    }

    /**
     * @return Whether the website asked, which has no device key to sign with.
     */

    public boolean isFromWebsite() {
        return author.isEmpty();
    }
}
