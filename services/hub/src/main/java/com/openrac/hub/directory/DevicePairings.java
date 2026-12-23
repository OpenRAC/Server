package com.openrac.hub.directory;

import com.openrac.common.utils.auth.PlayerKeys;
import com.openrac.hub.model.Refusal;
import com.openrac.hub.social.SocialLimits;
import com.openrac.hub.system.constants.DirectoryConstants;

import java.util.HashMap;
import java.util.Map;

/**
 * New devices waiting for an existing one to approve them, each under the short code it shows.
 */

final class DevicePairings {
    private final NameLog log;
    private final SocialLimits limits;
    private final Map<String, Pairing> pairings = new HashMap<>(); // Keyed by code.

    /**
     * @param log The directory, which knows the devices already in use.
     * @param limits The write budget a request draws from.
     */

    DevicePairings(NameLog log, SocialLimits limits) {
        this.log = log;
        this.limits = limits;
    }

    /**
     * Registers a new device's request.
     * @param value Its key, the request time and proof of possession.
     * @param now Epoch second.
     * @return A short commitment to the key, for the player to type.
     */

    String open(String value, long now) {
        String[] fields = value.split(":");

        pairings.values().removeIf(pairing -> pairing.expires() <= now);
        Refusal.INVALID.unless(fields.length == 3 && fields[1].matches("[0-9]{1,12}")
                && Math.abs(now - Long.parseLong(fields[1])) <= DirectoryConstants.PAIRING_CLOCK_SKEW_SECONDS);
        String device = fields[0];

        Refusal.INVALID.unless(PlayerKeys.verify(device, DirectoryConstants.PAIRING_DOMAIN + device + ":" + fields[1], fields[2])
                && log.getOwner(device).isEmpty());
        Refusal.BUSY.unless(pairings.size() < DirectoryConstants.MAX_PAIRINGS);

        limits.takeWrite(device, now);
        pairings.put(getCode(device), new Pairing(device, now + DirectoryConstants.PAIRING_SECONDS));

        return getCode(device);
    }

    /**
     * Refuses to link a device that did not ask just now.
     * @param device The device an approval names.
     * @param now Epoch second.
     */

    void require(String device, long now) {
        Refusal.EXPIRED.unless(find(getCode(device), now).equals(device));
    }

    /**
     * @param device A device that is linked now.
     */

    void close(String device) {
        pairings.remove(getCode(device));
    }

    /**
     * @param code Code shown on the new device.
     * @param now Epoch second.
     * @return The device key an existing device may approve.
     */

    String find(String code, long now) {
        Pairing pairing = pairings.get(code);

        Refusal.EXPIRED.unless(pairing != null && pairing.expires() > now);

        return pairing.device();
    }

    /**
     * @param device A device key.
     * @return Its code.
     */

    private static String getCode(String device) {
        return PlayerKeys.hash(DirectoryConstants.PAIRING_DOMAIN + device).substring(0, DirectoryConstants.PAIRING_CODE_LENGTH);
    }

    /**
     * A pending device's request.
     * @param device Its key.
     * @param expires When the request is forgotten.
     */

    private record Pairing(String device, long expires) {}
}
