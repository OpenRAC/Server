package com.openrac.common.net.packets.model.events;

/**
 * What a {@link ServerEvent} is about. Reports, history and subscriptions share the names.
 */

public enum EventKind {
    ROOM, // A room opened, changed state, finished a match or closed.
    JOIN, // A player entered a room.
    LEAVE, // A player left a room.
    REFUSAL, // Requests refused or dropped, counted per interval.
    MOD_REFUSAL, // A client with mods was turned away.
    INTEGRITY, // A game data check ended.
    HOST_MIGRATION, // A room got another host.
    OFFLINE_CONVERSION, // The host left with nobody to take over.
    DISCONNECT, // A connection dropped.
    CRASH, // A client stopped answering while its link stayed open.
    ADMIN_ACTION, // Staff acted.
    SUSPICIOUS // A fair-play observation for review.
}
