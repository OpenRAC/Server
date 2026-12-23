package com.openrac.hub.social;

import com.openrac.hub.system.constants.MirrorConstants;

import java.util.List;
import java.util.Set;

/**
 * Where this hub's homes live and who mirrors them, as its operator set it up.
 * @param address The address players reach this hub on as a home, or empty.
 * @param destinations The mirrors it delivers to.
 * @param authorities The hubs whose images it keeps.
 * @param maxPlayers How many players may have a home here.
 * @param localOnly Whether only identities registered here may have one.
 */

public record MirrorSettings(String address, Set<String> destinations, Set<String> authorities, int maxPlayers, boolean localOnly) {
    /**
     * @return The settings of the environment.
     */

    public static MirrorSettings load() {
        return new MirrorSettings(MirrorConstants.getAddress(), MirrorConstants.getDestinations(), MirrorConstants.getAuthorities(),
                MirrorConstants.getMaxPlayers(), MirrorConstants.isLocalOnly());
    }

    /**
     * @param endpoint An address a player signed.
     * @return Whether it can mean this hub. A hub without an address takes any.
     */

    boolean isHere(String endpoint) {
        return address.isEmpty() || address.equals(endpoint);
    }

    /**
     * @param homes A player's ordered homes.
     * @return Whether this hub is the first and knows how to reach the others.
     */

    boolean isServed(List<String> homes) {
        // Without an address of its own a hub cannot order mirrors.
        boolean primary = address.isEmpty() ? homes.size() == 1 : homes.getFirst().equals(address);

        return primary && destinations.containsAll(HomeState.getMirrors(homes));
    }
}
