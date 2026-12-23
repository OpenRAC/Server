package com.openrac.hub.tools;

import com.openrac.common.system.Environment;
import com.openrac.hub.directory.NameLog;
import com.openrac.hub.directory.PublicArchive;
import com.openrac.hub.system.constants.DirectoryConstants;

import java.io.IOException;
import java.nio.file.Path;

/**
 * Checks a staged copy of the public name archive before a separate bot publishes it.
 */

public final class NameArchive {
    private NameArchive() {}

    /**
     * Replays the copy, including every signature and checkpoint anchor.
     * @param args Public folder, pinned hub key and optional administrator keys.
     * @throws IOException If a file cannot be read.
     */

    public static void main(String[] args) throws IOException {
        // Administrator keys are optional on the command line.
        Environment.load(new String[] {"--names-admins", args.length > 2 ? args[2] : ""});

        try (NameLog log = new NameLog(args[1], DirectoryConstants.getAdministrators(), null)) {
            PublicArchive.replay(log, Path.of(args[0]), args[1]);
        }
    }
}
