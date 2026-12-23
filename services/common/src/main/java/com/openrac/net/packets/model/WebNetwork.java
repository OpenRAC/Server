package com.openrac.net.packets.model;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.HexFormat;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/** A one-code network comparison for the browser and the hub's actual launcher peer. */

public final class WebNetwork {
    /**
     * @param key Random 32-byte secret shared on the authenticated service link.
     * @param code Browser code, to keep separate challenges unlinkable.
     * @param address Raw IPv4 or IPv6 socket address.
     * @return Lowercase HMAC-SHA256 of the canonical network and code.
     */

    public static String digest(String key, String code, byte[] address) {
        String network = IpPrefix.network(address, address.length == 4 ? 24 : 64);
        String text = "openrac-web-network-v1:" + code + ":" + network;
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(HexFormat.of().parseHex(key), "HmacSHA256"));
            return HexFormat.of().formatHex(mac.doFinal(text.getBytes(StandardCharsets.UTF_8)));
        } catch (GeneralSecurityException unavailable) {
            throw new IllegalStateException(unavailable);
        }
    }

    private WebNetwork() {}
}
