package com.openrac.common.system.constants;

/**
 * The fields of an entry in the public identity log, which other tools read too.
 */

public final class IdentityLogConstants {
    public static final String SEPARATOR = ":";
    public static final String MARKER = ":openrac-id-v1:"; // Stands before the player's first key.
    public static final int FIELDS = 14; // A shorter entry is from another version.

    public static final int SEQUENCE_FIELD = 1;
    public static final int TIME_FIELD = 3;
    public static final int ACCOUNT_FIELD = 4; // Zero before the first name.
    public static final int ACTION_FIELD = 8;
    public static final int AUTHOR_FIELD = 9;
    public static final int SUBJECT_FIELD = 10;
}
