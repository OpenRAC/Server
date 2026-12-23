package com.openrac.api.utils;

import io.netty.util.NetUtil;

import com.openrac.api.net.http.ApiException;
import com.openrac.api.system.constants.HttpConstants;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.List;

/**
 * Numeric addresses, as callers send them and proxies forward them.
 */

public final class AddressUtils {
    private AddressUtils() {}

    /**
     * @param literal A numeric address. No name is ever resolved.
     * @return Its one spelling.
     */

    public static String canonicalize(String literal) {
        byte[] bytes = NetUtil.createByteArrayFromIpAddressString(literal);
        // Zones and brackets have no place in a stored address.
        if (bytes == null || literal.contains("%") || literal.contains("[")) throw ApiException.invalid();

        try {
            return InetAddress.getByAddress(bytes).getHostAddress();
        } catch (UnknownHostException invalid) {
            throw ApiException.invalid();
        }
    }

    /**
     * Ignores a forwarded address unless a trusted proxy supplied exactly one.
     * @param peer The other end of the connection.
     * @param forwarded Every forwarded address header.
     * @return The caller's address.
     */

    public static String resolveClient(String peer, List<String> forwarded) {
        // A caller could add a second header to confuse the proxy's.
        if (forwarded.size() != 1 || !HttpConstants.TRUSTED_PROXIES.contains(peer)) return peer;

        String address = forwarded.getFirst();
        // Only a plain literal can replace the peer.
        if (address.contains("%") || address.contains("[")) return peer;
        if (!NetUtil.isValidIpV4Address(address) && !NetUtil.isValidIpV6Address(address)) return peer;

        return canonicalize(address);
    }
}
