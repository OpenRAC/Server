package com.openrac.api.net.http;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import io.netty.util.NetUtil;

import com.openrac.api.model.auth.Role;

import java.util.Set;

/**
 * Masks personal data in an answer, by the same rule at every depth. Player addresses are masked
 * unless the reader holds PERSONAL_DATA and asked for them with reveal=true. A registration's host is
 * no player's address: whoever holds the permission always reads it, and that is never audited.
 */

final class PersonalData {
    private static final String MASKED = "MASKED";
    private static final String HOST = "host";
    private static final Set<String> personal = Set.of("ip", "clientIp", "email");
    private static final Set<String> personalTargets = Set.of("ip", "ip_prefix", "device");

    private final boolean permitted;
    private final boolean revealing;
    private boolean revealed;

    /**
     * @param role The reader's role.
     * @param revealing Whether the reader asked for addresses.
     */

    PersonalData(Role role, boolean revealing) {
        permitted = role.allows(Role.Permission.PERSONAL_DATA);
        this.revealing = permitted && revealing;
    }

    /**
     * Masks what the reader may not see.
     * @param element The answer, or a part of it.
     */

    void apply(JsonElement element) {
        // A list masks each of its rows.
        if (element.isJsonArray()) element.getAsJsonArray().forEach(this::apply);
        if (!element.isJsonObject()) return;

        JsonObject object = element.getAsJsonObject();
        for (String name : object.keySet()) {
            JsonElement value = object.get(name);
            // Only text and numbers are personal, everything else may hold some.
            if (value.isJsonPrimitive()) applyField(object, name, value.getAsString());
            else apply(value);
        }
    }

    /**
     * Masks one field, or notes that it was read.
     * @param object The object holding it.
     * @param name The field.
     * @param text Its value.
     */

    private void applyField(JsonObject object, String name, String text) {
        // An empty address says nothing, so its masking would mislead.
        if (text.isEmpty()) return;

        // Names of hosts are public, their addresses are not.
        if (name.equals(HOST) && !permitted && isAddress(text)) object.addProperty(name, MASKED);
        if (!isPersonal(object, name)) return;

        // Only a revealed address leaves a trace in the audit.
        if (revealing) revealed = true;
        else object.addProperty(name, MASKED);
    }

    /**
     * @param text A host.
     * @return Whether it is a literal address.
     */

    private static boolean isAddress(String text) {
        return NetUtil.isValidIpV4Address(text) || NetUtil.isValidIpV6Address(text);
    }

    /**
     * @param object The object holding the field.
     * @param name The field.
     * @return Whether it identifies a person, such as the value of an address ban.
     */

    private static boolean isPersonal(JsonObject object, String name) {
        return personal.contains(name) || name.equals("value") && object.has("target") && personalTargets.contains(object.get("target").getAsString());
    }

    /**
     * @return Whether the reader saw personal data.
     */

    boolean isRevealed() {
        return revealed;
    }
}
