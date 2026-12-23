package com.openrac.hub.home;

import com.openrac.hub.indexer.Ingest;
import com.openrac.hub.indexer.Rankings;
import com.openrac.hub.stats.StatsStore;
import com.openrac.net.packets.model.OutputBuffer;

import java.util.HexFormat;

/** Signed launcher requests to an independently selected ranking hub. */
final class PlayerIndex {
    static String request(ProfileStore.Command command, long account, long now) {
        Ingest index = Ingest.current();
        ProfileStore.require(index != null && account > 0 && Math.abs(now - command.version()) <= 90, "owner");
        String value = command.value();
        if (command.action().equals("receipt")) {
            ProfileStore.require(value.length() > 128 && value.length() <= 4096, "invalid");
            byte[] bytes = HexFormat.of().parseHex(value);
            return index.accept(bytes, account, now * 1000).name();
        }
        return query(value, index);
    }

    static String query(String value, Rankings.Source index) {
        ProfileStore.require(value.matches("[234] [0-9]{1,10} [0-9]{1,2} [01] [0-9]{1,10} [0-9]{1,2}"), "invalid");
        String[] fields = value.split(" ");
        long id = Long.parseLong(fields[1]);
        int column = Integer.parseInt(fields[2]);
        boolean descending = fields[3].equals("1");
        int start = Integer.parseInt(fields[4]);
        int count = Integer.parseInt(fields[5]);
        ProfileStore.require(id <= Integer.MAX_VALUE && start >= 1 && count > 0 && count <= 32, "invalid");
        OutputBuffer answer = new OutputBuffer();
        switch (fields[0]) {
            case "2" -> {
                Rankings.Rank rank = index.rank(id);
                answer.writeInt(0);
                if (rank == null) answer.writeUnsignedByte(0);
                else values(answer, rank.ladder());
            }
            case "3" -> {
                StatsStore.LadderPage page = index.page(column, descending, start, count);
                answer.writeInt(page.total());
                answer.writeUnsignedByte(page.rows().size());
                for (StatsStore.LadderRow row : page.rows()) {
                    answer.writeInt(row.position());
                    answer.writeLong(row.accountId());
                    answer.writeString(row.name());
                    values(answer, row.stats());
                }
            }
            case "4" -> {
                StatsStore.Position position = index.position(id, column, descending);
                answer.writeInt(position.position());
                answer.writeInt(position.total());
            }
            default -> throw new IllegalArgumentException("invalid");
        }
        return HexFormat.of().formatHex(answer.toByteArray());
    }

    private static void values(OutputBuffer answer, int[] stats) {
        // The nine verified columns fit even the largest page.
        int count = Math.min(9, stats.length);
        answer.writeUnsignedByte(count);
        for (int i = 0; i < count; i++) answer.writeInt(stats[i]);
    }
}
