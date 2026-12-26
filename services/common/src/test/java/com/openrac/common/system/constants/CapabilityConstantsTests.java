package com.openrac.common.system.constants;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;
import java.lang.reflect.Field;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Checks that no two capabilities share a bit, neither here nor in the protocol's table, which
 * also holds the bits of games whose server code is not here yet.
 */

@DisplayName("Capability Constants Tests")
class CapabilityConstantsTests {
    private static final Pattern ROW = Pattern.compile("(?m)^\\| HELLO u32 \\| (\\d+) \\| (EXT_\\w+) \\|");

    /**
     * @param prefix What the names of one word's bits start with.
     * @return Its bits by name.
     */

    private static Map<String, Integer> getBits(String prefix) throws IllegalAccessException {
        Map<String, Integer> bits = new HashMap<>();

        for (Field field : CapabilityConstants.class.getFields()) if (field.getName().startsWith(prefix)) bits.put(field.getName(), field.getInt(null));

        return bits;
    }

    /**
     * Fails when a value is not one bit of its own.
     * @param bits The bits of one word by name.
     */

    private static void checkBits(Map<String, Integer> bits) {
        Map<Integer, String> names = new HashMap<>();

        Assertions.assertFalse(bits.isEmpty());

        bits.forEach((name, bit) -> {
            Assertions.assertEquals(1, Integer.bitCount(bit), name);
            Assertions.assertNull(names.putIfAbsent(bit, name), () -> name + " and " + names.get(bit) + " share " + bit);
        });
    }

    @ParameterizedTest
    @ValueSource(strings = {"FEATURE_", "CLIENT_", "EXT_", "OFFER_"})
    @DisplayName("Every capability has a bit of its own")
    void testBits(String prefix) throws IllegalAccessException {
        checkBits(getBits(prefix));
    }

    @Test
    @DisplayName("The protocol's table has every extension, and gives no bit away twice")
    void testTable() throws IOException, IllegalAccessException {
        Path root = Path.of("").toAbsolutePath();

        // Gradle runs the tests in the service's own folder.
        while (!Files.exists(root.resolve("docs/protocol.md"))) root = root.getParent();

        Map<String, Integer> table = new HashMap<>();
        Matcher rows = ROW.matcher(Files.readString(root.resolve("docs/protocol.md")));

        while (rows.find()) Assertions.assertNull(table.put(rows.group(2), Integer.parseInt(rows.group(1))), rows.group(2));

        checkBits(table);
        getBits("EXT_").forEach((name, bit) -> Assertions.assertEquals(bit, table.get(name), name));
    }
}
