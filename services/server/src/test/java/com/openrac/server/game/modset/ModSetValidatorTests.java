package com.openrac.server.game.modset;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.openrac.server.system.constants.ModSetConstants;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;

/**
 * What a mod set may hold, and what makes two sets the same.
 */

@DisplayName("Mod Set Validator")
class ModSetValidatorTests {
    /**
     * @param replace The text to change in a valid set.
     * @param with What to change it to.
     * @return Whether the validator refuses the result.
     */

    private static boolean refuses(String replace, String with) {
        String changed = ModSets.create().replace(replace, with);

        Assertions.assertNotEquals(ModSets.create(), changed, "The test must change the set.");

        try {
            ModSetValidator.check(ModSets.deflate(changed));
            return false;
        } catch (InvalidModSetException exception) {
            return true;
        }
    }

    @Test
    @DisplayName("A valid set passes")
    public void testValid() throws InvalidModSetException {
        Assertions.assertEquals(64, ModSetValidator.check(ModSets.deflate(ModSets.create())).length());
    }

    @Test
    @DisplayName("The date is not part of a set's identity, its contents are")
    public void testHash() throws InvalidModSetException {
        String first = ModSetValidator.check(ModSets.deflate(ModSets.create("2026-10-31T12:00:00Z")));
        String later = ModSetValidator.check(ModSets.deflate(ModSets.create("2026-11-02T09:30:00Z")));
        String other = ModSetValidator.check(ModSets.deflate(ModSets.create().replace("\"hard\":true", "\"hard\":false")));

        Assertions.assertEquals(first, later);
        Assertions.assertNotEquals(first, other);
    }

    @Test
    @DisplayName("The order of keys does not change a set's identity")
    public void testKeyOrder() throws InvalidModSetException {
        String reordered = ModSets.create().replace("\"name\":\"Ada's set\",", "").replace("\"format\":1,", "\"format\":1,\"digest\":\"3fa9\",\"name\":\"Ada's set\",")
                .replace(",\"digest\":\"3fa9\"}", "}");

        Assertions.assertEquals(ModSetValidator.check(ModSets.deflate(ModSets.create())), ModSetValidator.check(ModSets.deflate(reordered)));
    }

    @Test
    @DisplayName("Anything but compressed JSON of one object is refused")
    public void testNotASet() {
        byte[] text = ModSets.create().getBytes(StandardCharsets.UTF_8);
        byte[] whole = ModSets.deflate(ModSets.create());
        byte[] cut = Arrays.copyOf(whole, whole.length / 2);

        Assertions.assertThrows(InvalidModSetException.class, () -> ModSetValidator.check(text));
        Assertions.assertThrows(InvalidModSetException.class, () -> ModSetValidator.check(cut));
        Assertions.assertThrows(InvalidModSetException.class, () -> ModSetValidator.check(ModSets.deflate("[1,2]")));
        Assertions.assertThrows(InvalidModSetException.class, () -> ModSetValidator.check(ModSets.deflate("{format:1}")));
        Assertions.assertThrows(InvalidModSetException.class, () -> ModSetValidator.check(ModSets.deflate(ModSets.create() + "x")));
    }

    @Test
    @DisplayName("A small body that expands too far is refused")
    public void testBomb() {
        // Valid JSON all the way: only the size refuses it.
        String bomb = ModSets.create() + " ".repeat(ModSetConstants.MODSET_MAX_JSON_BYTES + 1);

        Assertions.assertTrue(ModSets.deflate(bomb).length < ModSetConstants.MODSET_MAX_BODY_BYTES);
        Assertions.assertThrows(InvalidModSetException.class, () -> ModSetValidator.check(ModSets.deflate(bomb)));
    }

    @Test
    @DisplayName("Keys the format does not have are refused, at every level")
    public void testUnknownKeys() {
        Assertions.assertTrue(refuses("\"format\":1,", "\"format\":1,\"blob\":\"x\","));
        Assertions.assertTrue(refuses("\"kind\":\"gameplay\",", "\"kind\":\"gameplay\",\"blob\":\"x\","));
        Assertions.assertTrue(refuses("\"path\":\"difficulty-mod\",", "\"path\":\"difficulty-mod\",\"asset\":\"x\","));
        Assertions.assertTrue(refuses("\"id\":\"local-thing\",", "\"id\":\"local-thing\",\"url\":\"x\","));
    }

    @Test
    @DisplayName("A set carries no address but a GitHub repository")
    public void testAddresses() {
        Assertions.assertTrue(refuses("https://github.com/OpenRAC/rac1-mods", "https://evil.example/OpenRAC/rac1-mods"));
        Assertions.assertTrue(refuses("https://github.com/OpenRAC/rac1-mods", "http://github.com/OpenRAC/rac1-mods"));
        Assertions.assertTrue(refuses("https://github.com/OpenRAC/rac1-mods", "https://github.com/OpenRAC/rac1-mods/releases/x"));
        Assertions.assertTrue(refuses("Ada's set", "https://evil.example"));
        Assertions.assertTrue(refuses("\"mode\":\"a\"", "\"mode\":\"https://evil.example\""));
    }

    @Test
    @DisplayName("Ids, versions, paths and hashes follow their rules")
    public void testFields() {
        Assertions.assertTrue(refuses("\"id\":\"difficulty-mod\"", "\"id\":\"../evil\""));
        Assertions.assertTrue(refuses("\"version\":\"1.4.0\"", "\"version\":\"latest\""));
        Assertions.assertTrue(refuses("\"path\":\"difficulty-mod\"", "\"path\":\"../../etc\""));
        Assertions.assertTrue(refuses("\"path\":\"difficulty-mod\"", "\"path\":\"/etc\""));
        Assertions.assertTrue(refuses("\"kind\":\"gameplay\"", "\"kind\":\"native\""));
        Assertions.assertTrue(refuses(ModSets.SHA, "abc"));
        Assertions.assertTrue(refuses("\"format\":1", "\"format\":2"));
        Assertions.assertTrue(refuses("\"enemy_count\":2", "\"enemy_count\":[2]"));
    }

    @Test
    @DisplayName("A mod with neither checksums nor a commit is refused")
    public void testPinned() {
        Assertions.assertTrue(refuses("\"sums\":\"" + ModSets.SHA + "\",", ""));
    }

    @Test
    @DisplayName("Lists have a limit")
    public void testListLimit() {
        StringBuilder mods = new StringBuilder(ModSets.MOD);

        for (int i = 0; i < ModSetConstants.MODSET_MAX_MODS; i++) mods.append(',').append(ModSets.MOD);

        Assertions.assertTrue(refuses(ModSets.MOD, mods.toString()));
    }
}
