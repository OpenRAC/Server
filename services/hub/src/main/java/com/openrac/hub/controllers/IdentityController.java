package com.openrac.hub.controllers;

import io.netty.channel.Channel;

import com.openrac.common.database.accounts.AccountRow;
import com.openrac.common.net.packets.Opcodes;
import com.openrac.common.net.packets.out.AccountPacket;
import com.openrac.common.utils.auth.LoginProof;
import com.openrac.common.utils.auth.PlayerKeys;
import com.openrac.hub.directory.Directory;
import com.openrac.hub.directory.Profile;
import com.openrac.hub.model.Refusal;
import com.openrac.hub.social.SocialLimits;
import com.openrac.hub.worker.BackgroundWorker;

import java.net.InetAddress;
import java.time.Instant;

/**
 * Logs players in with their keys, lets guests in without one, and takes the launcher's requests to
 * the name directory.
 */

public final class IdentityController {
    private IdentityController() {}

    /**
     * Checks a signed login.
     * @param channel The connection answering its own challenge.
     * @param answer The device's proof.
     */

    public static void prove(Channel channel, String answer) {
        LoginProof.Proof proof = LoginProof.consume(channel, answer);
        Directory directory = DirectoryController.getDirectory();

        // Bad answers consume their nonce before any account lookup.
        if (proof == null || directory == null) {
            LoginProof.refuse(channel);
            return;
        }

        try {
            synchronized (directory.getLog()) {
                Profile profile = directory.getLog().authorize(proof);

                // A revoked device might still hold a valid signing key.
                if (profile == null || LoginController.getAccount(channel) != null || isRefused(channel, profile, proof)) {
                    LoginProof.refuse(channel);
                    return;
                }

                // An unnamed player has no ladder row to write yet.
                if (profile.id() != 0)
                    LoginController.bind(channel, new AccountRow(profile.id(), profile.getDisplayName(), null), proof.root());

                channel.writeAndFlush(new AccountPacket(profile.id(), profile.getDisplayName(), "", false));
            }
        } catch (IllegalArgumentException invalid) {
            LoginProof.refuse(channel);
        }
    }

    /**
     * Lets a client in without an account or ladder access.
     * @param channel The guest's connection.
     * @param name The requested guest label.
     * @param install The server-scoped device id.
     */

    public static void admitGuest(Channel channel, String name, String install) {
        Directory directory = DirectoryController.getDirectory();

        // A guest cannot retain a previous account's stats rights.
        LoginController.release(channel);

        // Guests need a valid guest login and a well-formed install id.
        if (!LoginProof.guest(channel) || directory == null || !PlayerKeys.isValid(install)
                || PolicyController.getPolicy().limits(0, "", install, channel.remoteAddress()).banned()) {
            LoginProof.refuse(channel);
            return;
        }

        channel.writeAndFlush(new AccountPacket(0, directory.getLog().createGuestName(name, install), "", false));
    }

    /**
     * Runs a launcher's name, device or home request.
     * @param channel The client's connection, which gets the answer.
     * @param address The address charged for password failures.
     * @param request The public operation.
     * @param password A separate old password, never included in a signed record.
     */

    public static void request(Channel channel, InetAddress address, String request, String password) {
        Directory directory = DirectoryController.getDirectory();

        // A migration password must never cross a legacy connection.
        if (directory == null || !directory.getKey().secure(channel)) {
            LoginProof.refuse(channel);
            return;
        }

        BackgroundWorker.run(channel, () -> channel.writeAndFlush(new AccountPacket(Opcodes.Account.REPLY, answer(directory, address, request, password))));
    }

    /**
     * @param directory The directory.
     * @param address The address charged for password failures.
     * @param request The public operation.
     * @param password The old password, or empty.
     * @return The directory's reply, or the code of its refusal.
     */

    private static String answer(Directory directory, InetAddress address, String request, String password) {
        try {
            // Recheck inside the worker to cover queued attempts.
            Refusal.BUSY.unless(password.isEmpty() || !AttemptController.isExhausted(address));

            return ScopedValue.where(SocialLimits.SOURCE, address == null ? "" : address.getHostAddress())
                    .call(() -> directory.request(request, password, Instant.now().getEpochSecond(), address));
        } catch (IllegalArgumentException refused) {
            // Only a wrong password counts as a guess.
            if (Refusal.PASSWORD.isCause(refused)) AttemptController.countFailure(address);

            return Refusal.getPublicCode(refused);
        }
    }

    /**
     * @param channel The connection.
     * @param profile The identity that logs in.
     * @param proof Its proof, which names the installation too.
     * @return Whether the policy keeps it out.
     */

    private static boolean isRefused(Channel channel, Profile profile, LoginProof.Proof proof) {
        return LoginController.isBlocked(channel, profile.id(), proof.root())
                || PolicyController.getPolicy().limits(profile.id(), proof.root(), proof.install(), channel.remoteAddress()).banned();
    }
}
