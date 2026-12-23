package com.openrac.hub.moderation.banlist;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Publisher policy checks use the exact advertised address. */
@DisplayName("Official listings")
class EligibilityTests {
    @Test
    @DisplayName("Deletion policy requires a public HTTPS page and the matching port")
    void testDeletionPolicyRequiresAPublicPageAndMatchingPort() {
        String policy = "rac:7770=https://operator.example/delete";
        Assertions.assertTrue(Eligibility.policy(policy, "RAC", 7770));
        Assertions.assertFalse(Eligibility.policy(policy, "rac", 7771));
        Assertions.assertFalse(Eligibility.policy(policy, "other", 7770));
        Assertions.assertFalse(Eligibility.policy("rac:7770=http://host", "rac", 7770));
        Assertions.assertFalse(Eligibility.policy("rac:7770=https://a:b@host", "rac", 7770));
    }
}
