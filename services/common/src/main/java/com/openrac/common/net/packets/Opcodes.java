package com.openrac.common.net.packets;

import com.openrac.common.utils.EnumUtils;

/**
 * Opcodes grouped by the packet that carries them. Each ordinal is the byte written right after the
 * packet id, so values are only ever appended.
 */

public final class Opcodes {

    private Opcodes() {}

    /**
     * Opcodes of the RESULTS packet. Negotiated separately on the game and indexer links.
     */

    public enum Results {
        START, // Server opens a match and its sequence of reports.
        CHECKPOINT, // Host reports the scores so far.
        FINAL, // Host reports the final scoreboard.
        SIGNED_RESULT, // The server's signed record, for players and the hub.
        ACK, // The receiver's answer to one signed record.
        INDEX; // The sender answers verified ladder reads.

        /**
         * Resolves a results opcode from its byte.
         * @param id The opcode byte read from the wire.
         * @return The matching opcode, or null if the byte is out of range.
         */

        public static Results get(int id) {
            return EnumUtils.get(values(), id);
        }
    }

    /**
     * Opcodes of the PARTY packet: creating, joining, listing and running parties.
     */

    public enum Party {
        CREATE, // Client asks for a new party it hosts.
        JOIN, // Client joins a party by its code.
        LEAVE, // Client leaves its party.
        INFO, // Server describes the party to a new member.
        JOINED, // Server tells members someone joined.
        LEFT, // Server tells members someone left.
        END, // Server tells members the host left.
        FIND, // Client joins any party with room, or hosts a new one.
        LIST, // Client asks for the parties it could join, and gets them.
        HOST_CHANGED, // Host names its successors or declines; the server says who hosts.
        RESUME, // Client rejoins after a drop; members hear who left and returned.
        KICK, // The host asks the server to remove a member.
        KICKED, // Server tells a member the host removed it.
        ADVERT, // Host sets the opaque bytes party lists show with its party.
        SLOTS, // Server tells slot readers each member's stable slot.
        STATE, // Host says whether its match is staging or started.
        LOADING, // Client says it may be silent a while, loading a map.
        CREATE2, JOIN2, LIST2, CHANNEL2, RESERVED, ACTION, RECEIPT, EVIDENCE, ROLES;

        /**
         * Resolves a party opcode from its byte.
         * @param id The opcode byte read from the wire.
         * @return The matching opcode, or null if the byte is out of range.
         */

        public static Party get(int id) {
            return EnumUtils.get(values(), id);
        }
    }

    /**
     * The UI packet's opcodes: a game's lobby screens and the actions chosen on them.
     */

    public enum Ui {
        GET, // Client asks for its game family's screens.
        DESCRIPTION, // Server sends the screens, or none for the game's own.
        ACTION, // Client chose a server action on a screen.
        NOTICE; // Server answers an action with a line to show.

        /**
         * Resolves a UI opcode from its byte.
         * @param id The opcode byte read from the wire.
         * @return The matching opcode, or null if the byte is out of range.
         */

        public static Ui get(int id) {
            return EnumUtils.get(values(), id);
        }
    }

    /**
     * Reasons the ERROR packet gives for a refused party or hub request.
     */

    public enum Error {
        PARTY_NOT_FOUND,
        PARTY_FULL,
        ALREADY_IN_PARTY,
        NOT_IN_PARTY,
        NOT_HOST,
        RESUME_REFUSED, // Its slot is gone, or the token is wrong.
        OTHER_GAME, // The party plays another game family; its family follows.
        REGION_KEY, // The hub asks servers for a key this one lacks.
        HUB_FULL, // The hub lists as many servers as it takes.
        WRONG_PASSWORD, // The account exists and the password is not its own.
        INVALID_ACCOUNT, // The name or password breaks the hub's rules.
        SESSION_INVALID, // The session token is unknown, expired or ended.
        TRY_LATER, // Too many attempts, or the hub cannot answer now.
        NOT_LOGGED_IN, // Writing stats needs an account login on this connection.
        MATCH_STARTED, // The party's match is running and takes nobody new.
        INCOMPATIBLE, // The client cannot play with that party; what differs follows.
        ALREADY_PLAYING, // Another session needs signed consent to close.
        MODS, // Turn off mods before logging in.
        GAME_DATA, // The submitted match data differs.
        ROOM_PASSWORD, POLICY_CHANGED, FILTERED, SECURE_ONLY, RESERVATION_EXPIRED, ADDRESS_LIMIT;

