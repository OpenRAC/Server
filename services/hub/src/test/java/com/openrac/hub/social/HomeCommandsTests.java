package com.openrac.hub.social;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import com.openrac.hub.PlayerFixture;
import com.openrac.hub.directory.Change;
import com.openrac.hub.directory.ChangeAction;
import com.openrac.hub.social.model.SocialAction;
import com.openrac.hub.social.model.SocialCommand;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/**
 * Reads the records a stranger can send: identity changes, signed commands and the list of homes inside one.
 * Whatever is damaged in them has to be refused like any other bad request.
 */

public class HomeCommandsTests {
    private static final String NAME = "Nick";
    private static final String HOMES = "4e69636b;hub.test:7177";
    private static final String COMMAND = "openrac-social-v1|8a88e3dd7409f195fd52db2d3cba5d72ca6709bf1d94121bf3748801b40f6f5c"
            + "|66be7e332c7a453332bd9d0a7f7db055f5c5ef1a06ada66d98b39fb6810c473a|profile|2|" + HOMES
            + "|ded689dba90b1da7b0932feafb99bc8275d8e6cf8a791c549d63372c41af0192b684e5ad409baa0aa83f03889b5bb1aa0f8409227ecc975a2c9ab551ecff580c";

    /**
     * Reads a text with every character changed in turn, and cut off after each.
     * @param text A valid text.
     * @param reader What reads it.
     * @return How many of the damaged texts were refused.
     */

    private static int countRefused(String text, Consumer<String> reader) {
        List<String> damaged = new ArrayList<>();
        int refused = 0;

        for (int i = 0; i < text.length(); i++) {
            damaged.add(text.substring(0, i));
            damaged.add(text.substring(0, i) + (char) (text.charAt(i) ^ 1) + text.substring(i + 1));
        }

        for (String candidate : damaged)
            try {
                reader.accept(candidate);
            } catch (IllegalArgumentException refusal) {
                refused++;
            }

        return refused;
    }

    @Nested
    @DisplayName("Sample Tests")
    class SampleTests {

        @Test
        @DisplayName("A list of homes names its player and up to three addresses")
        public void testHomes() {
            Assertions.assertEquals(List.of("hub.test:7177"), HomeCommands.readHomes(HOMES, NAME));
            Assertions.assertThrows(IllegalArgumentException.class, () -> HomeCommands.readHomes(HOMES, "Clank"));
            Assertions.assertThrows(IllegalArgumentException.class, () -> HomeCommands.readHomes(HOMES + ",hub.test:7177", NAME));
            Assertions.assertThrows(IllegalArgumentException.class, () -> HomeCommands.readHomes("", NAME));
        }

        @Test
        @DisplayName("A signed command carries its action, revision and homes")
        public void testCommand() {
            SocialCommand command = SocialCommand.read(COMMAND);

            Assertions.assertEquals(SocialAction.PROFILE, command.action());
            Assertions.assertEquals(2, command.version());
            Assertions.assertEquals(List.of("hub.test:7177"), HomeCommands.readHomes(command.value(), NAME));
        }

        @Test
        @DisplayName("A claim carries the name it is for")
        public void testClaim() {
            Change claim = Change.read(PlayerFixture.readRecords().get(1));

            Assertions.assertEquals(ChangeAction.CLAIM, claim.action());
            Assertions.assertEquals(NAME, claim.getText());
        }
    }

    @Nested
    @DisplayName("Damage Tests")
    class DamageTests {

        @Test
        @DisplayName("A signed record is refused wherever it is damaged")
        public void testSigned() {
            String claim = PlayerFixture.readRecords().get(1);

            Assertions.assertEquals(2 * COMMAND.length(), countRefused(COMMAND, SocialCommand::read));
            Assertions.assertEquals(2 * claim.length(), countRefused(claim, Change::read));
        }

        @Test
        @DisplayName("A damaged list of homes is refused or read, and never fails otherwise")
        public void testHomes() {
            int refused = countRefused(HOMES, text -> HomeCommands.readHomes(text, NAME));

            Assertions.assertTrue(refused > HOMES.length());
        }
    }
}
