package com.openrac.hub.social;

import java.util.HashMap;
import java.util.Map;

/**
 * Signed records kept for other hubs: their homes' mirror images, and where identities moved to.
 * They share the vault with the homes, under slots with a slash.
 */

final class ForeignRecords {
    private static final String ROUTE = "route/";

    private final HomeVault vault;
    private final HomeQuota quota;
    private final Map<String, String> records = new HashMap<>();

    /**
     * @param vault Where the records are kept.
     * @param quota What they count towards.
     */

    ForeignRecords(HomeVault vault, HomeQuota quota) {
        this.vault = vault;
        this.quota = quota;
    }

    /**
     * @param slot A stored slot.
     * @param text Its record.
     */

    void load(String slot, String text) {
        quota.add(slot.substring(slot.lastIndexOf('/') + 1));
        records.put(slot, text);
    }

    /**
     * Stores a verified record.
     * @param slot Its slot.
     * @param root The identity it belongs to.
     * @param text The record.
     */

    void save(String slot, String root, String text) {
        vault.save(Map.of(slot, text));
        records.put(slot, text);
        quota.add(root);
    }

    /**
     * @param slot A slot.
     * @return Its record, or null.
     */

    String get(String slot) {
        return records.get(slot);
    }

    /**
     * @param slot A slot.
     * @return Whether it is a foreign record rather than a home.
     */

    static boolean isForeign(String slot) {
        return slot.contains("/");
    }

    /**
     * @param authority The hub that signs a home.
     * @param root The identity.
     * @return The slot of that hub's image.
     */

    static String getImageSlot(String authority, String root) {
        return authority + "/" + root;
    }

    /**
     * @param root An identity.
     * @return The slot of its redirect.
     */

    static String getRouteSlot(String root) {
        return ROUTE + root;
    }
}
