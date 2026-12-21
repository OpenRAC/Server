package com.openrac.api;

import com.google.gson.JsonElement;
import com.openrac.hub.database.Sql;
import com.openrac.net.packets.model.Admin;
import com.openrac.net.packets.model.Admin.SocialOp;
import com.openrac.net.packets.model.Admin.SocialReply;
import com.openrac.net.packets.model.Admin.SocialRequest;

import java.util.Map;

/** Only the primary hub has access to the sealed home store. */

final class Social {
    /**
     * @param input Authenticated HTTP request.
     * @param sql Audit and role transaction.
     * @param actor Current principal.
     * @param hub Authenticated primary.
     * @return Public metadata or a committed decision.
     */

    static Object dispatch(Input input, Sql sql, Auth.Principal actor, HubLink hub) {
        actor.role().require(Role.Permission.READ);
        // Collection requests have no subject.
        long id = input.target.isEmpty() ? 0 : Input.id(input.target);
        if (input.mutation) return mutate(input, sql, actor, hub, id);

        SocialOp op = SocialOp.valueOf(input.action);
        SocialReply page = call(hub, new SocialRequest(op, id, 0, 0, input.offset(), input.limit() + 1));
        return switch (op) {
            case CLANS -> input.slice(page.clans());
            case CLAN -> page.clans().getFirst();
            case RECOVERIES -> input.slice(page.recoveries());
            case RECOVERY -> page.recoveries().getFirst();
            case MIRRORS -> input.slice(page.mirrors());
            default -> throw Problem.missing();
        };
    }

    /**
     * @param input Operation and required justification.
     * @param sql Role transaction.
     * @param actor Authenticated panel operator.
     * @param hub Primary home writer.
     * @param id Clan or account id.
     * @return Confirmation after the hub commits.
     */

    private static Object mutate(Input input, Sql sql, Auth.Principal actor, HubLink hub, long id) {
        long member = 0;
        SocialOp op;
        if (input.action.equals("CANCEL_RECOVERY")) {
            // Cancelling a key replacement is reserved to owners.
            actor.role().require(Role.Permission.KEYS);
            input.fields("revision", "reason");
            op = SocialOp.CANCEL_RECOVERY;
        } else {
            actor.role().require(Role.Permission.MODERATE_CLANS);
            op = switch (input.text("action", 24)) {
                case "CLEAR_NOTICE" -> SocialOp.CLEAR_NOTICE;
                case "REMOVE_MEMBER" -> SocialOp.REMOVE_MEMBER;
                case "DISBAND" -> SocialOp.DISBAND;
                default -> throw Problem.invalid();
            };
            input.action = "CLAN_" + op;
            // Only member removal accepts an account selector.
            if (op == SocialOp.REMOVE_MEMBER) {
                input.fields("action", "revision", "reason", "account");
                member = required(input, "account");
                input.target += "/" + member;
                AdminService.target(sql, actor, member);
            } else input.fields("action", "revision", "reason");
        }

        long revision = required(input, "revision");
        input.reason = input.text("reason", 512);
        // Check all affected accounts before disbanding a clan.
        if (op == SocialOp.DISBAND) {
            Admin.Clan clan = call(hub, new SocialRequest(SocialOp.CLAN, id, 0, 0, 0, 1)).clans().getFirst();
            for (long account : clan.members()) AdminService.target(sql, actor, account);
        }

        call(hub, new SocialRequest(op, id, revision, member, 0, 1));
        return Map.of("ok", true);
    }

    /**
     * @param input Strict request fields.
     * @param key Required positive integer.
     * @return Integer identifier or revision.
     */

    private static long required(Input input, String key) {
        JsonElement value = input.body.get(key);
        // Keep identifiers numeric throughout the panel round trip.
        if (value == null || !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isNumber()) throw Problem.invalid();

        return Input.id(value.getAsString());
    }

    /**
     * @param hub Authenticated connection.
     * @param request Restricted operation.
     * @return A successful response without internal error details.
     */

    private static SocialReply call(HubLink hub, SocialRequest request) {
        SocialReply reply = hub.social(request);
        return switch (reply.result()) {
            case "OK" -> reply;
            case "NOT_FOUND" -> throw Problem.missing();
            case "INVALID_INPUT" -> throw Problem.invalid();
            case "STALE_REVISION" -> throw new Problem(409, "STALE_REVISION", "Refresh the current revision before retrying.");
            default -> throw Problem.unavailable();
        };
    }
}
