package com.openrac.hub.controllers;

import io.netty.channel.Channel;
import io.netty.util.AttributeKey;

import com.openrac.common.database.accounts.AccountRow;
import com.openrac.common.database.stats.MemoryStatsDao;
import com.openrac.common.database.stats.StatsDao;
import com.openrac.common.database.stats.TotalsRow;
import com.openrac.common.model.games.OnlineGame;
import com.openrac.common.net.packets.Opcodes;
import com.openrac.common.net.packets.Packets;
import com.openrac.common.net.packets.model.OutgoingPacket;
import com.openrac.common.net.packets.model.OutputBuffer;
import com.openrac.common.net.packets.model.party.GameResult;
import com.openrac.common.net.packets.out.StatsPacket;
import com.openrac.common.ranking.RankingBook;
import com.openrac.common.ranking.RankingSource;
import com.openrac.common.system.constants.ResultConstants;
import com.openrac.common.utils.logger.Log;
import com.openrac.hub.model.GameServer;
import com.openrac.hub.ranking.Ladder;
import com.openrac.hub.ranking.LadderBuffer;
import com.openrac.hub.ranking.StoredLadder;
import com.openrac.hub.ranking.VerifiedLadder;
import com.openrac.hub.worker.BackgroundWorker;

/**
 * Keeps the stats: finished games that game servers report, and the game's own ladder and career
 * values its players write. Each request runs off the event loops and answers down its connection.
 */

public final class StatsController {
    private static final AttributeKey<RankingBook> rankingKey = AttributeKey.valueOf("verifiedRanking");

    private static volatile StatsDao stats = new MemoryStatsDao();

    private StatsController() {}

    /**
     * Shows a connection verified ladders from now on. Legacy links retain their original writable
     * ladders, including type zero.
     * @param channel A client that understands them.
     * @param book The verified ranking of every game.
     */

    public static void offerRanking(Channel channel, RankingBook book) {
        OutgoingPacket offer = new OutgoingPacket(Packets.RESULTS.ordinal(), Opcodes.Results.INDEX.ordinal());

        channel.attr(rankingKey).set(book);
        offer.writeUnsignedByte(ResultConstants.RESULT_SCHEMA);
        channel.writeAndFlush(offer);
    }

    /**
     * Stores a game a server reports as finished.
     * @param server The server that reported it.
     * @param channel Its connection.
     * @param result The game.
     */

    public static void addGame(GameServer server, Channel channel, GameResult result) {
        BackgroundWorker.run(channel, () -> {
            stats.insertGame(server.getRegion(), server.getName(), result);

            Log.info("Server " + server.getId() + " reported a game of " + result.players().size() + " players in " + result.family() + ".");
        });
    }

    /**
     * Answers an account's totals.
     * @param channel The asking connection.
     * @param family The game family.
     * @param accountId The account.
     */

    public static void sendTotals(Channel channel, String family, long accountId) {
        BackgroundWorker.run(channel, () -> {
            TotalsRow totals = getLadder(channel, family, 0).getTotals(accountId);
            OutputBuffer answer = new OutputBuffer();

            answer.writeLong(accountId);
            answer.writeString(family);
            answer.writeInt(totals.games());
            answer.writeInt(totals.wins());
            answer.writeInt(totals.kills());
            answer.writeInt(totals.deaths());
            answer.writeLong(totals.score());

            channel.writeAndFlush(new StatsPacket(Opcodes.Stats.TOTALS, answer));
        });
    }

    /**
     * Stores a player's own ladder values.
     * @param channel The player's connection.
     * @param account Its account.
     * @param family The game family.
     * @param type The game's ladder type.
     * @param values The values.
     */

    public static void saveLadder(Channel channel, AccountRow account, String family, int type, int[] values) {
        BackgroundWorker.run(channel, () -> {
            stats.saveLadder(account, family, type, values);
            channel.writeAndFlush(new StatsPacket(Opcodes.Stats.LADDER_WRITE));
        });
    }

    /**
     * Answers an account's ladder values.
     * @param channel The asking connection.
     * @param family The game family.
     * @param accountId The account.
     * @param type The game's ladder type.
     */

