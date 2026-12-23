package com.openrac.server.tools;

import com.google.gson.Gson;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.openrac.common.moderation.BanList;
import com.openrac.common.utils.auth.ServerKey;
import com.openrac.hub.directory.Change;
import com.openrac.hub.directory.ChangeAction;
import com.openrac.server.game.moderation.Players;

import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Path;
import java.util.List;

/**
 * Signing a ban list and a request to remove a name.
 */

@DisplayName("Ban list publisher")
class BanListPublisherTests {
    @Test
    @DisplayName("Publish and remove")
    void testPublishAndRemove(@TempDir Path directory) throws Exception {
        Path folder = directory.resolve("issuer");
        String pin = IssuerKey.create(folder).publicKey();
        Assertions.assertThrows(FileAlreadyExistsException.class, () -> IssuerKey.create(folder));
        ServerKey signer = IssuerKey.load(folder);
        Assertions.assertEquals(pin, signer.publicKey());
        BanList list = new BanList("club", 9, 100, 200, List.of(new BanList.Entry(Players.PLAYER_KEY, BanList.Action.BAN,
                "Spam", 99, 80, "https://club.test/help", false)));
        String document = BanListPublisher.createRelease(signer, new Gson().toJson(list));
        Assertions.assertEquals(list, BanList.verify(document, "club", pin));
        Assertions.assertThrows(IllegalArgumentException.class, () -> BanList.verify(document.replace("Spam", "Hate"), "club", pin));
        Change removal = Change.read(BanListPublisher.createRemoval(signer, Players.PLAYER_KEY, 7, "Offensive name"));
        Assertions.assertEquals(ChangeAction.REMOVE, removal.action());
        Assertions.assertEquals(pin, removal.author());
        Assertions.assertEquals(Players.PLAYER_KEY, removal.root());
        Assertions.assertEquals("Offensive name", removal.getText());
        Assertions.assertThrows(IllegalArgumentException.class, () -> BanListPublisher.createRemoval(signer, Players.PLAYER_KEY, 7, " "));
    }
}
