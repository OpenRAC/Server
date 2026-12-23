package com.openrac.hub.home;

import com.openrac.hub.accounts.identity.Profile;
import com.openrac.hub.home.ProfileStore.Clan;
import com.openrac.hub.home.ProfileStore.Command;
import com.openrac.hub.home.ProfileStore.State;
import com.openrac.hub.home.ProfileStore.Transaction;
import com.openrac.identity.PlayerKeys;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;

/** One roster per player, published to every member in the same transaction. */
final class Clans {
    /** One challenge shared by the two current clan leaders. */

    record Challenge(int id, long from, long to, boolean accepted, long expires) {}

    static void apply(Command c, Profile account, State state, Transaction tx, Map<String, State> players, long now) {
        Clan clan = state.clan;
        if (c.action().equals("clan")) {
            String[] fields = c.value().split(",", -1);
            String name = fields[0];
            String tag = fields.length == 2 ? fields[1] : "";
            ProfileStore.require(clan == null && account.id() > 0 && fields.length <= 2 && tag.matches("[A-Z0-9]{0,5}")
                    && name.matches("[A-Za-z0-9 _-]{1,16}") && !name.isBlank(), "invalid");
            ProfileStore.require(players.values().stream().noneMatch(s -> s.clan != null &&
                    (s.clan.id() == account.id() || s.clan.name().equalsIgnoreCase(name))), "linked");
            declineOthers(tx, c.root(), state);
            state.tag = tag;
            state.clan = new Clan(account.id(), name, c.root(), List.of(c.root()), 0, "");
            return;
        }
        ProfileStore.require(clan != null && (clan.leader().equals(c.root()) || c.action().equals("kick") && c.value().equals(c.root())), "owner");
        switch (c.action()) {
            case "challenge", "agree", "decline", "cancelMatch" -> challenge(c, state, tx, players, now);
            case "disband" -> {
                disband(tx, clan);
            }
            case "withdraw" -> {
                ProfileStore.require(state.invited.remove(c.value()) != null, "missing");
                tx.edit(c.value()).inbox.items.remove("clanInvite" + c.root());
            }
            case "notice" -> {
                /* Level 39 displays one current clan bulletin. A stale edit
                 * cannot overwrite a message posted since that screen opened. */
                String[] parts = c.value().split(",", -1);
                ProfileStore.require(parts.length == 2 && parts[0].equals(Integer.toString(clan.messageId()))
                        && parts[1].matches("([0-9a-f]{2}){0,199}"), "stale");
                String text = new String(HexFormat.of().parseHex(parts[1]), StandardCharsets.US_ASCII);
                ProfileStore.require(text.matches("[ -~]*"), "invalid");
                notice(tx, clan, text);
            }
            case "kick" -> leave(tx, c.value(), clan);
            case "leader" -> {
                ProfileStore.require(clan.members().contains(c.value()), "missing");
                cancelInvites(tx, clan.leader());
                publish(tx, new Clan(clan.id(), clan.name(), c.value(), clan.members(), clan.messageId(), clan.message()));
            }
            default -> throw new IllegalArgumentException("invalid");
        }
    }

