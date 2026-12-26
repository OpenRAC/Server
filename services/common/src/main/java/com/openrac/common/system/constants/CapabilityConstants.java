package com.openrac.common.system.constants;

/**
 * The bits each end announces so the other never sends it something it cannot read. A bit, once
 * shipped, keeps its value and its meaning.
 */

public class CapabilityConstants {
    // The UDP offer's feature byte: which requests this service takes.
    public static final int FEATURE_KICK = 1; // The server takes KICK.
    public static final int FEATURE_RESUME = 2; // The server takes RESUME.
    public static final int FEATURE_ADVERT = 4; // The server takes ADVERT.
    public static final int FEATURE_RELAY = 8; // The server takes RELAY.
    public static final int FEATURE_REGIONS = 16; // The hub answers REGIONS.
    public static final int FEATURE_UI = 32; // The server answers UI.
    public static final int FEATURE_SERVERS = 64; // The hub streams SERVERS.
    public static final int FEATURE_KEYS = 128; // ACCOUNT supports signed logins.

    // HELLO's client byte: what this client does and reads.
    public static final int CLIENT_RESUMES = 1; // Comes back with RESUME after a drop.
    public static final int CLIENT_SLOTS = 2; // Reads SLOTS.
    public static final int CLIENT_KEEPS_ALIVE = 4; // Sends TIME every few seconds.
    public static final int CLIENT_KEYS = 8; // Requests player keys.
    public static final int CLIENT_INTEGRITY = 16; // Understands map data challenges.
    public static final int CLIENT_POLICY = 32; // Receives a game server policy digest after the resume token.
    public static final int CLIENT_CHAT = 64; // Appended offer byte, chat, cards and session roster.
    public static final int CLIENT_EXTENDED = 128; // HELLO ends with an extra u32 after the mod declaration.

    // HELLO's extension word, present only with CLIENT_EXTENDED.
    public static final int EXT_SECURE_UDP = 1; // Asks for datagram keys over authenticated TLS.
    public static final int EXT_VOICE = 2; // Party voice over secure UDP.
    public static final int EXT_RELAY_STATE = 4; // Movement over secure UDP.
    public static final int EXT_PING = 8; // Team markers.
    public static final int EXT_RESULTS = 16; // Signed results and the verified index.
    public static final int EXT_FILTERS = 32; // Room policy and moderation.
    public static final int EXT_NOTICES = 64; // Structured operator notices.
    public static final int EXT_ROOMS = 128; // Named lobbies, private text, host probes and TLS resume.
    public static final int EXT_ADMIN = 256; // In-game administration over TLS.
    public static final int EXT_INVITES = 512; // Invitations inside the game.
    public static final int EXT_FAIRPLAY = 0x400; // Optional fair-play observations.
    public static final int EXT_SCORE_PING = 0x800; // Party round trips on TIME replies.
    public static final int EXT_MODERATOR = 0x1000; // Accepts the moderator role byte in rosters.
    public static final int EXT_VOICE_MUTE = 0x2000; // Receives voice mute updates.
    public static final int EXT_QUICK_MATCH = 0x4000; // Asks for a personal Quick Match preference.
    public static final int EXT_STATE_REPEAT = 0x8000; // Repeats movement over UDP until it is confirmed.
    public static final int EXT_MAPS = 0x10000; // Asks for custom maps.
    public static final int EXT_LATE_JOIN = 0x20000; // Joins running matches and takes players who do.
    public static final int EXT_BOTS = 0x40000; // Runs bots for its own game.
    public static final int EXT_STATE_COMPACT = 0x80000; // Repeated movement in its short form, at two rates.
    public static final int EXT_CAMPAIGN = 0x100000; // Deadlocked's campaign together, with its input over UDP.

    // The game offer's final byte, present only for CLIENT_CHAT.
    public static final int OFFER_CHAT = 1; // Chat, cards and rosters.
    public static final int OFFER_FILTERS = 2; // Room policy and moderation.
    public static final int OFFER_LOCKED = 4; // The channel's password is still due.
    public static final int OFFER_NOTICES = 8; // Structured notice trailers.
    public static final int OFFER_ROOMS = 16; // Lobby rooms and whispers.
    public static final int OFFER_INVITES = 32; // Invitations inside the game.
    public static final int OFFER_RECONNECT = 64; // TLS resume with the token alone.
    public static final int OFFER_QUICK_MATCH = 128; // LIST2 marks a suitable host.
}
