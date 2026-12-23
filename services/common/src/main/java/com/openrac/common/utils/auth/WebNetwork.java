package com.openrac.common.utils.auth;

import com.openrac.common.system.constants.IdentityConstants;
import com.openrac.common.utils.IpPrefix;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.HexFormat;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * A one-code network comparison for the browser and the hub's actual launcher peer.
 */

public final class WebNetwork {
    private static final String ALGORITHM = "HmacSHA256";

    private WebNetwork() {}

    /**
     * @param key Random 32-byte secret shared on the authenticated service link.
     * @param code Browser code, to keep separate challenges unlinkable.
     * @param address Raw IPv4 or IPv6 socket address.
     * @return Lowercase HMAC-SHA256 of the canonical network and code.
     */

    public static String digest(String key, String code, byte[] address) {
        String text = IdentityConstants.WEB_NETWORK_DOMAIN + code + ":" + IpPrefix.network(address);

        try {
            Mac mac = Mac.getInstance(ALGORITHM);

            mac.init(new SecretKeySpec(HexFormat.of().parseHex(key), ALGORITHM));

            return HexFormat.of().formatHex(mac.doFinal(text.getBytes(StandardCharsets.UTF_8)));
        } catch (GeneralSecurityException unavailable) {
            throw new IllegalStateException(unavailable);
        }
    }
}
