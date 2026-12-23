package com.openrac.api.net.hub;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.openrac.common.net.packets.model.web.WebOperation;
import com.openrac.common.net.packets.model.web.WebRequest;
import com.openrac.common.system.constants.AdminConstants;

/**
 * Which requests tell the hub a browser's network.
 */

@DisplayName("Hub client")
class HubClientTests {
    @Test
    @DisplayName("Only write operations negotiated with a new hub carry a network address")
    void testNetworkAddress() {
        String network = "2001:db8::1";
        ScopedValue.where(HubClient.source, network).run(() -> {
            for (WebOperation operation : WebOperation.values()) {
                WebRequest request = new WebRequest(operation, 1, 2, "value", "proof");
                Assertions.assertSame(request, HubClient.withSource(request, AdminConstants.READY_REMOVE_NAME));
                WebRequest forwarded = HubClient.withSource(request, AdminConstants.READY_SOCIAL_ADDRESS);
                switch (operation) {
                    case INVITE, ACCEPT, REMOVE, UNBLOCK, LEAVE ->
                            Assertions.assertEquals(new WebRequest(operation, 1, 2, network, "proof"), forwarded);
                    default -> Assertions.assertSame(request, forwarded);
                }
            }
        });
    }
}
