package com.openrac.server.party;

import io.netty.channel.Channel;
import io.netty.handler.ssl.SslHandler;

import com.openrac.net.NetworkConstants;
import com.openrac.net.packets.MatchState;
import com.openrac.net.packets.Opcodes;
import com.openrac.net.packets.model.Admin;
import com.openrac.net.packets.model.InputBuffer;
import com.openrac.net.packets.model.Invitation;
import com.openrac.net.packets.out.ErrorPacket;
import com.openrac.net.packets.out.PartyPacket;
import com.openrac.server.Constants;
import com.openrac.server.Session;
import com.openrac.server.chat.LobbyRooms;
import com.openrac.server.discovery.Status;
import com.openrac.server.hub.Telemetry;
import com.openrac.system.Environment;
import com.openrac.utils.Clock;
import com.openrac.utils.logger.Log;

import java.nio.BufferUnderflowException;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/** One decision under the membership lock, including legacy direct codes and held seats. */
public final class AdmissionPolicy {
    private static final Set<String> allowed = Arrays.stream(Environment.getString("SERVER_ALLOW_KEYS", "").split(","))
            .map(String::strip).filter(key -> !key.isEmpty()).collect(Collectors.toUnmodifiableSet());
    private static final Map<String, Long> churn = new HashMap<>();

    /** Lazily derives the verifier for a locked server. */

    private static class ServerLock {
        static final Passwords verifier = create();
        private static Passwords create() {
            String secret = Environment.getString("SERVER_PASSWORD", "");
            return secret.isEmpty() ? null : new Passwords(secret);
        }
    }

    static String identity(Session session) {
        if (!session.getPlayerKey().isEmpty()) return "k:" + session.getPlayerKey();
        if (session.getAccountId() > 0) return "a:" + session.getAccountId();
        if (!session.getInstallId().isEmpty()) return "d:" + session.getInstallId();
        return "s:" + session.getId();
    }

    /**
     * @param session Prospective participant.
     * @return Whether this session meets the current region policy.
     */

    public static boolean admitted(Session session) {
        return (!Status.settings().locked() || session.unlocked)
                && (allowed.isEmpty() || allowed.contains(session.getPlayerKey()))
                && (!session.filters() || session.canChat()) && session.refreshLimits();
    }

    /**
     * @param session Joining or hosting player.
     * @param now Monotonic milliseconds.
     * @return Whether the identity may make another admission attempt.
     */

    public static synchronized boolean begin(Session session, long now) {
        churn.values().removeIf(until -> until <= now);
        /* A fast loop of cancellations must not pin the last place in a game. */
        return churn.size() < 8192 && churn.putIfAbsent(identity(session), now + 750) == null;
    }

    /**
     * @param session Prospective participant.
     * @return Whether the session completed a TLS handshake.
     */

    public static boolean secure(Session session) {
        return secureChannel(session.getChannel());
    }

    /**
     * @param channel Client connection.
     * @return Whether TLS is active and authenticated.
     */

    public static boolean secureChannel(Channel channel) {
        com.openrac.identity.ServerKey key = com.openrac.identity.ServerKeys.forChannel(channel);
        if (key != null) return key.secure(channel);
        SslHandler tls = channel.pipeline().get(SslHandler.class);
        return tls != null && tls.handshakeFuture().isSuccess();
    }

    static boolean visible(Party party, Session session) {
        return party.policy.permits(session) && !party.hasKicked(session);
    }

    /** A reservation consumes capacity. A resume already owns its seat and previous password grant. */
    static ErrorPacket check(Party party, Session session, int players, boolean passwordGrant, boolean resume) {
        return check(party, session, players, passwordGrant, resume, false);
    }

    static ErrorPacket check(Party party, Session session, int players, boolean passwordGrant, boolean resume, boolean creator) {
        /* A verified creator renewing its own seat was never a guest on its invitation list. */
        boolean eligible = creator && resume || party.policy.permits(session);
        if (!admitted(session) || party.hasKicked(session) || !eligible
                || !resume && (party.isWaiting() || party.admissionSize() == 0))
            return new ErrorPacket(Opcodes.Error.PARTY_NOT_FOUND);
        if (session.getProtocol() != party.getHost().getProtocol())
            return new ErrorPacket(Opcodes.Error.INCOMPATIBLE, "protocol " + party.getHost().getProtocol());
        if (session.getWidth() < party.getSize() && (session.getWidth() != 0 || party.versioned))
            return new ErrorPacket(Opcodes.Error.INCOMPATIBLE, "width " + party.getSize());
        int denial = party.policy.denial(session, party.getHost(), Clock.now());
        if (denial != 0 && !(resume && (denial == 4 || denial == 5))) {
            if (session.adminProtocol()) return new ErrorPacket(Opcodes.Error.FILTERED, switch (denial) {
                case 1 -> "trust";
                case 2 -> "platform";
                case 3 -> "input";
                case 4 -> "measuring";
                default -> "ping";
            });
            return new ErrorPacket(session.filters() ? Opcodes.Error.FILTERED : Opcodes.Error.PARTY_NOT_FOUND);
        }
        if (party.policy.password() != null) {
            if (!passwordGrant) return new ErrorPacket(Opcodes.Error.PARTY_NOT_FOUND);
            if (!session.filters() || !(resume && session.reconnects()) && !secure(session))
                return new ErrorPacket(Opcodes.Error.SECURE_ONLY);
        }
        if (resume) return null;
        if (party.getState() == MatchState.STARTED && (party.versioned || session.filters() || !party.admitsJoins()))
            return new ErrorPacket(Opcodes.Error.MATCH_STARTED);
        if (party.getPlayers() + PartyController.reserved(party, session, Clock.now()) + players > party.admissionSize() || party.getFreeSlot() < 0)
            return new ErrorPacket(Opcodes.Error.PARTY_FULL);
        return null;
    }