    public static void sendLadder(Channel channel, String family, long accountId, int type) {
        BackgroundWorker.run(channel, () -> {
            LadderBuffer answer = new LadderBuffer();

            answer.writeLong(accountId);
            answer.writeInt(type);
            answer.writeStats(getLadder(channel, family, type).getStats(accountId));

            channel.writeAndFlush(new StatsPacket(Opcodes.Stats.LADDER_READ, answer));
        });
    }

    /**
     * Answers a page of a ladder.
     * @param channel The asking connection.
     * @param family The game family.
     * @param type The game's ladder type.
     * @param column The value to sort by.
     * @param descending Whether the highest value comes first.
     * @param start The first position, from 1.
     * @param count The most rows.
     */

    public static void sendPage(Channel channel, String family, int type, int column, boolean descending, int start, int count) {
        BackgroundWorker.run(channel, () -> {
            LadderBuffer answer = new LadderBuffer();

            answer.writePage(getLadder(channel, family, type).getPage(column, descending, start, count));

            channel.writeAndFlush(new StatsPacket(Opcodes.Stats.LADDER_PAGE, answer));
        });
    }

    /**
     * Answers where an account stands on a ladder.
     * @param channel The asking connection.
     * @param family The game family.
     * @param accountId The account.
     * @param type The game's ladder type.
     * @param column The value to sort by.
     * @param descending Whether the highest value comes first.
     */

    public static void sendPosition(Channel channel, String family, long accountId, int type, int column, boolean descending) {
        BackgroundWorker.run(channel, () -> {
            LadderBuffer answer = new LadderBuffer();

            answer.writeLong(accountId);
            answer.writePosition(getLadder(channel, family, type).getPosition(accountId, column, descending));

            channel.writeAndFlush(new StatsPacket(Opcodes.Stats.LADDER_POSITION, answer));
        });
    }

    /**
     * Stores a player's own career bytes.
     * @param channel The player's connection.
     * @param account Its account.
     * @param family The game family.
     * @param career The bytes.
     */

    public static void saveCareer(Channel channel, AccountRow account, String family, byte[] career) {
        BackgroundWorker.run(channel, () -> {
            stats.saveCareer(account.id(), family, career);
            channel.writeAndFlush(new StatsPacket(Opcodes.Stats.CAREER_WRITE));
        });
    }

    /**
     * Answers an account's career bytes.
     * @param channel The asking connection.
     * @param family The game family.
     * @param accountId The account.
     */

    public static void sendCareer(Channel channel, String family, long accountId) {
        BackgroundWorker.run(channel, () -> {
            byte[] career = stats.findCareer(accountId, family);
            OutputBuffer answer = new OutputBuffer();

            answer.writeLong(accountId);

            // An account that never wrote answers with no bytes.
            if (career != null) answer.writeBytes(career);

            channel.writeAndFlush(new StatsPacket(Opcodes.Stats.CAREER_READ, answer));
        });
    }

    /**
     * @param channel The asking connection.
     * @param family The game family.
     * @param type The game's ladder type.
     * @return The ladder this connection reads.
     */

    private static Ladder getLadder(Channel channel, String family, int type) {
        RankingSource source = getRanking(channel, family);

        return source == null ? new StoredLadder(stats, family, type) : new VerifiedLadder(source);
    }

    /**
     * @param channel A client's connection.
     * @param family The requested game family.
     * @return The verified ranking it was offered for that family, or null.
     */

    public static RankingSource getRanking(Channel channel, String family) {
        RankingBook book = channel.attr(rankingKey).get();

        // Only the families all discs share have signed results.
        return book != null && OnlineGame.isShared(family) ? book.getRanking(OnlineGame.get(family)) : null;
    }

    /**
     * @return The stats of a hub that runs without a database, or null.
     */

    public static MemoryStatsDao getMemory() {
        return stats instanceof MemoryStatsDao memory ? memory : null;
    }

    /**
     * @param accountId An account of a hub without a database.
     * @return Whether a game was played on it.
     */

    public static boolean hasStats(long accountId) {
        MemoryStatsDao memory = getMemory();

        return memory != null && memory.hasStats(accountId);
    }

    /**
     * @param stats Where stats are kept from now on.
     */

    public static void setStats(StatsDao stats) {
        StatsController.stats = stats;
    }
}
