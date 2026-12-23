package com.openrac.hub.social;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import com.openrac.common.net.packets.model.social.RecoverySummary;
import com.openrac.common.net.packets.model.social.SocialOperation;
import com.openrac.common.net.packets.model.social.SocialRequest;
import com.openrac.common.utils.auth.PlayerKeys;
import com.openrac.common.utils.auth.ServerKey;
import com.openrac.common.utils.auth.TestKeys;
import com.openrac.hub.directory.Directory;
import com.openrac.hub.directory.NameLog;
import com.openrac.hub.directory.Profile;
import com.openrac.hub.social.model.Friendship;
import com.openrac.hub.social.model.SocialAction;
import com.openrac.hub.social.model.SocialCommand;
import com.openrac.hub.system.constants.RecoveryConstants;

import java.security.GeneralSecurityException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;

/**
 * Checks how a player gets back in without the paper key.
 */

public class RecoveryTests extends HomeFixture {
    private static final int WAIT_SECONDS = 3 * DAY;
    private static final int VETO_SECONDS = 7 * DAY;

    @Nested
    @DisplayName("Backup Tests")
    class BackupTests {

        @Test
        @DisplayName("Backup is restricted and completion survives replay and snapshot")
        public void testComplete() {
            request(signed(device, "backup", 1, password.publicKey() + KEY_BACKUP));

            Assertions.assertThrows(IllegalArgumentException.class, () -> view(password));

            refuse(begin(2) + "0");
            request(begin(2));
            refuse(begin(3));

            Assertions.assertThrows(IllegalArgumentException.class, () -> view(next));

            reopenDirectory();

            Assertions.assertEquals(now + WAIT_SECONDS, log.getProfile(root).waitState().ready());

            now -= 50;
            refuse(complete(3));
            now = 259299;
            refuse(complete(3));
            now++;
            request(complete(3));
            refuse(complete(3));

            Assertions.assertThrows(IllegalArgumentException.class, () -> view(device));
            Assertions.assertEquals(3, view(next).revision());
            Assertions.assertEquals(Set.of(next.publicKey()), log.getProfile(root).devices());
            Assertions.assertFalse(request("lookup:" + root).contains(password.publicKey()));

            try (NameLog replica = new NameLog(hub.publicKey(), Set.of(), null)) {
                replica.restore(log.createSnapshot(hub, now));

                Assertions.assertEquals(log.getProfile(root), replica.getProfile(root));
                Assertions.assertEquals(log.getCertificate(next.publicKey()), replica.getCertificate(next.publicKey()));
            }

            Assertions.assertEquals(log.getProfile(root), new Directory(storage, hub).getLog().getProfile(root));
        }

        @Test
        @DisplayName("Veto locks both methods and an old authorization cannot restart it")
        public void testVeto() throws GeneralSecurityException {
            request(signed(device, "backup", 1, password.publicKey() + KEY_BACKUP));

            String replay = begin(2);

            request(replay);

            String veto = root + ":4:cancel:" + device.publicKey() + "::0";

            Assertions.assertThrows(IllegalArgumentException.class, () -> change(veto, password, now));

            change(veto, device, now);
            now += VETO_SECONDS - 1;
            refuse(begin(4));
            now++;
            refuse(replay);
            request(begin(4));
            change(root + ":6:recover:" + root + ":" + TestKeys.create().publicKey() + ":0", TestKeys.fixture(1, root), now);

            Assertions.assertEquals(now + VETO_SECONDS, log.getProfile(root).waitState().blocked());

            refuse(complete(6));
        }
    }

    @Nested
    @DisplayName("Trusted Friend Tests")
    class TrustedFriendTests {
        private final List<ServerKey> voters = new ArrayList<>();

        /**
         * @param text The text to approve.
         * @param count How many of the friends sign it.
         * @return Their approvals, a key and its signature each.
         */

        private List<String> approve(String text, int count) {
            return voters.stream().limit(count).map(voter -> voter.publicKey() + sign(voter, text)).toList();
        }

