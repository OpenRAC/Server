package com.openrac.hub.social;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeEach;

import com.openrac.common.utils.auth.ServerKey;
import com.openrac.common.utils.auth.TestKeys;
import com.openrac.hub.PlayerFixture;
import com.openrac.hub.directory.Change;
import com.openrac.hub.directory.ChangeAction;
import com.openrac.hub.social.model.HomeDetails;
import com.openrac.hub.social.model.HomeView;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.List;

/**
 * Two named players with a device each, whose homes are on the hub under test.
 */

public abstract class HomeFixture extends PlayerFixture {
    protected static final int DAY = 86400; // Seconds.
    protected static final int INVITATION_TICKS = 5000; // A player may invite someone this often, in milliseconds.
    protected static final String KEY_BACKUP = ",argon2id,19,65536,3,4," + "ab".repeat(16) + "," + "cd".repeat(24) + "," + "ef".repeat(48);

    private static final String NONCE = "ab".repeat(16);
    private static final int SECOND_PLAYER = 10; // Where the second player's records begin.

    protected String friend;
    protected ServerKey peer; // The friend's device.
    protected ServerKey password; // The key a password unlocks.
    protected ServerKey next; // The device a recovery installs.
    protected long now = 100; // The hub's time, in seconds.

    /**
     * Registers and names both players.
     * @throws GeneralSecurityException If a key cannot be created.
     */

    @BeforeEach
    public void registerPlayers() throws GeneralSecurityException {
        next = TestKeys.create();
        password = TestKeys.create();

        for (int index : List.of(START, CLAIM_NICK, SECOND_PLAYER, SECOND_PLAYER + 1)) submit(index, now);

        Change start = Change.read(records.get(SECOND_PLAYER));

        friend = start.root();
        peer = TestKeys.fixture(13, start.value());
    }

    /**
     * @param author The signing key.
     * @param text The text to sign.
     * @return The signature in hex.
     */

    protected static String sign(ServerKey author, String text) {
        return author.sign(text.getBytes(StandardCharsets.UTF_8));
    }

    /**
     * Writes a player's signed social command.
     * @param author The device: the friend's own, or else one of the first player's.
     * @param action What it asks for.
     * @param version The home's next revision, or the time for a read.
     * @param value The action's argument.
     * @return The command.
     */

    protected String signed(ServerKey author, String action, long version, String value) {
        String body = "openrac-social-v1|" + (author == peer ? friend : root) + "|" + author.publicKey() + "|" + action + "|" + version + "|" + value;
        return body + "|" + sign(author, body);
    }

    /**
     * @param text A request to a home.
     * @return The hub's reply.
     */

    protected String request(String text) {
        return directory.request("home:" + text, "", now);
    }

    /**
     * @param author A device.
     * @return What its player sees at home.
     */

    protected HomeView view(ServerKey author) {
        return SocialJson.gson.fromJson(request(signed(author, "poll", now, NONCE)), HomeView.class);
    }

    /**
     * @param author A device.
     * @return Its player's own details.
     */

    protected HomeDetails details(ServerKey author) {
        return SocialJson.gson.fromJson(request(signed(author, "details", now, NONCE)), HomeDetails.class);
    }

    /**
     * @param author A device.
     * @return The id of the first message in its player's inbox.
     */

    protected String readInvitation(ServerKey author) {
        return view(author).inbox().getFirst().id();
    }

    /**
     * Asks for a recovery with the password's key.
     * @param version The identity's version.
     * @return The request, signed by the next device and by the password.
     */

    protected String begin(long version) {
        String body = "openrac-recovery-v1|" + root + "|" + version + "|1|" + next.publicKey() + "|" + (now + 600) + "|password";
        return body + "|" + sign(next, body) + "|" + sign(password, body);
    }

    /**
     * Finishes a recovery after its wait.
     * @param version The identity's version.
     * @return The request, signed by the next device.
     */

    protected String complete(long version) {
        String body = "openrac-finish-v1|" + root + "|" + version + "|" + next.publicKey();
        return body + "|" + sign(next, body);
    }

    /**
     * Registers someone without a claim: only the log knows the player.
     * @param voter The player's device.
     * @return The new identity.
     * @throws GeneralSecurityException If the key cannot be created.
     */

    protected String addPlayer(ServerKey voter) throws GeneralSecurityException {
        String identity = TestKeys.create().publicKey();

        log.append(new Change(identity, 1, ChangeAction.START, identity, voter.publicKey(), "fixture"), 0, now, hub, (profile, entry) -> {});
        return identity;
    }

    /**
     * @param request A request the hub must refuse.
     * @return The refusal's code.
     */

    protected String refuse(String request) {
        return Assertions.assertThrows(IllegalArgumentException.class, () -> request(request)).getMessage();
    }
}
