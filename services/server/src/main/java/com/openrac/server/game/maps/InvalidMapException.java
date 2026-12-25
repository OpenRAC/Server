package com.openrac.server.game.maps;

/**
 * Says in plain words why a file is not a map this server can offer. The message completes the
 * sentence "Skipped the file: ...".
 */

public class InvalidMapException extends Exception {
    /**
     * @param message What is wrong with the file.
     */

    public InvalidMapException(String message) {
        super(message);
    }
}
