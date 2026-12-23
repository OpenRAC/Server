package com.openrac.common.system.constants;

/**
 * Limits of a server's menu descriptions and notices, as clients accept them.
 */

public class MenuConstants {
    public static final int MAX_UI_LENGTH = 32_768; // Bytes of a UI description, as clients accept them.
    public static final int UI_SCHEMA = 1; // The oldest UI description schema, which every client reads.
    public static final int UI_NAVIGATION = 2; // The schema that also sets the native controls' order.
    public static final int UI_PAGES = 3; // The server's own pages, which UI GET says it reads.

    public static final int NOTICE_CHARACTERS = 256; // Unicode scalars in a structured notice.
    public static final int LEGACY_NOTICE_BYTES = 256; // Bytes per NOTICE for clients without EXT_NOTICES.

    public static final int MAX_NESTING = 12; // Levels of objects and lists in a document.

    // Encoded bytes of each kind of text.
    public static final int IDENTIFIER_BYTES = 24;
    public static final int TITLE_BYTES = 40;
    public static final int LABEL_BYTES = 32;
    public static final int ACTION_BYTES = 48;
    public static final int HELP_BYTES = 160;
    public static final int TEXT_BYTES = 512;
    public static final int CELL_BYTES = 64;
    public static final int INPUT_BYTES = 200;
    public static final int COLOUR_BYTES = 7; // A # and six hex digits.

    // Schemas 1 and 2: screens around the game's own.
    public static final int MIN_PLAYERS = 2;
    public static final int MAX_PLAYERS = 24;
    public static final int MAX_ANNOUNCEMENTS = 8;
    public static final int MAX_SCREENS = 16;
    public static final int MAX_SCREEN_ROWS = 32;
    public static final int MAX_SCREEN_ITEMS = 24;
    public static final int MAX_SCREEN_CHOICES = 16;
    public static final int MAX_CONTROLS = 24; // Native controls one surface orders.

    // Schema 3: the server's own pages.
    public static final int MAX_PAGE_ITEMS = 64;
    public static final int MAX_PAGE_ROWS = 64;
    public static final int MAX_PAGE_CHOICES = 32;
    public static final int ONLINE_PAGES = 3; // Commands the online menu has room for.
    public static final int PLACE_PAGES = 1; // Commands any other screen has room for.
    public static final int MAX_NUMBER = 1_000_000; // Either way from zero, in a number control.
    public static final int DEFAULT_HIGH = 100; // A number control's ceiling when none is given.
    public static final int DEFAULT_INPUT = 32; // Characters an input takes when it does not say.

    // Every table.
    public static final int MAX_COLUMNS = 8;
    public static final int FULL_WIDTH = 100; // Column widths are shares of this.
}
