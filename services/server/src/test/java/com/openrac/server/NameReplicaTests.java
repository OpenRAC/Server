package com.openrac.server;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.openrac.TestKeys;
import com.openrac.hub.accounts.identity.NameLog;

import java.nio.file.Path;
import java.util.Set;

/** Test official startup without opening a listener or changing process-wide configuration. */
@DisplayName("Official name replica")
class NameReplicaTests {
    @Test
    @DisplayName("A pin and readable index are both required before official registration")
    void startup(@TempDir Path folder) throws Exception {
        String pin = TestKeys.create().publicKey();
        String other = TestKeys.create().publicKey();
        Path index = folder.resolve("names.mv");
        try (NameLog log = new NameLog(pin, Set.of(), index)) {
            NameReplica.requireOfficial(pin, null, () -> log);
            NameReplica.requireOfficial(pin, pin, () -> log);
            for (String missing : new String[]{"", "unconfigured", other}) {
                IllegalStateException problem = Assertions.assertThrows(IllegalStateException.class,
                        () -> NameReplica.requireOfficial(missing, pin, () -> log));
                Assertions.assertTrue(problem.getMessage().contains("NAMES_HUB_KEY"));
            }
        }
        IllegalStateException unreadable = Assertions.assertThrows(IllegalStateException.class,
                () -> NameReplica.requireOfficial(pin, null, () -> new NameLog(pin, Set.of(), folder)));
        Assertions.assertTrue(unreadable.getMessage().contains("NAMES_INDEX"));
    }
}
