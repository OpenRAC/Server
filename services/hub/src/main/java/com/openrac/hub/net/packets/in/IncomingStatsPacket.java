package com.openrac.hub.net.packets.in;

import com.openrac.common.database.accounts.AccountRow;
import com.openrac.common.net.packets.Opcodes;
import com.openrac.common.net.packets.Packets;
import com.openrac.common.net.packets.model.InputBuffer;
import com.openrac.common.net.packets.out.ErrorPacket;
import com.openrac.common.system.constants.StatsConstants;
import com.openrac.common.utils.Utils;
import com.openrac.hub.controllers.LoginController;
import com.openrac.hub.controllers.StatsController;
import com.openrac.hub.net.Connection;
import com.openrac.hub.net.packets.model.IncomingPacket;

/**
 * Answers a client's stats and ladder requests, and stores its own ladder and career values.
 */

public class IncomingStatsPacket extends IncomingPacket {
    /**
     * Creates the packet; only an introduced connection may ask.
     */

    public IncomingStatsPacket() {
        super(true);
    }

    /**
     * Reads the opcode and runs it.
     * @param connection The connection that sent the request.
     * @param payload The stats packet's payload.
     */

    @Override
    public void handle(Connection connection, InputBuffer payload) {
        // Servers report games through HUB RESULT instead.
        if (!connection.isGuest(Packets.STATS)) return;

        Opcodes.Stats opcode = Opcodes.Stats.get(payload.readUnsignedByte());
        String family = payload.readString();

        // A family is compared, never shown, so anything else is broken.
        if (opcode == null || !Utils.isWord(family, StatsConstants.MAX_FAMILY_LENGTH)) {
            connection.reject("sent an invalid stats request");
            return;
        }

        switch (opcode) {
            case TOTALS -> StatsController.sendTotals(connection.getChannel(), family, payload.readLong());
            case LADDER_READ -> StatsController.sendLadder(connection.getChannel(), family, payload.readLong(), payload.readInt());
            case CAREER_READ -> StatsController.sendCareer(connection.getChannel(), family, payload.readLong());
            case LADDER_PAGE -> handleLadderPage(connection, family, payload);
            case LADDER_POSITION -> handleLadderPosition(connection, family, payload);
            case LADDER_WRITE -> handleLadderWrite(connection, family, payload);
            case CAREER_WRITE -> handleCareerWrite(connection, family, payload);
        }
    }

    /**
     * Reads one page of a ladder.
     * @param connection The connection that sent the request.
     * @param family The game family.
     * @param payload The rest of the request.
     */

    private void handleLadderPage(Connection connection, String family, InputBuffer payload) {
        int type = payload.readInt();
        int column = readColumn(connection, payload);
        boolean descending = payload.readUnsignedByte() != 0;
        int start = Math.max(1, payload.readInt());
        int count = Math.min(StatsConstants.MAX_LADDER_PAGE, payload.readUnsignedByte());

        // A bad column already closed the connection.
        if (column >= 0) StatsController.sendPage(connection.getChannel(), family, type, column, descending, start, count);
    }

    /**
     * Reads where an account stands on a ladder.
     * @param connection The connection that sent the request.
     * @param family The game family.
     * @param payload The rest of the request.
     */

    private void handleLadderPosition(Connection connection, String family, InputBuffer payload) {
        long accountId = payload.readLong();
        int type = payload.readInt();
        int column = readColumn(connection, payload);
        boolean descending = payload.readUnsignedByte() != 0;

        // A bad column already closed the connection.
        if (column >= 0) StatsController.sendPosition(connection.getChannel(), family, accountId, type, column, descending);
    }

    /**
     * Stores the logged-in account's ladder row.
     * @param connection The connection that sent the request.
     * @param family The game family.
     * @param payload The rest of the request.
     */

    private void handleLadderWrite(Connection connection, String family, InputBuffer payload) {
        AccountRow account = getAccount(connection);
        int type = payload.readInt();
        int count = payload.readUnsignedByte();

        // A row past the game's format only comes from a broken client.
        if (count > StatsConstants.MAX_LADDER_STATS) {
            connection.reject("sent too many ladder values");
            return;
        }

        int[] stats = new int[count];

        for (int i = 0; i < count; i++) stats[i] = payload.readInt();

        // Not logged in: already told NOT_LOGGED_IN.
        if (account != null) StatsController.saveLadder(connection.getChannel(), account, family, type, stats);
    }

    /**
     * Stores the logged-in account's career bytes.
     * @param connection The connection that sent the request.
     * @param family The game family.
     * @param payload The rest of the request.
     */

    private void handleCareerWrite(Connection connection, String family, InputBuffer payload) {
        AccountRow account = getAccount(connection);
        byte[] stats = payload.readRemainingBytes();

        // Career bytes past the game's format only come from a broken client.
        if (stats.length > StatsConstants.MAX_CAREER_BYTES) {
            connection.reject("sent too many career bytes");
            return;
        }

        // Not logged in: already told NOT_LOGGED_IN.
        if (account != null) StatsController.saveCareer(connection.getChannel(), account, family, stats);
    }

    /**
     * Reads which ladder value to sort by, closing a connection that names one past the row.
     * @param connection The connection that sent the request.
     * @param payload The rest of the request.
     * @return The index, or -1 when it was invalid and the connection is closed.
     */

    private int readColumn(Connection connection, InputBuffer payload) {
        int index = payload.readUnsignedByte();

        // A ladder row holds only so many values.
        if (index >= StatsConstants.MAX_LADDER_STATS) {
            connection.reject("sent an invalid ladder value index");
            return -1;
        }

        return index;
    }

    /**
     * @param connection The connection that sent the request.
     * @return The account this client logged in to, or null after telling it NOT_LOGGED_IN.
     */

    private AccountRow getAccount(Connection connection) {
        AccountRow account = LoginController.getAccount(connection.getChannel());

        // Only a logged-in player writes its own stats.
        if (account == null) connection.getContext().writeAndFlush(new ErrorPacket(Opcodes.Error.NOT_LOGGED_IN));

        return account;
    }
}
