package com.openrac.common.system.constants;

import com.openrac.common.system.Environment;

/**
 * The hub's port, and the frame, datagram and field sizes both ends of the wire have to agree on.
 */

public class NetworkConstants {
    public static final int HUB_PORT = Environment.getInt("HUB_PORT", 7177); // Where a hub listens.

    public static final int LENGTH_FIELD_LENGTH = 4; // Bytes in the length prefix ahead of each packet.
    public static final int MAX_FRAME_LENGTH = 65_536; // Longest frame accepted, length prefix included.
    public static final int MAX_DATAGRAM_LENGTH = 1_200; // Longest datagram either way, under common path MTUs.

    public static final int BROADCAST = 0; // Data target for every member, as session ids start at 1.
    public static final int RELAY_BYTES = 2048; // Longest RELAY payload a server may allow.

    public static final int ROOM_CHANNEL_CLASS = 2; // A room packet's class byte for the game's channels.
    public static final int MAX_ROOM_PACKET_LENGTH = 0x600; // Room packet bytes a client's inbox entry holds.

    public static final int CHALLENGE_VERSION = 1; // The layout of an INTEGRITY challenge.
    public static final long LATENCY_ANSWER = -1; // Stands for the client's time in a TIME whose nonce follows.

    public static final int SECURE_DATAGRAM_MAGIC = 0xD5524143; // The first four bytes of an encrypted datagram.
    public static final int SECURE_DATAGRAM_VERSION = 1;
    public static final int SECURE_DATAGRAM_HEADER = 22; // Magic, version, kind, session, generation and sequence.
    public static final int SECURE_DATAGRAM_TAG = 16; // The Poly1305 tag after the encrypted body.
    public static final int SECURE_DATAGRAM_OVERHEAD = SECURE_DATAGRAM_HEADER + SECURE_DATAGRAM_TAG;
    public static final int STATE_HEADER = 12; // Generation, sequence and target or sender, ahead of relayed state.
    public static final int PROBE_LENGTH = 8; // A path probe: its serial and the echoed challenge.

    // Repeated movement: several samples and acks in one datagram.
    public static final int MAX_BUNDLE_BYTES = MAX_DATAGRAM_LENGTH - SECURE_DATAGRAM_OVERHEAD;
    public static final int MAX_BUNDLE_ACKS = 24;
    public static final int MAX_BUNDLE_SAMPLES = 32; // The new sample included. Half a second of movement and events.
    public static final int BOT_BUNDLE = 255; // The number of acks that marks movement of bots.
    public static final int BUNDLE_HEADER = 5; // The zero and the number of acks.
    public static final int ACK_LENGTH = 12; // A source, a generation and a sequence.

    // The short form of a bundle, told apart by its fifth byte.
    public static final int COMPACT_UP = 0x81;
    public static final int COMPACT_DOWN = 0x82;
    public static final int COMPACT_UP_HEADER = 14; // Zero, that byte, a generation, wanted and acked seats.
    public static final int COMPACT_DOWN_HEADER = 9; // Zero, that byte, then an ack's generation, presence and sequence.
    public static final int COMPACT_STAMP = 4; // Seat, generation and sequence, ahead of flags and channel.
    public static final int COMPACT_EVERYBODY = 0xFF; // The seat a sample for all others names.

    public static final int MAX_VOICE_DATAGRAM = 400; // Longest voice datagram, the sender's id included.
    public static final int VOICE_HEADER = 8; // Roster revision and frame number, ahead of the audio.

    public static final int MARKER_LENGTH = 12; // A map marker request: generation, id, flags and the point.
    public static final int MARKER_KIND_MASK = 3; // The marker flags' bits for its kind.
    public static final int MARKER_CANCEL = 4; // The marker flags' bit that removes one.
    public static final int MARKER_LOCAL_SHIFT = 3; // The marker flags' first bit for the local player.
    public static final int MAX_MARKER_COORDINATE = 32_768;

    // How much of an address one household or host usually has.
    public static final int IPV4_NETWORK_BITS = 24;
    public static final int IPV6_NETWORK_BITS = 64;

    public static final int MAX_PORT = 65_535;
    public static final int MAX_SERVER_NAME_LENGTH = 32; // A game server's name in REGISTER and the lists.
}
