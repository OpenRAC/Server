package com.openrac.common.utils.auth;

import io.netty.channel.Channel;
import io.netty.util.AttributeKey;

import com.openrac.common.net.packets.Opcodes;
import com.openrac.common.net.packets.out.AccountPacket;
import com.openrac.common.net.packets.out.ErrorPacket;
import com.openrac.common.system.constants.CapabilityConstants;
import com.openrac.common.system.constants.IdentityConstants;

import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.HexFormat;
import java.util.concurrent.TimeUnit;

/**
 * A challenge lives only on the asking channel. Even failed answers consume it.
 */

public final class LoginProof {
    private static final AttributeKey<LoginProof> pending = AttributeKey.valueOf(LoginProof.class, "pending");
    private static final SecureRandom random = new SecureRandom();

    private final long issued = System.nanoTime();
    private final String challenge;

    /**
     * @param key The server issuing the challenge.
     * @param role The service the proof is for.
     */

    private LoginProof(ServerKey key, Role role) {
        byte[] nonce = new byte[IdentityConstants.NONCE_BYTES];

        random.nextBytes(nonce);

        String body = IdentityConstants.CHALLENGE_DOMAIN + String.join(":", role.name(), key.publicKey(), HexFormat.of().formatHex(nonce),
                Long.toString(Instant.now().getEpochSecond()));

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
        return (features & CapabilityConstants.CLIENT_KEYS) != 0 && isSecure(channel, key) ? CapabilityConstants.FEATURE_KEYS : 0;
    }

    /**
     * Issues a fresh challenge on a negotiated connection.
     * @param channel The asking client.
     * @param key The server identity.
     * @param role The intended service.
     */

    public static void begin(Channel channel, ServerKey key, Role role) {
        // Passwords and proofs must never fall back to plaintext.
        if (!isSecure(channel, key)) {
            refuse(channel);
            return;
        }

        LoginProof login = new LoginProof(key, role);

        channel.attr(pending).set(login);
        channel.writeAndFlush(new AccountPacket(Opcodes.Account.CHALLENGE, login.challenge));
    }

    /**
     * @param channel The connection answering its own challenge.
     * @param answer Root, device, scoped install id, replacement consent, signature and initial certificate.
     * @return Verified possession of a device key, pending account authorization.
     */

    public static Proof consume(Channel channel, String answer) {
        LoginProof login = take(channel);

        // Check the frame before splitting the signed fields.
        if (login == null || answer.length() > IdentityConstants.MAX_ANSWER_LENGTH) return null;

        String[] fields = answer.split(":", IdentityConstants.ANSWER_FIELDS);

        // Sign only the fixed login format that both endpoints understand.
        if (fields.length != IdentityConstants.ANSWER_FIELDS || !PlayerKeys.isValid(fields[0]) || !PlayerKeys.isValid(fields[1])
                || !PlayerKeys.isValid(fields[2]) || !fields[3].matches("[01]")) return null;

        String body = IdentityConstants.LOGIN_DOMAIN + String.join(":", login.challenge, fields[0], fields[1], fields[2], fields[3], PlayerKeys.hash(fields[5]));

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
     * @param channel A connection whose login failed.
     */

    public static void refuse(Channel channel) {
        channel.writeAndFlush(new ErrorPacket(Opcodes.Error.SESSION_INVALID));
    }

    /**
     * @param channel The client answering its challenge.
     * @return Its unexpired challenge, once only.
     */

    private static LoginProof take(Channel channel) {
        LoginProof login = channel.attr(pending).getAndSet(null);

        // Use elapsed time across wall clock adjustments.
        return login != null && System.nanoTime() - login.issued <= TimeUnit.SECONDS.toNanos(IdentityConstants.CHALLENGE_SECONDS) ? login : null;
    }

    /**
     * @param channel The client connection.
     * @param key The server identity, or null on an unconfigured legacy pipeline.
     * @return Whether the client can trust a challenge signed on it.
     */

    private static boolean isSecure(Channel channel, ServerKey key) {
        return key != null && key.secure(channel);
    }

    /**
     * Distinguishes the two services even in single-process mode.
     */

    public enum Role { HUB, GAME }

    /**
     * A player's verified signature and the public data it covers.
     * @param root The player's stable key.
     * @param device The key that signed.
     * @param install The installation's scoped identifier.
     * @param replace Whether the player agreed to end another session.
     * @param certificate What ties the device to the player, or empty.
     */

    public record Proof(String root, String device, String install, boolean replace, String certificate) {}
}
