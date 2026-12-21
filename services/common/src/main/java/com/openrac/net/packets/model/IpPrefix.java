package com.openrac.net.packets.model;

import io.netty.util.NetUtil;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.Arrays;

/** Numeric IPv4 and IPv6 CIDR only. Peers are masked before hashing, without DNS or zone ids. */
public final class IpPrefix {
    /**
     * @param cidr Numeric address and prefix length.
     * @return The normalized network and prefix length.
     */

    public static String canonical(String cidr) {
        String[] parts = cidr.split("/", -1);
        if (parts.length != 2 || !parts[1].matches("[1-9][0-9]{0,2}") || parts[0].contains("%") || parts[0].contains("["))
            throw new IllegalArgumentException();
        byte[] address = NetUtil.createByteArrayFromIpAddressString(parts[0]);
        if (address == null) throw new IllegalArgumentException();
        return network(address, Integer.parseInt(parts[1]));
    }

    /**
     * @param address Raw network address.
     * @param bits Number of leading network bits.
     * @return The address with host bits removed and its prefix length.
     */

    public static String network(byte[] address, int bits) {
        if (bits < 1 || bits > address.length * 8) throw new IllegalArgumentException();
        byte[] bytes = address.clone();
        Arrays.fill(bytes, (bits + 7) / 8, bytes.length, (byte)0);
        if (bits % 8 != 0) bytes[bits / 8] &= (byte)(0xff << (8 - bits % 8));
        try {
            InetAddress result = InetAddress.getByAddress(bytes);
            if (result.getAddress().length != bytes.length) throw new IllegalArgumentException();
            return result.getHostAddress() + "/" + bits;
        } catch (UnknownHostException malformed) {
            throw new IllegalArgumentException(malformed);
        }
    }
}
