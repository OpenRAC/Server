package com.openrac.hub.stats;

import io.netty.channel.Channel;
import io.netty.util.AttributeKey;

import com.openrac.hub.Background;
import com.openrac.hub.accounts.Account;
import com.openrac.hub.indexer.Rankings;
import com.openrac.hub.servers.GameServer;
import com.openrac.net.packets.Opcodes;
import com.openrac.net.packets.Packets;
import com.openrac.net.packets.model.GameResult;
import com.openrac.net.packets.model.OutgoingPacket;
import com.openrac.net.packets.model.OutputBuffer;
import com.openrac.net.packets.out.StatsPacket;
import com.openrac.results.SignedResult;
import com.openrac.utils.logger.Log;

/**
 * Keeps the stats: finished games that game servers report, and the game's own ladder and career
 * values its players write. Each request runs off the event loops and answers down its connection.
 */

public class StatsController {
    private static volatile StatsStore store = new MemoryStatsStore();
    private static final AttributeKey<Rankings.Source> VERIFIED = AttributeKey.valueOf("verifiedRanking");

    /** Legacy links retain their original writable ladders, including type zero. */
    public static void verified(Channel channel, Rankings.Source source) {
        channel.attr(VERIFIED).set(source);
        OutgoingPacket index = new OutgoingPacket(Packets.RESULTS.ordinal(), Opcodes.Results.INDEX.ordinal());
        index.writeUnsignedByte(Opcodes.RESULT_SCHEMA);
        channel.writeAndFlush(index);
    }

    /**
     * @param channel Client connection.
     * @param family Requested game family.
     * @return The negotiated ranking source, if any.
     */

    public static Rankings.Source index(Channel channel, String family) {
        return SignedResult.FAMILY.equals(family) ? channel.attr(VERIFIED).get() : null;
    }

    /** @return Local history when the hub runs without a database. */

    public static MemoryStatsStore memory() {
        return store instanceof MemoryStatsStore memory ? memory : null;
    }

    /**
     * Stores a game a server reports as finished.
     * @param server The server that reported it.
     * @param channel Its connection.
     * @param result The game.
     */

    public static void record(GameServer server, Channel channel, GameResult result) {
        Background.run(channel, () -> {
            store.recordGame(server.getRegion(), server.getName(), result);

            Log.info("Server " + server.getId() + " reported a game of " + result.players().size() + " players in " + result.family() + ".");
        });
    }

    /**
     * Answers an account's totals.
     * @param channel The asking connection.
     * @param family The game family.
     * @param accountId The account.
     */

    public static void totals(Channel channel, String family, long accountId) {
        Background.run(channel, () -> {
            Rankings.Source source = index(channel, family);
            StatsStore.Totals totals;
            if (source == null) totals = store.getTotals(accountId, family);
            else {
                Rankings.Rank rank = source.rank(accountId);
                totals = rank == null ? new StatsStore.Totals(0, 0, 0, 0, 0)
                        : new StatsStore.Totals(rank.games(), rank.wins(), rank.kills(), rank.deaths(), rank.points());
            }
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
     * @param stats The values.
     */

    public static void writeLadder(Channel channel, Account account, String family, int type, int[] stats) {
        Background.run(channel, () -> {
            store.writeLadder(account, family, type, stats);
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

    public static void readLadder(Channel channel, String family, long accountId, int type) {
        Background.run(channel, () -> {
            OutputBuffer answer = new OutputBuffer();

            answer.writeLong(accountId);
            answer.writeInt(type);
            Rankings.Source source = index(channel, family);
            if (source != null) {
                Rankings.Rank rank = source.rank(accountId);
                writeStats(answer, rank == null ? null : rank.ladder());
            } else writeStats(answer, store.readLadder(accountId, family, type));

            channel.writeAndFlush(new StatsPacket(Opcodes.Stats.LADDER_READ, answer));
        });
    }

    /**
     * Answers a page of a ladder.
     * @param channel The asking connection.
     * @param family The game family.
     * @param type The game's ladder type.
     * @param index The value to sort by.
     * @param descending Whether the highest value comes first.
     * @param start The first position, from 1.
     * @param count The most rows.
     */

    public static void page(Channel channel, String family, int type, int index, boolean descending, int start, int count) {
        Background.run(channel, () -> {
            Rankings.Source source = index(channel, family);
            StatsStore.LadderPage page = source != null ? source.page(index, descending, start, count)
                    : store.getLadderPage(family, type, index, descending, start, count);
            OutputBuffer answer = new OutputBuffer();

            answer.writeInt(page.total());
            answer.writeUnsignedByte(page.rows().size());

            for (StatsStore.LadderRow row : page.rows()) {
                answer.writeInt(row.position());
                answer.writeLong(row.accountId());
                answer.writeString(row.name());
                writeStats(answer, row.stats());
            }

            channel.writeAndFlush(new StatsPacket(Opcodes.Stats.LADDER_PAGE, answer));
        });
    }

    /**
     * Answers where an account stands on a ladder.
     * @param channel The asking connection.
     * @param family The game family.
     * @param accountId The account.
     * @param type The game's ladder type.
     * @param index The value to sort by.
     * @param descending Whether the highest value comes first.
     */

    public static void position(Channel channel, String family, long accountId, int type, int index, boolean descending) {
        Background.run(channel, () -> {
            Rankings.Source source = index(channel, family);
            StatsStore.Position position = source != null ? source.position(accountId, index, descending)
                    : store.getLadderPosition(accountId, family, type, index, descending);
            OutputBuffer answer = new OutputBuffer();

            answer.writeLong(accountId);
            answer.writeInt(position.position());
            answer.writeInt(position.total());

            channel.writeAndFlush(new StatsPacket(Opcodes.Stats.LADDER_POSITION, answer));
        });
    }

    /**
     * Stores a player's own career bytes.
     * @param channel The player's connection.
     * @param account Its account.
     * @param family The game family.
     * @param stats The bytes.
     */

    public static void writeCareer(Channel channel, Account account, String family, byte[] stats) {
        Background.run(channel, () -> {
            store.writeCareer(account, family, stats);
            channel.writeAndFlush(new StatsPacket(Opcodes.Stats.CAREER_WRITE));
        });
    }

    /**
     * Answers an account's career bytes.
     * @param channel The asking connection.
     * @param family The game family.
     * @param accountId The account.
     */

    public static void readCareer(Channel channel, String family, long accountId) {
        Background.run(channel, () -> {
            byte[] stats = store.readCareer(accountId, family);
            OutputBuffer answer = new OutputBuffer();

            answer.writeLong(accountId);

            // An account that never wrote answers with no bytes.
            if (stats != null) answer.writeBytes(stats);

            channel.writeAndFlush(new StatsPacket(Opcodes.Stats.CAREER_READ, answer));
        });
    }

    /**
     * Writes ladder values as a count byte and the values.
     * @param buffer Where to write them.
     * @param stats The values, or null for none.
     */

    private static void writeStats(OutputBuffer buffer, int[] stats) {
        // No row reads as no values.
        if (stats == null) {
            buffer.writeUnsignedByte(0);
            return;
        }

        buffer.writeUnsignedByte(stats.length);

        for (int value : stats) buffer.writeInt(value);
    }

    /**
     * @param store Where stats are kept from now on.
     */

    public static void setStore(StatsStore store) {
        StatsController.store = store;
    }
}
