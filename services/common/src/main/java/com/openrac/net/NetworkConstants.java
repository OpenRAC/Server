package com.openrac.net;

/**
 * Values both ends of the wire have to agree on.
 */

public class NetworkConstants {
    public static final int LENGTH_FIELD_LENGTH = 4; // Bytes in the length prefix ahead of each packet.
    public static final int MAX_FRAME_LENGTH = 65_536; // Longest frame accepted, length prefix included.

    public static final int MAX_DATAGRAM_LENGTH = 1_200; // Longest datagram either way, under common path MTUs.

    public static final int BROADCAST = 0; // Data target for every member, as session ids start at 1.

    public static final int FEATURE_KICK = 1; // UDP offer's feature bit: the server takes KICK.
    public static final int FEATURE_RESUME = 2; // UDP offer's feature bit: the server takes RESUME.
    public static final int FEATURE_ADVERT = 4; // UDP offer's feature bit: the server takes ADVERT.
    public static final int FEATURE_RELAY = 8; // UDP offer's feature bit: the server takes RELAY.
    public static final int FEATURE_REGIONS = 16; // UDP offer's feature bit: the server answers REGIONS.
    public static final int FEATURE_UI = 32; // UDP offer's feature bit: the server answers UI.
    public static final int FEATURE_SERVERS = 64; // UDP offer's feature bit: the hub streams SERVERS.
    public static final int FEATURE_KEYS = 128; // ACCOUNT supports signed logins.

    public static final int MAX_SERVER_NAME_LENGTH = 32; // A game server's name in REGISTER and the lists.

    public static final int LIST_ADVERTS = 1; // LIST request's flag bit: each listing ends with its advert.

    public static final int MAX_UI_LENGTH = 32_768; // Bytes of a UI description, as clients accept them.
    public static final int UI_SCHEMA = 1; // The oldest UI description schema, which every client reads.
    public static final int UI_PAGES = 3; // The schema with the server's own pages. A client says it reads it in UI GET.

    public static final int CLIENT_RESUMES = 1; // HELLO's client bit: this client comes back with RESUME.
    public static final int CLIENT_SLOTS = 2; // HELLO's client bit: this client reads SLOTS.
    public static final int CLIENT_KEEPS_ALIVE = 4; // HELLO's client bit: this client sends TIME every few seconds.

    public static final int CLIENT_EXTENDED = 128; // HELLO ends with an extra u32 after the mod declaration.
    public static final int EXT_SECURE_UDP = 1;
    public static final int EXT_VOICE = 2;
    public static final int EXT_RELAY_STATE = 4;
    public static final int EXT_PING = 8;
    public static final int EXT_FILTERS = 32;
    public static final int EXT_ADMIN = 256;
    public static final int OFFER_QUICK_MATCH = 128;
    public static final int LIST_SUITS = 32;
    public static final int EXT_MODERATOR = 0x1000;
    public static final int EXT_NOTICES = 64;
    public static final int EXT_ROOMS = 128;
    public static final int EXT_INVITES = 512;
    public static final int OFFER_ROOMS = 16;
    public static final int OFFER_INVITES = 32;
    public static final int OFFER_RECONNECT = 64;
    public static final int OFFER_NOTICES = 8;
    public static final int NOTICE_CHARACTERS = 256;
    public static final int LEGACY_NOTICE_BYTES = 256;
    public static final int OFFER_FILTERS = 2;
    public static final int OFFER_LOCKED = 4;
    public static final int POLICY_VERSION = 1;
    public static final int LIST_LOCKED = 1;
    public static final int LIST_FULL = 2;
    public static final int LIST_VOICE = 4;
    public static final int LIST_HIDDEN = 8;
    public static final int LIST_TRUSTED = 16;
    public static final int PLATFORM_MASK = 31;
    public static final int INPUT_MASK = 63;
    public static final int LIST_ROWS = 32;
    public static final int LIST_ADVERT_BYTES = 512;
    public static final int LIST_TEXT_BYTES = 128;
    public static final int RELAY_BYTES = 2048;
    public static final int MAX_POLICY_KEYS = 64;
    public static final int PASSWORD_BYTES = 32;
    public static final int ACTION_REASON_BYTES = 128;
    public static final int ACTION_MAX_SECONDS = 7 * 24 * 60 * 60;
    public static final int EVIDENCE_DIGEST_BYTES = 32;
    public static final int MAX_EVIDENCE = 20;
    public static final int EVIDENCE_BYTES = 10240;
    public static final int CODE_LENGTH = 6;
    public static final String CODE_ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"; // No 0, O, 1 or I, which read alike.
    public static final int JOIN_DIRECT = 0;
    public static final int JOIN_FIND = 1;
    public static final int JOIN_INVITE = 2;
    public static final int EXT_FAIRPLAY = 0x400;
    public static final int EXT_SCORE_PING = 0x800;
    public static final int EXT_VOICE_MUTE = 0x2000;
    public static final int EXT_QUICK_MATCH = 0x4000;
    public static final int CLIENT_POLICY = 32; // Receives a game server policy digest after the resume token.
    public static final int CLIENT_CHAT = 64; // Appended offer byte, chat, cards and session roster.
    public static final int OFFER_CHAT = 1; // First bit of the optional final offer byte.
    public static final int CLIENT_INTEGRITY = 16; // Understands map data challenges.
    public static final int CLIENT_KEYS = 8; // HELLO requests player keys.

    public static final int STATE_ADMITS_JOINS = 1; // STATE's flag bit: a started match still takes newcomers.

    public static final int ROOM_CHANNEL_CLASS = 2; // A room packet's class byte for the game's channels.
    public static final int MAX_ROOM_PACKET_LENGTH = 0x600; // Room packet bytes a client's inbox entry holds.
}