    /**
     * @param session Client requesting admission.
     * @param reason Public refusal code.
     */

    public static void refuse(Session session, Opcodes.Error reason) {
        refuse(session, new ErrorPacket(reason));
    }

    /**
     * @param session Client requesting admission.
     * @param error Refusal to deliver with any private detail intact.
     */

    static void refuse(Session session, ErrorPacket error) {
        Log.info("Admission drop session=" + session.getId() + " reason=" + error.getReason() + ".");
        Telemetry.event(Admin.Kind.REFUSAL, session, null, error.getReason().name(), 0);
        session.send(error);
    }

    private static void channel(Session session, Opcodes.Error reason) {
        synchronized (PartyController.class) {
            if (reason == null) {
                session.unlocked = true;
                if (!admitted(session)) {
                    session.unlocked = false;
                    reason = Opcodes.Error.PARTY_NOT_FOUND;
                } else LobbyRooms.enter(session);
            }
            PartyPacket reply = new PartyPacket(Opcodes.Party.CHANNEL2);
            reply.writeUnsignedByte(reason == null ? 0 : reason.ordinal() + 1);
            session.send(reply);
            Log.info("Channel session=" + session.getId() + " result=" + (reason == null ? "OK" : reason));
        }
    }

    /** Schema followed by bounded fields. No credential is ever copied into a description or advert. */
    public static void receive(Session session, Opcodes.Party op, InputBuffer in) {
        if (!session.filters() || in.readUnsignedByte() != NetworkConstants.POLICY_VERSION) throw new BufferUnderflowException();
        if (op == Opcodes.Party.CHANNEL2) {
            String secret = password(in);
            if (!secure(session)) channel(session, Opcodes.Error.SECURE_ONLY);
            else if (!session.canChat() || session.getParty() != null) channel(session, Opcodes.Error.NOT_LOGGED_IN);
            else if (!Status.settings().locked()) channel(session, null);
            else Passwords.compute(session, () -> {
                Passwords verifier = ServerLock.verifier;
                return verifier == null ? Opcodes.Error.PARTY_NOT_FOUND : verifier.check(session, secret);
            }, error -> channel(session, error));
            return;
        }
        if (!admitted(session)) {
            refuse(session, Opcodes.Error.PARTY_NOT_FOUND);
            return;
        }
        if (op == Opcodes.Party.RESERVED) {
            if (in.size() != Long.BYTES) throw new BufferUnderflowException();
            PartyController.confirm(session, in.readLong(), Clock.now());
            return;
        }
        String family = in.readStrictString(Constants.MAX_FAMILY_LENGTH);
        if (!family.equals("rac3-60-1")) throw new BufferUnderflowException();
        int locals = in.readUnsignedByte();
        if (locals < 1 || locals > 2) throw new BufferUnderflowException();
        if (op == Opcodes.Party.LIST2) {
            if (in.size() != 0) throw new BufferUnderflowException();
            ListingV2.send(session, family, locals);
        } else if (op == Opcodes.Party.CREATE2) {
            int capacity = in.readUnsignedByte();
            String name = in.readStrictString(64);
            PartyPolicy policy = PartyPolicy.read(in);
            if (session.adminProtocol()) policy = policy.extended(in);
            String secret = password(in);
            if ((!policy.blocked().isEmpty() || !policy.allowed().isEmpty()) && !secure(session)) {
                refuse(session, Opcodes.Error.SECURE_ONLY);
                return;
            }
            if (capacity < locals || capacity > Constants.MAX_SLOTS || locals > session.getWidth() || !policy.matches(session.card())
                    || (!policy.blocked().isEmpty() || !policy.allowed().isEmpty()) && session.getPlayerKey().isEmpty()) {
                refuse(session, Opcodes.Error.FILTERED);
                return;
            }
            String description = name.replaceAll("[^ -~]", "").strip();
            String title = description.substring(0, Math.min(description.length(), Constants.MAX_DESCRIPTION_LENGTH));
            if (secret.isEmpty()) PartyController.create2(session, title, family, locals, capacity, policy);
            else if (!secure(session)) refuse(session, Opcodes.Error.SECURE_ONLY);
            else PartyController.createLocked(session, title, family, locals, capacity, policy, secret);
        } else {
            int route = in.readUnsignedByte();
            String code = in.readStrictString(Constants.CODE_LENGTH);
            int revision = in.readInt();
            String secret = password(in);
            if (route > NetworkConstants.JOIN_INVITE || (route == NetworkConstants.JOIN_FIND) != code.isEmpty()
                    || (route == NetworkConstants.JOIN_FIND && (revision != 0 || !secret.isEmpty()))) throw new BufferUnderflowException();
            // A social invitation locates a room without granting admission.
            if (route == NetworkConstants.JOIN_INVITE && !Invitation.valid(code)) refuse(session, Opcodes.Error.PARTY_NOT_FOUND);
            else if (!secret.isEmpty() && !secure(session)) refuse(session, Opcodes.Error.SECURE_ONLY);
            else PartyController.request(session, family, locals, code.toUpperCase(Locale.ROOT), revision, secret);
        }
    }

    private static String password(InputBuffer in) {
        String secret = in.readStrictString(NetworkConstants.PASSWORD_BYTES);
        if (in.size() != 0 || secret.chars().anyMatch(Character::isISOControl)) throw new BufferUnderflowException();
        return secret;
    }
}
