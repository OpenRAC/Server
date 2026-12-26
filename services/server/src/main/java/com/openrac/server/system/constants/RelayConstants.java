package com.openrac.server.system.constants;

import com.openrac.common.system.Environment;
import com.openrac.common.system.constants.NetworkConstants;
import com.openrac.server.game.relay.RelayAuthority;

/**
 * Game traffic between a party's members: the frame size, the rates of state, events and bytes per
 * connection, how far a slow receiver may fall behind, what a broken connection gets again and how
 * often drops and totals are logged.
 */

public class RelayConstants {
    // Payload bytes of a relayed frame that is not a room packet.
    public static final int MAX_RELAY_LENGTH = Math.clamp(Environment.getInt("MAX_RELAY_LENGTH", NetworkConstants.RELAY_BYTES), 0, NetworkConstants.RELAY_BYTES);

    // Rate limits per connection: a burst, then the steady rate per second.
    public static final int DATA_BURST = Environment.getInt("DATA_BURST", 480); // Two players' packets at 60 Hz, plus events.
    public static final int DATA_PER_SECOND = Environment.getInt("DATA_PER_SECOND", 240);
    public static final int RELAY_BURST = Environment.getInt("RELAY_BURST", 600); // Movement a newer frame replaces.
    public static final int RELAY_PER_SECOND = Environment.getInt("RELAY_PER_SECOND", 300);

    /* Every relayed frame, events included, draws from these. Play sends a few dozen frames a
       second, so only a client gone wrong reaches them. */
    public static final int RELAY_FLOOD_BURST = Environment.getInt("RELAY_FLOOD_BURST", 4000);
    public static final int RELAY_FLOOD_PER_SECOND = Environment.getInt("RELAY_FLOOD_PER_SECOND", 2000);
    public static final int RELAY_BYTES_BURST = Environment.getInt("RELAY_BYTES_BURST", 1_048_576);
    public static final int RELAY_BYTES_PER_SECOND = Environment.getInt("RELAY_BYTES_PER_SECOND", 524_288);

    public static final int RELAY_BACKLOG_BYTES = Environment.getInt("RELAY_BACKLOG_BYTES", 8_388_608); // Waiting for one receiver, then it is closed.

    /* Kinds only a party's host sends: log, enforce (drop from others) or off. Logging first shows
       whether any client sends them legitimately. */
    public static final RelayAuthority RELAY_AUTHORITY = RelayAuthority.get(Environment.getString("RELAY_AUTHORITY", "log"));

    // Where the game's own frames keep what the relay reads.
    public static final int LOCAL_PLAYERS = 2; // The game's stream names two players per console.
    public static final int STREAM_NUMBER_OFFSET = 0x16; // From the message: the packet's number, which its parts share.
    public static final int STREAM_ORDINAL_OFFSET = 0x17; // From the message: the high byte of its word at +0x14.
    public static final int STREAM_VIEW_MASK = 0x0C; // In that byte: what the first words are.
    public static final int STREAM_PART = 0x08; // There: only the first ticks are real.
    public static final int STREAM_ODD_MASK = 0xC0; // In a part's byte: one or three ticks, not two.
    public static final int STREAM_ONE_TICK = 0x40; // Under that mask: a single tick.
    public static final int STREAM_TICKS = 4; // In a whole packet.
    public static final int STREAM_FULL = 0x01; // In that byte: a full state follows the ticks.
    public static final int RELIABLE_SEND_FLAGS = 0x50; // Typed send flags that ask for every copy to arrive.

    // What the encryption and the stamp leave of a datagram.
    public static final int MAX_STATE_BYTES = NetworkConstants.MAX_DATAGRAM_LENGTH - NetworkConstants.SECURE_DATAGRAM_OVERHEAD - NetworkConstants.STATE_HEADER;

    // Movement kept while a receiver does not read.
    public static final int HELD_SAMPLES = 256; // Of all players together, enough for eight.
    public static final int MAX_HELD_SAMPLES = 16; // Of each player, a second of it.
    public static final int LEAST_HELD_SAMPLES = 4;

    // Relayed frames kept per player for a connection that breaks.
    public static final int REPLAY_PLAYER_BYTES = 16_384; // For each player in the party.
    public static final int REPLAY_LEAST_PLAYERS = 8; // A smaller party gets as much as this many.
    public static final int REPLAY_FRAME_BYTES = 64; // What each takes of that besides its payload.
    public static final long REPLAY_MILLIS = 120_000L;

    public static final int STATS_LOG_SECONDS = Environment.getInt("STATS_LOG_SECONDS", 10); // Between party statistics lines.
}