        /**
         * Resolves an error reason from its byte.
         * @param id The opcode byte read from the wire.
         * @return The matching reason, or null if the byte is out of range.
         */

        public static Error get(int id) {
            return EnumUtils.get(values(), id);
        }
    }

    /**
     * Opcodes of the HUB packet: a game server's link to the hub that lists it.
     */

    public enum Hub {
        REGISTERED, // Hub tells a server it is listed, and under which id.
        STATUS, // Server heartbeat with its players and parties.
        CLOSING, // Server is shutting down, so the hub stops listing it.
        VERIFY, // Server asks who a player's session token belongs to.
        VERIFIED, // Hub answers VERIFY with the account, or none.
        RESULT, // Server reports a finished game for the history and stats.

        NAMES, // Name directory request and the pages answering it.
        NAMES_CHANGED, // Hub tells subscribers the name directory changed.
        NAME_SNAPSHOT; // Empty request, then ordered signed checkpoint fragments.

        /**
         * Resolves a hub opcode from its byte.
         * @param id The opcode byte read from the wire.
         * @return The matching opcode, or null if the byte is out of range.
         */

        public static Hub get(int id) {
            return EnumUtils.get(values(), id);
        }
    }

    /**
     * Opcodes of the SERVERS packet: the hub keeping a client's server list current.
     */

    public enum Servers {
        WATCH, // Client asks for every listed server now, then each change.
        ADDED, // Hub describes a server that joined the list.
        CHANGED, // Hub gives a listed server's new player and party counts.
        REMOVED; // Hub says a server left the list.

        /**
         * Resolves a servers opcode from its byte.
         * @param id The opcode byte read from the wire.
         * @return The matching opcode, or null if the byte is out of range.
         */

        public static Servers get(int id) {
            return EnumUtils.get(values(), id);
        }
    }

    /**
     * Opcodes of the ACCOUNT packet: logging in at the hub, and proving it at a server.
     */

    public enum Account {
        LOGIN, // Client logs in by name and password, registering a new name.
        LOGGED_IN, // Hub or server says who the client is now.
        TOKEN, // Client proves its hub login to a server.
        LOGOUT, // Client ends its session at the hub.
        BEGIN,
        CHALLENGE,
        PROOF,
        GUEST,
        IDENTITY,
        REPLY,
        BOT; // A bot logs in at a server with its host's ticket.

        /**
         * Resolves an account opcode from its byte.
         * @param id The opcode byte read from the wire.
         * @return The matching opcode, or null if the byte is out of range.
         */

        public static Account get(int id) {
            return EnumUtils.get(values(), id);
        }
    }

    /**
     * Opcodes of the STATS packet: a player's totals and the game's own ladders, kept by the hub.
     * Each LADDER and CAREER opcode answers one of the game's Medius stats requests.
     */

    public enum Stats {
        TOTALS, // A player's games, wins, kills, deaths and score in a family.
        LADDER_WRITE, // Client stores its own ladder values (LADDER_STATS_WRITE).
        LADDER_READ, // An account's ladder values (LADDER_STATS_READ).
        LADDER_PAGE, // A page of the ladder sorted by one value (LADDER_PAGE).
        LADDER_POSITION, // Where an account stands on the ladder (LADDER_POSITION).
        CAREER_WRITE, // Client stores its own career bytes (CAREER_STATS_UPLOAD).
        CAREER_READ; // An account's career bytes, as account info shows them.

        /**
         * Resolves a stats opcode from its byte.
         * @param id The opcode byte read from the wire.
         * @return The matching opcode, or null if the byte is out of range.
         */

        public static Stats get(int id) {
            return EnumUtils.get(values(), id);
        }
    }

    /**
     * Opcodes of the INTEGRITY packet: the game data check between the server and the clients.
     */

