package com.openrac.server.game.moderation;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.openrac.common.net.packets.model.moderation.GameModeration.Action;
import com.openrac.common.net.packets.model.moderation.Roles;
import com.openrac.server.database.moderation.AuditEntry;
import com.openrac.server.database.moderation.ModerationRule;
import com.openrac.server.database.moderation.ModerationStore;
import com.openrac.server.game.session.Session;

import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Grants and sanctions across a restart, with every decision in the log.
 */

@DisplayName("Sanction rules")
class SanctionRulesTests {
    @Test
    @DisplayName("Policy restart roles edits and audit")
    void testPolicyRestartRolesEditsAndAudit(@TempDir Path folder) throws Exception {
        SanctionRules rules = new SanctionRules(new ModerationStore(folder), Players.OWNER_KEY, "https://host.test/appeal");
        Assertions.assertEquals(Roles.OWNER, rules.getRole(Players.OWNER_KEY, Roles.PLAYER));
        Session actor = Players.create("Head", Players.OWNER_KEY), target = Players.create("Player", Players.PLAYER_KEY);
        AuditEntry audit = AuditLog.createEntry(actor, "ADD", Players.PLAYER_KEY, 43200, "Spam");
        Assertions.assertTrue(rules.grant(audit, Players.PLAYER_KEY, true));
        Assertions.assertFalse(rules.grant(audit, Players.OWNER_KEY, false));
        Assertions.assertEquals(Roles.ADMIN, rules.getRole(Players.PLAYER_KEY, Roles.PLAYER));
        Assertions.assertTrue(rules.grant(audit, Players.PLAYER_KEY, false));
        Assertions.assertTrue(rules.add(audit, Action.KEY, target));
        SanctionRules saved = new SanctionRules(new ModerationStore(folder), Players.OWNER_KEY, "");
        Assertions.assertEquals(Roles.PLAYER, saved.getRole(Players.PLAYER_KEY, Roles.PLAYER));
        ModerationRule rule = saved.findMatching(0, Players.PLAYER_KEY, "", "New name", null, 0).getFirst();
        Assertions.assertEquals("Head", rule.author());
        Assertions.assertEquals("Spam", rule.reason());
        Assertions.assertTrue(rule.until() > System.currentTimeMillis() + 29L * 86400000);
        Assertions.assertEquals("https://host.test/appeal", rule.appeal());
        Assertions.assertTrue(saved.edit(AuditLog.createEntry(actor, "EDIT", Players.PLAYER_KEY, 0, "Abuse"), rule.id(), false));
        Assertions.assertEquals(Long.MAX_VALUE, saved.getActive().getFirst().until());
        Assertions.assertTrue(saved.edit(audit, rule.id(), true));
        Assertions.assertTrue(saved.getActive().isEmpty());
        Assertions.assertTrue(saved.add(audit, Action.RENAME, target));
        Assertions.assertTrue(saved.findMatching(0, Players.PLAYER_KEY, "", "New name", null, 0).isEmpty());
        Assertions.assertFalse(saved.findMatching(0, Players.PLAYER_KEY, "", "Player", null, 0).isEmpty());
        Assertions.assertEquals(6, Files.readAllLines(folder.resolve("actions.jsonl")).size());
    }
}
