package com.openrac.hub.home;

import com.openrac.hub.accounts.identity.Profile;
import com.openrac.hub.home.ProfileStore.Clan;
import com.openrac.hub.home.ProfileStore.Command;
import com.openrac.hub.home.ProfileStore.State;
import com.openrac.hub.home.ProfileStore.Transaction;

import java.nio.charset.StandardCharsets;
import java.util.HexFormat;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static com.openrac.hub.home.ProfileStore.require;

/** One roster per player, published to every member in the same transaction. */
final class Clans {
    static void apply(Command c, Profile account, State state, Transaction tx, Map<String, State> players) {
        Clan clan = state.clan;
        if (c.action().equals("clan")) {
            require(clan == null && account.id() > 0 && c.value().matches("[A-Za-z0-9 _-]{1,16}") && !c.value().isBlank(), "invalid");
            require(players.values().stream().noneMatch(s -> s.clan != null &&
                    (s.clan.id() == account.id() || s.clan.name().equalsIgnoreCase(c.value()))), "linked");
            declineOthers(tx, c.root(), state);
            state.clan = new Clan(account.id(), c.value(), c.root(), List.of(c.root()), 0, "");
            return;
        }
        require(clan != null && (clan.leader().equals(c.root()) || c.action().equals("kick") && c.value().equals(c.root())), "owner");
        switch (c.action()) {
            case "disband" -> {
                cancelInvites(tx, clan.leader());
                clan.members().forEach(member -> tx.edit(member).clan = null);
            }
            case "withdraw" -> {
                require(state.invited.remove(c.value()) != null, "missing");
                tx.edit(c.value()).inbox.items.remove("clanInvite" + c.root());
            }
            case "notice" -> {
                // Level 39 displays one current clan bulletin. A stale edit
                // cannot overwrite a message posted since that screen opened.
                String[] parts = c.value().split(",", -1);
                require(parts.length == 2 && parts[0].equals(Integer.toString(clan.messageId()))
                        && parts[1].matches("([0-9a-f]{2}){0,199}"), "stale");
                String text = new String(HexFormat.of().parseHex(parts[1]), StandardCharsets.US_ASCII);
                require(text.matches("[ -~]*"), "invalid");
                publish(tx, new Clan(clan.id(), clan.name(), clan.leader(), clan.members(),
                        Math.incrementExact(clan.messageId()), text));
            }
            case "kick" -> leave(tx, c.value(), clan);
            case "leader" -> {
                require(clan.members().contains(c.value()), "missing");
                cancelInvites(tx, clan.leader());
                publish(tx, new Clan(clan.id(), clan.name(), c.value(), clan.members(), clan.messageId(), clan.message()));
            }
            default -> throw new IllegalArgumentException("invalid");
        }
    }

    static void join(Transaction tx, String root, State own, State other, String name) {
        Clan clan = other.clan;
        require(own.clan == null && clan != null && clan.name().equals(name) && clan.members().size() < 16, "owner");
        List<String> next = new ArrayList<>(clan.members());
        next.add(root);
        declineOthers(tx, root, own);
        publish(tx, new Clan(clan.id(), clan.name(), clan.leader(), next, clan.messageId(), clan.message()));
    }

    static void leave(Transaction tx, String root, Clan clan) {
        List<String> next = new ArrayList<>(clan.members());
        require(next.remove(root), "missing");
        if (clan.leader().equals(root)) cancelInvites(tx, root);
        tx.edit(root).clan = null;
        if (next.isEmpty()) return;
        String leader = root.equals(clan.leader()) ? next.getFirst() : clan.leader();
        publish(tx, new Clan(clan.id(), clan.name(), leader, next, clan.messageId(), clan.message()));
    }

    private static void cancelInvites(Transaction tx, String leader) {
        State sender = tx.edit(leader);
        for (String peer : sender.invited.keySet()) tx.edit(peer).inbox.items.remove("clanInvite" + leader);
        sender.invited.clear();
    }

    private static void declineOthers(Transaction tx, String root, State own) {
        for (Inbox.Message note : List.copyOf(own.inbox.items.values())) {
            if (note.kind().equals("clanInvite")) {
                tx.edit(note.from()).invited.remove(root);
                own.inbox.items.remove("clanInvite" + note.from());
            }
        }
    }

    private static void publish(Transaction tx, Clan clan) {
        clan.members().forEach(member -> tx.edit(member).clan = clan);
    }
}
