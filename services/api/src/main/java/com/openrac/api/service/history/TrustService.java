package com.openrac.api.service.history;

import com.openrac.api.net.hub.HubLink;
import com.openrac.api.system.constants.TelemetryConstants;
import com.openrac.api.utils.ServerSnapshots;
import com.openrac.common.database.Sql;
import com.openrac.common.database.telemetry.TrustDao;
import com.openrac.common.model.fairplay.Evidence;
import com.openrac.common.model.fairplay.Trust;
import com.openrac.common.net.packets.model.admin.AdminAction;
import com.openrac.common.net.packets.model.admin.AdminCommand;
import com.openrac.common.net.packets.model.events.EventKind;
import com.openrac.common.net.packets.model.events.ServerEvent;
import com.openrac.common.net.packets.model.policy.TrustScores;
import com.openrac.common.net.packets.model.servers.NetworkSnapshot;
import com.openrac.common.net.packets.model.servers.ServerMember;
import com.openrac.common.net.packets.model.servers.ServerSnapshot;
import com.openrac.common.system.constants.AdminConstants;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Works out how much a player's word counts from what staff decided before, and tells the servers
 * that ask for it. No server ever learns about players from another one.
 */

public final class TrustService {
    private static final String MISMATCH = "MISMATCH";

    private final HubLink hub;

    /**
     * @param hub Passes the scores on.
     */

    public TrustService(HubLink hub) {
        this.hub = hub;
    }

    /**
     * @param event An event a server reported.
     * @return Which fair play check raised it, empty for none.
     */

    public static String getSource(ServerEvent event) {
        // Missing and split answers to a round accuse nobody.
        if (event.type() == EventKind.INTEGRITY && event.reason().equals(MISMATCH)) return TelemetryConstants.INTEGRITY_SOURCE;

        return event.evidence() == null ? "" : event.channel();
    }

    /**
     * @param sql The transaction.
     * @param registration The hub's run and a server's registration.
     * @param account An account, which may no longer exist.
     * @return What is known of it on that server.
     */

    Trust find(Sql sql, String registration, long account) {
        return find(sql, registration, account, System.currentTimeMillis());
    }

    /**
     * Fixes how much a claim counts at the moment it arrives.
     * @param sql The transaction.
     * @param registration The hub's run and the server's registration.
     * @param evidence What came with the event, or null.
     * @param now When it arrived.
     * @return The claim's weight, zero when it claims nothing.
     */

    double weigh(Sql sql, String registration, Evidence evidence, long now) {
        if (evidence == null || evidence.mask() == 0) return 0;
        if (evidence.reporter() == 0) return TelemetryConstants.GUEST_WEIGHT;

        return find(sql, registration, evidence.reporter(), now).accuracy();
    }

    /**
     * Sends every official server that asked for them its players' scores.
     * @param sql The pool.
     * @param snapshot The network as the hub last saw it.
     * @param now The current time in milliseconds.
     */

    public void publish(Sql sql, NetworkSnapshot snapshot, long now) {
        for (ServerSnapshot server : snapshot.servers()) {
            // A community server may not look into players' history.
            if (!server.official() || !ServerSnapshots.hasCapability(server, AdminConstants.TRUST_SCORES)) continue;

            Set<Long> accounts = ServerSnapshots.getMembers(server).stream().map(ServerMember::account).filter(account -> account > 0)
                    .collect(Collectors.toSet());
            // Guests have no history to score.
            if (accounts.isEmpty()) continue;

            Map<Long, Integer> scores = new HashMap<>();
            new TrustDao(sql).findAll(getRegistration(snapshot, server.id()), accounts, now).forEach((account, trust) -> scores.put(account, trust.score()));
            TrustScores message = new TrustScores(snapshot.boot(), now + AdminConstants.SCORE_LIFETIME_MS, scores);
            hub.execute(new AdminCommand(0, AdminAction.TRUST, server.id(), "", 0, "", null, message));
        }
    }

    /**
     * @param snapshot The network as the hub saw it.
     * @param server A server's registration.
     * @return A name for the registration that no later run of the hub gives out again.
     */

    static String getRegistration(NetworkSnapshot snapshot, int server) {
        return snapshot.boot() + "/" + server;
    }

    /**
     * @param sql The transaction.
     * @param registration The hub's run and a server's registration.
     * @param account An account.
     * @param now The time its age is measured from.
     * @return What is known of it on that server.
     */

    private static Trust find(Sql sql, String registration, long account, long now) {
        return new TrustDao(sql).findAll(registration, Set.of(account), now).get(account);
    }
}