    /* One invitation per pair of leaders. The game retains only a signed
     * 32-bit id. Refuse any ambiguous id on either side of the transaction. */
    private static void challenge(Command c, State own, Transaction tx, Map<String, State> players, long now) {
        ProfileStore.require(c.value().matches("[1-9][0-9]{0,9}"), "invalid");
        long id = Long.parseLong(c.value());
        own.challenges.values().removeIf(item -> item.expires <= now);
        if (c.action().equals("challenge")) {
            Clan opponent = players.values().stream().map(row -> row.clan)
                    .filter(clan -> clan != null && clan.id() == id).findFirst()
                    .orElseThrow(() -> new IllegalArgumentException("missing"));
            String peer = opponent.leader();
            ProfileStore.require(!peer.equals(c.root()) && !own.blocks.contains(peer), "owner");
            State other = tx.edit(peer);
            ProfileStore.require(!other.blocks.contains(c.root()), "owner");
            other.challenges.values().removeIf(item -> item.expires <= now);
            ProfileStore.require(!own.challenges.containsKey(peer) && own.challenges.size() < 16 && other.challenges.size() < 16
                    && (own.lastSent == 0 || now >= own.lastSent + 5), "quota");
            int ticket = 1 + Integer.parseInt(PlayerKeys.hash(c.signed()).substring(0, 7), 16);
            ProfileStore.require(own.challenges.values().stream().noneMatch(m -> m.id == ticket)
                    && other.challenges.values().stream().noneMatch(m -> m.id == ticket), "linked");
            Challenge match = new Challenge(ticket, own.clan.id(), id, false, now + 7 * 86400);
            own.challenges.put(peer, match);
            other.challenges.put(c.root(), match);
            own.lastSent = now;
            return;
        }

        String peer = own.challenges.entrySet().stream().filter(e -> e.getValue().id == id)
                .findFirst().orElseThrow(() -> new IllegalArgumentException("missing")).getKey();
        Challenge match = own.challenges.remove(peer);
        State other = tx.edit(peer);
        ProfileStore.require(match.equals(other.challenges.remove(c.root())), "stale");
        if (c.action().equals("cancelMatch"))
            ProfileStore.require(match.from == own.clan.id(), "owner");
        else {
            ProfileStore.require(match.to == own.clan.id() && !match.accepted, "owner");
            if (c.action().equals("agree")) {
                Challenge agreed = new Challenge(match.id, match.from, match.to, true, match.expires);
                own.challenges.put(peer, agreed);
                other.challenges.put(c.root(), agreed);
            }
        }
    }

    static void join(Transaction tx, String root, State own, State other, String name) {
        Clan clan = other.clan;
        ProfileStore.require(own.clan == null && clan != null && clan.name().equals(name) && clan.members().size() < 16, "owner");
        List<String> next = new ArrayList<>(clan.members());
        next.add(root);
        own.tag = other.tag;
        declineOthers(tx, root, own);
        publish(tx, new Clan(clan.id(), clan.name(), clan.leader(), next, clan.messageId(), clan.message()));
    }

    static void leave(Transaction tx, String root, Clan clan) {
        List<String> next = new ArrayList<>(clan.members());
        ProfileStore.require(next.remove(root), "missing");
        if (clan.leader().equals(root)) cancelInvites(tx, root);
        tx.edit(root).clan = null;
        tx.edit(root).tag = "";
        if (next.isEmpty()) return;
        String leader = root.equals(clan.leader()) ? next.getFirst() : clan.leader();
        publish(tx, new Clan(clan.id(), clan.name(), leader, next, clan.messageId(), clan.message()));
    }

    /**
     * @param tx Atomic home changes.
     * @param clan Current clan.
     */

    static void disband(Transaction tx, Clan clan) {
        cancelInvites(tx, clan.leader());
        for (String member : clan.members()) {
            tx.edit(member).clan = null;
            tx.edit(member).tag = "";
        }
    }

    /**
     * @param tx Atomic home changes.
     * @param clan Current clan.
     * @param text Replacement bulletin.
     */

    static void notice(Transaction tx, Clan clan, String text) {
        publish(tx, new Clan(clan.id(), clan.name(), clan.leader(), clan.members(), Math.incrementExact(clan.messageId()), text));
    }

    private static void cancelInvites(Transaction tx, String leader) {
        State sender = tx.edit(leader);
        for (String peer : sender.invited.keySet()) tx.edit(peer).inbox.items.remove("clanInvite" + leader);
        sender.invited.clear();
        for (String peer : sender.challenges.keySet()) tx.edit(peer).challenges.remove(leader);
        sender.challenges.clear();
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
