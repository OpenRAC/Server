package com.openrac.api.tools;

import com.openrac.api.database.Storage;
import com.openrac.api.service.staff.AuthorityService;
import com.openrac.api.service.staff.StaffService;
import com.openrac.common.system.Environment;
import com.openrac.common.system.constants.DatabaseConstants;

import java.io.IOException;

/**
 * The host's command for naming the first owner and listing the operators.
 */

public final class AdminCli {
    private AdminCli() {}

    /**
     * @param args Either list, or grant, an account and owner.
     */

    public static void main(String[] args) {
        Environment.load(new String[0]);
        try {
            String answer = run(RoleCommand.parse(args));
            System.out.println(answer);
            if (!RoleManager.isSuccess(answer)) System.exit(1);
        } catch (Exception failure) {
            System.err.println("Check hub storage, terminal access and usage: grant <account> owner or list.");
            System.exit(1);
        }
    }

    /**
     * @param command What the host asks.
     * @return The answer.
     */

    private static String run(RoleCommand command) throws IOException {
        // Only the running service can see what is kept in memory.
        if (DatabaseConstants.URL.isBlank()) return RoleSocket.send(command);

        try (Storage storage = new Storage()) {
            return new RoleManager(storage, new StaffService(storage, new AuthorityService())).run(command);
        }
    }
}
