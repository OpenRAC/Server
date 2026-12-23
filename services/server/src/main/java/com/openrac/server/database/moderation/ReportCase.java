package com.openrac.server.database.moderation;

import com.openrac.common.net.packets.Packets;
import com.openrac.common.net.packets.model.moderation.GameModeration.Reason;
import com.openrac.common.net.packets.model.moderation.ReportEvidence;
import com.openrac.server.system.constants.ModerationConstants;

import java.util.Base64;
import java.util.List;

/**
 * A submitted case with verified chat and observations. Reports keep only the selected evidence, and
 * voting never creates a rule.
 * @param id The case's number, 0 before the queue takes it.
 * @param group Which game and player it is about: one case per group and day.
 * @param from The reporter's subject key.
 * @param to The reported player's subject key.
 * @param reporter The reporter's name.
 * @param player The reported player's name.
 * @param reason The reason's ordinal, as the file stores it.
 * @param note What the reporter wrote.
 * @param time When it was sent, in UTC milliseconds.
 * @param chat The messages and events it selects.
 * @param states Base64 rows of verified samples, empty for none.
 * @param source The sessions and match it is about.
 * @param traffic How long before the report each relayed movement was, in milliseconds.
 * @param share Whether the reporter agreed to share it with a list's operator.
 */

public record ReportCase(int id, String group, String from, String to, String reporter, String player, int reason, String note, long time,
                         List<ReportEvidence> chat, String states, ReportSource source, List<Integer> traffic, boolean share) {
    /**
     * @param number The number the queue gives it.
     * @return The same case under that number.
     */

    public ReportCase withId(int number) {
        return new ReportCase(number, group, from, to, reporter, player, reason, note, time, chat, states, source, traffic, share);
    }

    /**
     * @return Why the player was reported.
     */

    public Reason getReason() {
        return Reason.values()[reason];
    }

    /**
     * @return The public messages in it. Only the website shows room events and whispers.
     */

    public List<ReportEvidence> getGameChat() {
        return chat.stream().filter(message -> isGameChat(Base64.getDecoder().decode(message.record()))).toList();
    }

    /**
     * @param line A packet as the player received it.
     * @return Whether it is a message to the room or the lobby.
     */

    private static boolean isGameChat(byte[] line) {
        return line.length >= ModerationConstants.MIN_CHAT_RECORD_BYTES && line[0] == Packets.CHAT2.ordinal();
    }
}
