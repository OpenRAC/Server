package com.openrac.identity;

import io.netty.channel.Channel;
import io.netty.util.AttributeKey;

import com.openrac.net.NetworkConstants;
import com.openrac.net.packets.Opcodes;
import com.openrac.net.packets.out.AccountPacket;
import com.openrac.net.packets.out.ErrorPacket;

import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.concurrent.TimeUnit;

/**
 * A challenge lives only on the asking channel. Even failed answers consume it.
 */

public final class Login {
    private static final AttributeKey<Login> pending = AttributeKey.valueOf(Login.class, "pending");
    private static final SecureRandom random = new SecureRandom();

    private final long issued = System.nanoTime();
    private final String challenge;

    /**
     * @param key The server issuing the challenge.
     * @param role The service the proof is for.
     */

    private Login(ServerKey key, Role role) {
        byte[] nonce = new byte[32];

        random.nextBytes(nonce);
        String body = "openrac-challenge-v1:" + role + ":" + key.publicKey() + ":" + PlayerKeys.hex.formatHex(nonce) + ":" + Instant.now().getEpochSecond();

        challenge = body + ":" + key.sign(body.getBytes(StandardCharsets.UTF_8));
    }

    /**
     * @param channel The greeted client.
     * @param key The server identity.
     * @param features The client's HELLO flags.
     * @return The extra feature bit advertised to key clients.
     */

    public static int feature(Channel channel, ServerKey key, int features) {
        // Old clients expect the exact existing UDP offer.
        return (features & NetworkConstants.CLIENT_KEYS) != 0 && key != null && key.secure(channel) ? NetworkConstants.FEATURE_KEYS : 0;
    }

    /**
     * Issues a fresh challenge on a negotiated connection.
     * @param channel The asking client.
     * @param key The server identity.
     * @param role The intended service.
     */

    public static void begin(Channel channel, ServerKey key, Role role) {
        // Passwords and proofs must never fall back to plaintext.
        if (key == null || !key.secure(channel)) {
            refuse(channel);
            return;
        }

        Login login = new Login(key, role);

        channel.attr(pending).set(login);
        channel.writeAndFlush(new AccountPacket(Opcodes.Account.CHALLENGE, login.challenge));
    }

    /**
     * @param channel The connection answering its own challenge.
     * @param answer Root, device, scoped install id, replacement consent, signature and initial certificate.
     * @return Verified possession of a device key, pending account authorization.
     */

    public static Proof consume(Channel channel, String answer) {
        Login login = take(channel);

        // Check the frame before splitting the signed fields.
        if (login == null || answer.length() > 1024) return null;

        String[] fields = answer.split(":", 6);

        // Sign only the fixed login format that both endpoints understand.
        if (fields.length != 6 || !PlayerKeys.valid(fields[0]) || !PlayerKeys.valid(fields[1]) || !PlayerKeys.valid(fields[2])
                || !fields[3].matches("[01]")) return null;

        String body = "openrac-login-v1:" + login.challenge + ":" + String.join(":", fields[0], fields[1], fields[2], fields[3], PlayerKeys.hash(fields[5]));

        // A public account record alone cannot prove possession.
        if (!PlayerKeys.verify(fields[1], body, fields[4])) return null;

        return new Proof(fields[0], fields[1], fields[2], fields[3].equals("1"), fields[5]);
    }

    /**
     * @param channel The client choosing guest play.
     * @return Whether this connection still had a fresh challenge.
     */

    public static boolean guest(Channel channel) {
        return take(channel) != null;
    }

    /**
     * @param channel The client answering its challenge.
     * @return Its unexpired challenge, once only.
     */

    private static Login take(Channel channel) {
        Login login = channel.attr(pending).getAndSet(null);

        // Use elapsed time across wall clock adjustments.
        return login != null && System.nanoTime() - login.issued <= TimeUnit.SECONDS.toNanos(60) ? login : null;
    }

    /**
     * @param channel A connection whose login failed.
     */

    public static void refuse(Channel channel) {
        channel.writeAndFlush(new ErrorPacket(Opcodes.Error.SESSION_INVALID));
    }

    /**
     * Distinguishes the two services even in single-process mode.
     */

    public enum Role { HUB, GAME }

    /**
     * A player's verified signature and the public data it covers.
     */

    public record Proof(String root, String device, String install, boolean replace, String certificate) {}
}
