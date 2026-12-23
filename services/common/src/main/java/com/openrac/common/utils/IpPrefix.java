package com.openrac.common.utils;

import io.netty.util.NetUtil;

import com.openrac.common.system.constants.NetworkConstants;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.Arrays;

/**
 * Networks as an address and a prefix length. Numeric IPv4 and IPv6 only: peers are masked before
 * hashing, without DNS or zone ids. Whatever is not a network throws an {@link IllegalArgumentException}.
 */

public final class IpPrefix {

    private IpPrefix() {}

    /**
     * @param cidr Numeric address and prefix length.
     * @return The normalized network and prefix length.
     */

    public static String canonical(String cidr) {
        String[] parts = cidr.split("/", -1);

        // Zone ids and brackets are for sockets, not for networks.
        if (parts.length != 2 || !parts[1].matches("[1-9][0-9]{0,2}") || parts[0].contains("%") || parts[0].contains("[")) throw new IllegalArgumentException();

        byte[] address = NetUtil.createByteArrayFromIpAddressString(parts[0]);

        // A name would need DNS.
        if (address == null) throw new IllegalArgumentException();

        return network(address, Integer.parseInt(parts[1]));
    }

    /**
     * @param address Raw network address.
     * @return The network a restriction covers: /24 for IPv4, /64 for IPv6.
     */

    public static String network(byte[] address) {
        // An IPv6 network is far larger than an IPv4 one.
        return network(address, address.length == Integer.BYTES ? NetworkConstants.IPV4_NETWORK_BITS : NetworkConstants.IPV6_NETWORK_BITS);
    }

    /**
     * @param address Raw network address.
     * @param bits Number of leading network bits.
     * @return The address with host bits removed and its prefix length.
     */

    public static String network(byte[] address, int bits) {
        // A prefix of nothing would match everybody.
        if (bits < 1 || bits > address.length * Byte.SIZE) throw new IllegalArgumentException();

        byte[] bytes = address.clone();
        int partial = bits % Byte.SIZE;

        Arrays.fill(bytes, (bits + Byte.SIZE - 1) / Byte.SIZE, bytes.length, (byte) 0);

        // The prefix may end inside a byte.
        if (partial != 0) bytes[bits / Byte.SIZE] &= (byte) (0xff << (Byte.SIZE - partial));

        try {
            InetAddress result = InetAddress.getByAddress(bytes);

            // Java turns an IPv4-mapped IPv6 address into an IPv4 one.
            if (result.getAddress().length != bytes.length) throw new IllegalArgumentException();

            return result.getHostAddress() + "/" + bits;
        } catch (UnknownHostException malformed) {
            throw new IllegalArgumentException(malformed);
        }
    }
}
