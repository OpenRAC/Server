package com.openrac.common.utils;

import com.openrac.common.utils.auth.PlayerKeys;

import java.net.InetSocketAddress;
import java.net.SocketAddress;

/**
 * Small helpers shared by every module.
 */

public class Utils {
    /**
     * Formats the argument from camel case to uppercase with underscores for spaces.
     * @param argument The argument as it comes from the command line.
     * @return The formatted argument as an uppercase, underscore-delimited string.
     */

    public static String formatArgument(String argument) {
        StringBuilder formatted = new StringBuilder();

        for (int i = 0; i < argument.length(); i++) {
            char character = argument.charAt(i);

            // Leading dashes mark the option, inner ones separate words (--http-port).
            if (character == '-') {
                // The option's own dashes come before any word.
                if (formatted.length() > 0) formatted.append('_');

                continue;
            }

            // An uppercase character starts a new word, after an underscore.
            if (Character.isUpperCase(character))
                formatted.append('_');

            formatted.append(Character.toUpperCase(character));
        }

        return formatted.toString();
    }

    /**
     * @param text A string read from the wire.
     * @param maxLength The most characters it may have.
     * @return Whether the string is neither blank nor too long.
     */

    public static boolean isValid(String text, int maxLength) {
        return !text.isBlank() && text.length() <= maxLength;
    }

    /**
     * @param text A string read from the wire, such as a game family.
     * @param maxLength The most characters it may have.
     * @return Whether it is 1 to maxLength characters of printable ASCII without spaces.
     */

    public static boolean isWord(String text, int maxLength) {
        return !text.isEmpty() && text.length() <= maxLength && text.chars().allMatch(c -> c > 0x20 && c <= 0x7E);
    }

    /**
     * @param text A name shown to players, such as a server's.
     * @param maxLength The most characters it may have.
     * @return Whether it is at most maxLength characters of printable ASCII, spaces included.
     */

    public static boolean isPrintable(String text, int maxLength) {
        return text.length() <= maxLength && text.chars().allMatch(c -> c >= 0x20 && c <= 0x7E);
    }

    /**
     * Names a server the same way before and after it registers with a hub.
     * @param region The region's code.
     * @param name The server's name.
     * @param port The port players connect to.
     * @return The scope its staff roles and bans belong to.
     */

    public static String getScope(String region, String name, int port) {
        return PlayerKeys.hash(region + "/" + name + "/" + port);
    }

    /**
     * @param peer The other end of a connection.
     * @return Its numeric address without the port, empty for an embedded channel.
     */

    public static String getAddress(SocketAddress peer) {
        // Embedded channels have no remote IP.
        return peer instanceof InetSocketAddress remote ? remote.getAddress().getHostAddress() : "";
    }
}