    public enum Integrity {
        FIRST_CHALLENGE, // Server asks for digests once maps have loaded.
        CHALLENGE, // Server asks for digests again during a match.
        ANSWER, // Client sends its digest.
        RELEASE, // Server lets the members start after the first round passed.
        OBSERVE, // Server announces the fair-play generation to opted-in members.
        CLAIM, // A client submits a compact observation for review.
        ACTIVITY; // Its own recent input, summarized to one bit per seat.

        /**
         * Resolves an integrity opcode from its byte.
         * @param id The opcode byte read from the wire.
         * @return The matching opcode, or null if the byte is out of range.
         */

        public static Integrity get(int id) {
            return EnumUtils.get(values(), id);
        }
    }

    /**
     * Kinds of secure UDP datagram, written as the byte after the version.
     */

    public enum Datagram {
        BIND, // Client names the endpoint and whether it listens.
        VOICE, // One voice frame.
        STATE, // A relay state probe or envelope.
        STATUS, // Server feedback to the sender of voice.
        INPUT; // One message of a campaign's input channel.

        /**
         * Resolves a datagram kind from its byte.
         * @param id The kind byte read from the wire.
         * @return The matching kind, or null if the byte is out of range.
         */

        public static Datagram get(int id) {
            return EnumUtils.get(values(), id);
        }
    }

    /**
     * What the server answers in a WHISPER packet.
     */

    public enum Whisper {
        GONE, // The player named cannot be reached.
        LINE // The whisper itself, for both ends.
    }

    /**
     * What a client asks in a ROOMS packet.
     */

    public enum RoomRequest {
        SWITCH, // Move to another public room.
        BLOCKS, // Replace the players this one has blocked.
        PROBE, // Send a clock sample to the party's host.
        ECHO; // The host returns a member's clock sample.

        /**
         * Resolves a room request from its byte.
         * @param id The opcode byte read from the wire.
         * @return The matching request, or null if the byte is out of range.
         */

        public static RoomRequest get(int id) {
            return EnumUtils.get(values(), id);
        }
    }

    /**
     * What the server sends in a ROOMS packet.
     */

    public enum RoomReply {
        LIST, // Every room, and the one the player is in.
        COUNTS, // The rooms whose member counts changed.
        LINE, // A line said before the player came in.
        REFUSED, // The room asked for is full or unknown.
        PROBE, // A member's clock sample, for the host.
        ECHO // The sample the host returned, for the member.
    }

    /**
     * Opcodes of the MAPS packet: a server's custom maps and how players get them.
     */

    public enum Maps {
        OFFER, // Server lists its maps and gives the ticket to download them.
        ROOM_MAP, // Host picks the room's map; members hear which it is.
        PROGRESS, // Client says how far it is with the room's map.
        MEMBER, // Server passes that on to the other members.
        GET, // First and only frame of a download's own connection.
        DATA, // A piece of the file.
        REFUSED; // Why there is no download, before the server closes.

        /**
         * Resolves a maps opcode from its byte.
         * @param id The opcode byte read from the wire.
         * @return The matching opcode, or null if the byte is out of range.
         */

        public static Maps get(int id) {
            return EnumUtils.get(values(), id);
        }
    }

    /**
     * What a client asks in an INVITE packet.
     */

    public enum InviteRequest {
        SEND, // Invite a player to the sender's game.
        ACCEPT, // Take an invitation, with the local players coming.
        DECLINE, // Turn an invitation down.
        JOIN, // Join a friend's open game.
        DIRECTORY, // List the players online, after a session id.
        BOT_TICKET, // A host asks for the ticket of one bot.
        BOT_FOLLOW; // A bot asks for its place in its host's game.

        /**
         * Resolves an invite request from its byte.
         * @param id The opcode byte read from the wire.
         * @return The matching request, or null if the byte is out of range.
         */

        public static InviteRequest get(int id) {
            return EnumUtils.get(values(), id);
        }
    }

    /**
     * What the server sends in an INVITE packet.
     */

    public enum InviteReply {
        INVITATION, // Somebody invites the player.
        REMOVED, // An invitation is answered, withdrawn or out of time.
        STATUS, // Whether the player's own invitation went out.
        DIRECTORY, // A page of the players online.
        GAME, // The game an accepted invitation leads to.
        BOT_LIMIT, // How many bots the host's game may have.
        BOT_TICKET // One bot's ticket, empty when there is no place.
    }
}
