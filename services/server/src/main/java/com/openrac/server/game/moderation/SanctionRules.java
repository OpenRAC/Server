package com.openrac.server.game.moderation;

import com.openrac.common.net.packets.model.moderation.GameModeration.Action;
import com.openrac.common.net.packets.model.moderation.Roles;
import com.openrac.common.utils.auth.PlayerKeys;
import com.openrac.server.database.moderation.AuditEntry;
import com.openrac.server.database.moderation.ModerationRule;
import com.openrac.server.database.moderation.ModerationStore;
import com.openrac.server.game.session.Session;
import com.openrac.server.system.constants.ModerationConstants;

import java.net.SocketAddress;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Stream;

/**
 * This server's sanctions and administrators, and the bans of the lists it follows. Only verified
 * keys can hold a grant.
 */

public final class SanctionRules {
    private final ModerationStore store;
    private final String owner; // The key that owns the server, empty for none.
    private final String appeal;

    private volatile List<ModerationRule> listRules = List.of(); // From other operators, never saved here.

    /**
     * @param store Where the rules are kept.
     * @param owner The key that owns the server, empty for none.
     * @param appeal Where players appeal, empty for nowhere.
     */

    public SanctionRules(ModerationStore store, String owner, String appeal) {
        // A mistyped key would leave the server without an owner.
        if (!owner.isEmpty() && !PlayerKeys.isValid(owner)) throw new IllegalArgumentException("Invalid SERVER_OWNER_KEY");

        this.store = store;
        this.owner = owner;
        this.appeal = appeal;
    }

    /**
     * Makes a player an administrator, or takes that back.
     * @param audit The decision.
     * @param key The player's verified key.
     * @param granted Whether it becomes one.
     * @return Whether the change was saved.
     */

    public boolean grant(AuditEntry audit, String key, boolean granted) {
        // The owner's rank comes from the settings alone.
        if (!PlayerKeys.isValid(key) || key.equals(owner)) return false;

        return store.commit(audit, state -> {
            // A grant is a set entry, so repeating one is harmless.
            if (granted) state.getGrants().add(key);
            else state.getGrants().remove(key);
        });
    }

    /**
     * Adds a sanction, replacing the player's earlier one of the same kind.
     * @param audit The decision, with how long it lasts.
     * @param action The sanction.
     * @param target The player.
     * @return Whether it was saved.
     */

    public boolean add(AuditEntry audit, Action action, Session target) {
        String subject = SubjectKeys.of(target, action);

        // The player may lack the identity this sanction needs.
        if (subject.isEmpty() || isFull()) return false;

        return store.commit(audit, state -> {
            state.getRules().removeIf(rule -> rule.getAction() == action && rule.subject().equals(subject));
            state.getRules().add(new ModerationRule(state.takeNumber(), action.ordinal(), subject, target.getPlayerKey(), target.getName(),
                    audit.name(), audit.reason(), ModerationRule.getDeadline(audit.minutes()), appeal));
        });
    }

    /**
     * Changes a sanction's length and reason, or lifts it.
     * @param audit The decision, with the new length and reason.
     * @param id The rule's number.
     * @param lifted Whether it ends now.
     * @return Whether the change was saved.
     */

    public boolean edit(AuditEntry audit, int id, boolean lifted) {
        ModerationRule old = find(id);

        // It expired, or somebody else lifted it.
        if (old == null) return false;

        return store.commit(audit, state -> {
            state.getRules().remove(old);

            // An edited rule keeps its number and whom it is about.
            if (!lifted) state.getRules().add(new ModerationRule(id, old.kind(), old.subject(), old.key(), old.player(),
                    audit.name(), audit.reason(), ModerationRule.getDeadline(audit.minutes()), appeal));
        });
    }

    /**
     * Finds the rules a login falls under. A rename order only holds while the player keeps the name.
     * @param account The verified account, 0 for none.
     * @param key The verified key, empty for none.
     * @param device The device id, empty for none.
     * @param name The name the player shows.
     * @param peer The other end of the connection.
     * @param session The session id, 0 before there is one.
     * @return The rules that apply now, this server's own first.
     */

    public List<ModerationRule> findMatching(long account, String key, String device, String name, SocketAddress peer, int session) {
        List<ModerationRule> own = store.getState().getRules();
        List<ModerationRule> followed = listRules;

        // Most servers sanction nobody, so hash no address.
        if (own.isEmpty() && followed.isEmpty()) return List.of();

        Set<String> subjects = SubjectKeys.ofLogin(account, key, device, peer, session);
        String baseName = removeTag(name, key);
        long now = System.currentTimeMillis();

        return Stream.concat(own.stream(), followed.stream())
                .filter(rule -> rule.isActive(now) && subjects.contains(rule.subject())
                        && (!rule.isRename() || removeTag(rule.player(), key).equalsIgnoreCase(baseName)))
                .toList();
    }

    /**
     * Finds an active rule.
     * @param id Its number.
     * @return The rule, or null.
     */

    public ModerationRule find(int id) {
        return getActive().stream().filter(rule -> rule.id() == id).findFirst().orElse(null);
    }

    /**
     * Takes the key digits off a name the server made unique.
     * @param name The name shown.
     * @param key The player's key.
     * @return The name the player chose.
     */

    private static String removeTag(String name, String key) {
        // Guests have no key to tell them apart by.
        if (key.length() < ModerationConstants.NAME_TAG_DIGITS) return name;

        String tag = " #" + key.substring(0, ModerationConstants.NAME_TAG_DIGITS).toUpperCase(Locale.ROOT);

        return name.endsWith(tag) ? name.substring(0, name.length() - tag.length()) : name;
    }

    /**
     * @return The sanctions that still apply, oldest first.
     */

    public List<ModerationRule> getActive() {
        long now = System.currentTimeMillis();

        return store.getState().getRules().stream().filter(rule -> rule.isActive(now)).toList();
    }

    /**
     * Works out a player's rank on this server.
     * @param key The verified key, empty for a guest.
     * @param managed The rank the hub gives it.
     * @return The stronger of the server's own rank and the hub's.
     */

    public Roles getRole(String key, Roles managed) {
        // Nothing here outranks an owner, and guests have no rank here.
        if (key.isEmpty() || managed == Roles.OWNER) return managed;
        // The operator names the owner in the settings.
        if (key.equals(owner)) return Roles.OWNER;

        return store.getState().getGrants().contains(key) ? Roles.ADMIN : managed;
    }

    /**
     * @return Whether no further sanction fits, expired ones not counted.
     */

    private boolean isFull() {
        // Counting the active ones is only worth it near the limit.
        return store.getState().getRules().size() >= ModerationConstants.MAX_RULES && getActive().size() >= ModerationConstants.MAX_RULES;
    }

    /**
     * @param rules The bans of every list this server follows.
     */

    public void setListRules(List<ModerationRule> rules) {
        listRules = List.copyOf(rules);
    }
}
