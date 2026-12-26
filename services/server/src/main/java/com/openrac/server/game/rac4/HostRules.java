package com.openrac.server.game.rac4;

import com.openrac.common.net.packets.model.rac4.GameMode;
import com.openrac.common.system.constants.ResultConstants;
import com.openrac.server.system.constants.Rac4Constants;

import java.util.Arrays;

/**
 * The rules a host chose, which Deadlocked keeps outside the settings object. Its advert lists them
 * and its rules packet sends them to every player.
 * @param bytes The game's own block of rules.
 */

record HostRules(byte[] bytes) {
    /**
     * Reads the rules a room is listed with.
     * @param advert The host's advert, or no bytes.
     * @return Its rules, all zero without an advert of the right size.
     */

    static HostRules of(byte[] advert) {
        // A host lists its room right after it opens it.
        if (advert.length != Rac4Constants.ADVERT_BYTES) return new HostRules(new byte[Rac4Constants.RULES_BYTES]);

        return new HostRules(Arrays.copyOfRange(advert, Rac4Constants.ADVERT_RULES_OFFSET, Rac4Constants.ADVERT_BYTES));
    }

    /**
     * @param rule Where the rule is.
     * @return Its byte.
     */

    private int read(int rule) {
        return Byte.toUnsignedInt(bytes[rule]);
    }

    /**
     * @param mode The game mode.
     * @return The rule bits a result is signed with, those that decide who wins.
     */

    int getWord(int mode) {
        // Alone means that the winner is a player.
        int word = isIndividual(mode) ? 0 : ResultConstants.RULE_TEAMS;

        // Both name the winner in another way than the score.
        if (read(Rac4Constants.SURVIVOR_RULE) != 0) word |= ResultConstants.RULE_SURVIVOR;
        // Only Conquest has nodes, whatever the rule says elsewhere.
        if (mode == GameMode.CONQUEST.ordinal() && read(Rac4Constants.NODES_RULE) != 0) word |= ResultConstants.RULE_NODES;

        return word;
    }

    /**
     * @param mode The game mode.
     * @return The score that ends the match, as the host set it, 0 for none.
     */

    int getLimit(int mode) {
        return switch (GameMode.get(mode)) {
            case CONQUEST -> read(Rac4Constants.POINT_LIMIT_RULE);
            case CAPTURE_THE_FLAG -> read(Rac4Constants.CAPTURE_LIMIT_RULE);
            case DEATHMATCH, JUGGERNAUT -> read(Rac4Constants.FRAG_LIMIT_RULE);
            case KING_OF_THE_HILL -> read(Rac4Constants.HILL_LIMIT_RULE);
        };
    }

    /**
     * @param mode The game mode.
     * @return Whether everybody plays alone. Two modes always have teams, and Juggernaut never does.
     */

    boolean isIndividual(int mode) {
        return switch (GameMode.get(mode)) {
            // Nodes and flags belong to teams.
            case CONQUEST, CAPTURE_THE_FLAG -> false;
            // One hunts, everybody else is hunted.
            case JUGGERNAUT -> true;
            case DEATHMATCH, KING_OF_THE_HILL -> read(Rac4Constants.TEAMS_RULE) == 0;
        };
    }
}