        @Test
        @DisplayName("Trusted friends require age and three different current accounts")
        public void testQuorum() throws GeneralSecurityException {
            HomeState state = new HomeState();

            for (int i = 0; i < RecoveryConstants.TRUSTEES; i++) {
                ServerKey voter = TestKeys.create();

                state.getFriends().put(addPlayer(voter), new Friendship(now, "invite", "accept"));
                voters.add(voter);
            }

            Recovery recovery = state.getRecovery();
            SocialCommand command = new SocialCommand(root, device.publicKey(), SocialAction.TRUST, 1, String.join(",", state.getFriends().keySet()), "");

            now += RecoveryConstants.MIN_FRIEND_SECONDS - 1;

            Assertions.assertThrows(IllegalArgumentException.class, () -> recovery.setTrustees(command, state, now));

            now++;
            recovery.setTrustees(command, state, now);

            String body = "openrac-recovery-v1|" + root + "|2|1|" + next.publicKey() + "|" + (now + 600) + "|friends";
            List<String> approvals = approve(body, RecoveryConstants.TRUSTEES);
            String prefix = body + "|" + sign(next, body) + "|";
            Profile account = log.getProfile(root);

            // One friend three times is still one friend.
            for (List<String> bad : List.of(approvals.subList(0, 2), Collections.nCopies(3, approvals.getFirst()))) {
                RecoveryRequest request = RecoveryRequest.read((prefix + String.join(",", bad)).split("\\|"));

                Assertions.assertThrows(IllegalArgumentException.class, () -> recovery.verify(request, account, state, log, now));
            }

            RecoveryRequest request = RecoveryRequest.read((prefix + String.join(",", approvals.subList(0, 3))).split("\\|"));

            Assertions.assertEquals(next.publicKey(), request.candidate());
            Assertions.assertDoesNotThrow(() -> recovery.verify(request, account, state, log, now));

            state.getFriends().remove(log.getOwner(voters.getFirst().publicKey()));

            Assertions.assertThrows(IllegalArgumentException.class, () -> recovery.verify(request, account, state, log, now));
        }

        @Test
        @DisplayName("Three approved friends can replace only after the wait")
        public void testComplete() throws GeneralSecurityException {
            befriendVoters();

            String trustees = String.join(",", voters.stream().map(voter -> log.getOwner(voter.publicKey())).toList());
            String trust = signed(device, "trust", 11, trustees);

            refuse(trust);
            now += RecoveryConstants.MIN_FRIEND_SECONDS;
            request(trust);

            String body = "openrac-recovery-v1|" + root + "|2|11|" + next.publicKey() + "|" + (now + 600) + "|friends";

            request(body + "|" + sign(next, body) + "|" + String.join(",", approve(body, 3)));

            SocialRequest waits = new SocialRequest(SocialOperation.RECOVERIES, 0, 0, 0, 0, 10);
            RecoverySummary wait = directory.administer(waits, now).recoveries().getFirst();

            Assertions.assertEquals(3, wait.approvals());
            Assertions.assertFalse(wait.toString().contains(voters.getFirst().publicKey()));

            long ready = now + WAIT_SECONDS;

            Assertions.assertTrue(directory.request("status:" + root, "", now).endsWith(":" + ready + ":0"));

            refuse(complete(3));
            now = ready;
            request(complete(3));

            Assertions.assertEquals(Set.of(next.publicKey()), log.getProfile(root).devices());
            Assertions.assertTrue(view(next).trusted().isEmpty());
            Assertions.assertEquals(5, view(next).friends().size());
        }

        /**
         * Makes five new players friends of the first one, through signed invitations.
         * @throws GeneralSecurityException If a key cannot be created.
         */

        private void befriendVoters() throws GeneralSecurityException {
            for (int i = 0; i < RecoveryConstants.TRUSTEES; i++) {
                ServerKey voter = TestKeys.create();
                String trustee = addPlayer(voter);
                String invite = signed(device, "invite", 2 * i + 1, trustee + "," + (now + 100));

                voters.add(voter);
                request(invite);

                String accept = "openrac-social-v1|" + trustee + "|" + voter.publicKey() + "|accept|2|" + PlayerKeys.hash(invite);

                request(accept + "|" + sign(voter, accept));
                now += 5;
                ticks += INVITATION_TICKS;
            }
        }
    }
}
