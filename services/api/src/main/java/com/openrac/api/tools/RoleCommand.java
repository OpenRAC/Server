package com.openrac.api.tools;

import com.openrac.api.net.http.ApiException;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;

/**
 * What the host asks of the staff list. Later owners come from an owner, so this only names the first.
 * @param account The account to make an owner, or null to list the operators.
 */

record RoleCommand(String account) {
    private static final String LIST = "list";
    private static final String GRANT = "grant";
    private static final String OWNER = "owner";
    private static final String UNUSED = ""; // Fills the fields an operation has no use for.

    /**
     * @param arguments What was typed after the command's name.
     * @return The command.
     */

    static RoleCommand parse(String[] arguments) {
        if (arguments.length == 1 && arguments[0].equals(LIST)) return new RoleCommand(null);
        if (arguments.length == 3 && arguments[0].equals(GRANT) && arguments[2].equals(OWNER)) return new RoleCommand(arguments[1]);

        throw ApiException.invalid();
    }

    /**
     * @param input The other end of the local socket.
     * @return The command it sent.
     */

    static RoleCommand read(DataInputStream input) throws IOException {
        String operation = input.readUTF();
        String account = input.readUTF();
        String role = input.readUTF();
        // The last field once carried a password.
        boolean plain = input.readUTF().equals(UNUSED);
        if (operation.equals(LIST)) return new RoleCommand(null);
        if (operation.equals(GRANT) && role.equals(OWNER) && plain) return new RoleCommand(account);

        throw ApiException.forbidden();
    }

    /**
     * @param output The other end of the local socket.
     */

    void write(DataOutputStream output) throws IOException {
        output.writeUTF(isList() ? LIST : GRANT);
        output.writeUTF(isList() ? UNUSED : account);
        output.writeUTF(isList() ? UNUSED : OWNER);
        output.writeUTF(UNUSED);
    }

    /**
     * @return Whether it only shows the operators.
     */

    boolean isList() {
        return account == null;
    }
}
