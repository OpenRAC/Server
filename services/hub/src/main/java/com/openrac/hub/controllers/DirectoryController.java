package com.openrac.hub.controllers;

import io.netty.channel.Channel;

import com.openrac.common.net.packets.model.admin.AdminOpcode;
import com.openrac.common.net.packets.model.admin.AdminReply;
import com.openrac.common.net.packets.model.players.NameRemoval;
import com.openrac.common.net.packets.model.social.SocialRequest;
import com.openrac.common.net.packets.model.web.WebRequest;
import com.openrac.common.net.packets.out.AdminPacket;
import com.openrac.common.utils.auth.ServerKey;
import com.openrac.common.utils.logger.Log;
import com.openrac.hub.directory.Directory;
import com.openrac.hub.directory.PublicArchive;
import com.openrac.hub.system.constants.DirectoryConstants;
import com.openrac.hub.worker.BackgroundWorker;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Instant;
import java.util.function.LongFunction;

/**
 * Holds the signed name directory, and runs the requests that reach it over the API's private link.
 */

public final class DirectoryController {
    private static volatile Directory directory; // Null until the hub's key is known.

    private DirectoryController() {}

    /**
     * Loads the signed log, after the accounts and the TLS key.
     * @param key The same signing identity that answers the hub's challenges.
     */

    public static void load(ServerKey key) {
        Directory loaded = new Directory(AccountController.getStorage(), key);
        String archive = DirectoryConstants.getImportFolder();

        // Only an explicitly configured empty hub imports public records.
        if (loaded.getLog().getSize() == 0 && !archive.isBlank()) {
            try {
                loaded.restore(Path.of(archive));
            } catch (IOException exception) {
                throw new IllegalStateException("Cannot import the name archive.", exception);
            }
        }

        directory = loaded;
    }

    /**
     * Forgets the directory, whose storage was replaced.
     */

    static void unload() {
        directory = null;
    }

    /**
     * Signs the public removal of a name.
     * @param channel The API's link, which gets the outcome.
     * @param request The account, its name and the public reason.
     */

    public static void removeName(Channel channel, NameRemoval request) {
        answer(channel, now -> new AdminReply(0, directory.removeName(request, now)));
    }

    /**
     * Runs a website request. The directory serializes it with launcher approvals.
     * @param channel The API's link, which gets the reply.
     * @param request The operation and the account the website checked.
     */

    public static void answerWebsite(Channel channel, WebRequest request) {
        answer(channel, now -> directory.web(request, now));
    }

    /**
     * Runs an operator's request on a clan, a recovery or a mirror.
     * @param channel The API's link, which gets the reply.
     * @param request The operation and the revision the operator reviewed.
     */

    public static void administer(Channel channel, SocialRequest request) {
        answer(channel, now -> directory.administer(request, now));
    }

    /**
     * Writes the public name archive, without any repository credentials.
     * @param folder The hub's public export directory.
     */

    public static void export(Path folder) {
        Directory exported = directory;

        // An unconfigured hub cannot sign checkpoints.
        if (exported == null) return;

        try {
            PublicArchive.write(exported.getLog(), exported.getKey(), folder, Instant.now());
        } catch (IOException | RuntimeException exception) {
            Log.warning("Name export failed. Keeping the previous public files.");
        }
    }

    /**
     * Directory writes can touch several sealed homes and the database, so they run off the event loops.
     * @param channel The API's link.
     * @param work Runs at the given epoch second and returns the reply.
     */

    private static void answer(Channel channel, LongFunction<Object> work) {
        BackgroundWorker.run(channel, () -> AdminPacket.send(channel, AdminOpcode.RESPONSE, work.apply(Instant.now().getEpochSecond())));
    }

    /**
     * @return The public directory, or null on a legacy hub.
     */

    public static Directory getDirectory() {
        return directory;
    }
}
