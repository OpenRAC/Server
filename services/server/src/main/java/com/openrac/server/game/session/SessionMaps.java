package com.openrac.server.game.session;

import com.openrac.common.system.constants.CustomMapConstants;
import com.openrac.server.game.maps.DownloadBudget;
import com.openrac.server.game.maps.MapDownload;

import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.List;

/**
 * A player's custom maps: the ticket it downloads with, which maps it was offered last and the
 * download it runs. The offer changes under the membership lock. Tickets and downloads are also
 * used from the event loops of other connections, so those hold this object's monitor.
 */

public final class SessionMaps {
    private static final SecureRandom random = new SecureRandom();

    private final DownloadBudget budget = new DownloadBudget();

    private volatile byte[] ticket; // Null until the first offer.
    private List<Integer> offered = List.of(); // The numbers of the last offer.
    private MapDownload download; // Null while none runs.

    /**
     * Draws the ticket, which stays the session's until it ends.
     * @return The ticket.
     */

    public synchronized byte[] open() {
        // A new offer keeps a running download's ticket.
        if (ticket == null) {
            byte[] drawn = new byte[CustomMapConstants.TICKET_BYTES];

            random.nextBytes(drawn);
            ticket = drawn;
        }

        return ticket;
    }

    /**
     * Starts a download in place of the one before, which a client that lost its connection
     * leaves behind.
     * @param next The new download, or null for none.
     */

    public void replace(MapDownload next) {
        MapDownload previous;

        synchronized (this) {
            previous = download;
            download = next;
        }

        // One player needs one file at a time.
        if (previous != null) previous.stop();
    }

    /**
     * @param candidate A ticket somebody gave.
     * @return Whether it is this session's. The time it takes tells nothing about the ticket.
     */

    public boolean isTicket(byte[] candidate) {
        return ticket != null && MessageDigest.isEqual(ticket, candidate);
    }

    /**
     * @return Whether the session was offered maps, be it an empty list.
     */

    boolean isOpen() {
        return ticket != null;
    }

    /**
     * @return What the player may still download.
     */

    public DownloadBudget getBudget() {
        return budget;
    }

    /**
     * @return The numbers of the maps it was offered last.
     */

    public List<Integer> getOffered() {
        return offered;
    }

    /**
     * @param offered The numbers of the maps it is offered now.
     */

    public void setOffered(List<Integer> offered) {
        this.offered = offered;
    }
}
