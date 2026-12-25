package com.openrac.hub.social;

import com.openrac.common.model.games.OnlineGame;
import com.openrac.common.net.packets.Opcodes;
import com.openrac.common.ranking.Rank;
import com.openrac.common.ranking.RankingBook;
import com.openrac.common.ranking.RankingSource;
import com.openrac.common.system.constants.LadderConstants;
import com.openrac.common.system.constants.StatsConstants;
import com.openrac.hub.controllers.RankingController;
import com.openrac.hub.model.Refusal;
import com.openrac.hub.ranking.LadderBuffer;
import com.openrac.hub.ranking.ResultIndex;
import com.openrac.hub.social.model.SocialAction;
import com.openrac.hub.social.model.SocialCommand;
import com.openrac.hub.system.constants.SocialConstants;

import java.util.HexFormat;

/**
 * Signed launcher requests to an independently selected ranking hub.
 */

final class RankingRequests {
    private static final String QUERY_PATTERN = "[234] [0-9]{1,10} [0-9]{1,2} [01] [0-9]{1,10} [0-9]{1,2}( rac[34])?";

    /**
     * Answers a ladder query or takes a signed result.
     * @param command The verified command.
     * @param account The player's account.
     * @param now Epoch second.
     * @return The reply.
     */

    static String handle(SocialCommand command, long account, long now) {
        ResultIndex index = RankingController.getIndex();
        String value = command.value();

        Refusal.OWNER.unless(index != null && account > 0 && command.isRecent(now));

        // A query only reads.
        if (command.action() != SocialAction.RECEIPT) return query(value, index);

        Refusal.INVALID.unless(value.length() >= SocialConstants.MIN_RECEIPT_LENGTH && value.length() <= SocialConstants.MAX_RECEIPT_LENGTH);

        return index.accept(HexFormat.of().parseHex(value), account, now * 1000).name();
    }

    /**
     * Answers the game's own ladder requests.
     * @param value The request, then account, column, direction, first position and count, and the game's key. Launchers from
     *         before Deadlocked name no game.
     * @param index The verified ranking of every game.
     * @return The answer's bytes in hex.
     */

    static String query(String value, RankingBook index) {
        Refusal.INVALID.unless(value.matches(QUERY_PATTERN));
        String[] fields = value.split(" ");
        long account = Long.parseLong(fields[1]);
        int column = Integer.parseInt(fields[2]);
        boolean descending = fields[3].equals("1");
        int start = Integer.parseInt(fields[4]);
        int count = Integer.parseInt(fields[5]);

        Refusal.INVALID.unless(account <= Integer.MAX_VALUE && start >= 1 && count > 0 && count <= StatsConstants.MAX_LADDER_PAGE);
        // Clients from before Deadlocked name no game.
        RankingSource ranking = index.getRanking(fields.length == 6 ? OnlineGame.UP_YOUR_ARSENAL : OnlineGame.find(fields[6]));
        LadderBuffer answer = new LadderBuffer(LadderConstants.COLUMNS);

        // The numbers are the stats packet's own opcodes.
        switch (Opcodes.Stats.get(Integer.parseInt(fields[0]))) {
            case LADDER_READ -> {
                Rank rank = ranking.getRank(account);

                answer.writeInt(0);
                answer.writeStats(rank == null ? null : rank.getLadder());
            }
            case LADDER_PAGE -> answer.writePage(ranking.getPage(column, descending, start, count));
            case LADDER_POSITION -> answer.writePosition(ranking.getPosition(account, column, descending));
            default -> throw Refusal.INVALID.create();
        }

        return HexFormat.of().formatHex(answer.toByteArray());
    }
}
