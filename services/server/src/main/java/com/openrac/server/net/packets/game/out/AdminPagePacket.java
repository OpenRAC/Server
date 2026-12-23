package com.openrac.server.net.packets.game.out;

import com.openrac.common.net.packets.Packets;
import com.openrac.common.net.packets.model.OutgoingPacket;
import com.openrac.common.net.packets.model.moderation.GameModeration.Command;
import com.openrac.server.database.moderation.ModerationRule;
import com.openrac.server.database.moderation.ReportCase;
import com.openrac.server.game.moderation.AdminPowers;
import com.openrac.server.game.moderation.ServerModeration;
import com.openrac.server.game.party.Party;
import com.openrac.server.game.session.Session;
import com.openrac.server.system.constants.ModerationConstants;
import com.openrac.server.utils.TextUtils;

import java.util.List;
import java.util.function.BiConsumer;

/**
 * GAME_ADMIN: a page of the reports, the rooms or the sanctions in the game's admin menu. A full
 * page fits in a single control frame even with the longest texts.
 */

public final class AdminPagePacket extends OutgoingPacket {
    /**
     * Starts a page.
     * @param command The list it is of.
     * @param page The page, from 0.
     * @param last Whether no other follows.
     * @param rows How many rows it has.
     */

    private AdminPagePacket(Command command, int page, boolean last, int rows) {
        super(Packets.GAME_ADMIN.ordinal(), command.ordinal());

        writeShort((short) page);
        writeUnsignedByte(last ? 0 : 1);
        writeUnsignedByte(rows);
    }

    /**
     * @param page The page, from 0.
     * @param reports The reports waiting for a review.
     * @return The page, or null when the list ends before it.
     */

    public static AdminPagePacket ofReports(int page, List<ReportCase> reports) {
        return create(Command.REPORTS, page, reports, AdminPagePacket::writeReport);
    }

    /**
     * @param page The page, from 0.
     * @param rooms The open rooms.
     * @param viewer Who gets the page.
     * @return The page, or null when the list ends before it.
     */

    public static AdminPagePacket ofGames(int page, List<Party> rooms, Session viewer) {
        return create(Command.GAMES, page, rooms, (packet, room) -> packet.writeRoom(room, AdminPowers.canClose(viewer, room)));
    }

    /**
     * @param page The page, from 0.
     * @param rules The sanctions in force.
     * @param viewer Who gets the page.
     * @return The page, or null when the list ends before it.
     */

    public static AdminPagePacket ofBans(int page, List<ModerationRule> rules, Session viewer) {
        return create(Command.BANS, page, rules, (packet, rule) -> packet.writeRule(rule, AdminPowers.canEdit(viewer, rule)));
    }

    /**
     * Cuts a page out of a list.
     * @param command The list it is of.
     * @param page The page, from 0.
     * @param entries The whole list.
     * @param writer Writes one entry.
     * @param <T> What the list holds.
     * @return The page, or null when the list ends before it.
     */

    private static <T> AdminPagePacket create(Command command, int page, List<T> entries, BiConsumer<AdminPagePacket, T> writer) {
        int start = page * ModerationConstants.ADMIN_PAGE_ROWS;

        // An empty list still has a first page.
        if (start > entries.size()) return null;

        int end = Math.min(start + ModerationConstants.ADMIN_PAGE_ROWS, entries.size());
        AdminPagePacket packet = new AdminPagePacket(command, page, end == entries.size(), end - start);

        for (T entry : entries.subList(start, end)) writer.accept(packet, entry);

        return packet;
    }

    /**
     * Writes a report's row.
     * @param report The report.
     */

    private void writeReport(ReportCase report) {
        double accuracy = ServerModeration.local.getTrust().getRecord(report.from()).getTrust().accuracy();

        writeInt(report.id());
        writeString(report.reporter());
        writeString(report.player());
        writeUnsignedByte(report.reason());
        writeString(report.note());
        writeUnsignedByte((int) Math.round(100 * accuracy));
        writeUnsignedByte(report.getGameChat().size());
        writeUnsignedByte(report.states().isEmpty() ? 0 : 1);
    }

    /**
     * Writes a room's row.
     * @param room The room.
     * @param closable Whether the viewer may close it.
     */

    private void writeRoom(Party room, boolean closable) {
        writeString(room.getCode());
        writeString(room.getHost().getName());
        writeString(TextUtils.clip(room.snapshot().description(), ModerationConstants.MAX_LISTED_DESCRIPTION_BYTES));
        writeUnsignedByte(room.getPlayers());
        writeUnsignedByte(room.getSize());
        writeUnsignedByte(closable ? 1 : 0);
    }

    /**
     * Writes a sanction's row.
     * @param rule The sanction.
     * @param editable Whether the viewer may change it.
     */

    private void writeRule(ModerationRule rule, boolean editable) {
        writeInt(rule.id());
        writeUnsignedByte(rule.kind());
        writeString(rule.player());
        writeString(rule.author());
        writeString(rule.reason());
        writeInt(SanctionPacket.getSeconds(rule.until()));
        writeUnsignedByte(editable ? 1 : 0);
    }
}
