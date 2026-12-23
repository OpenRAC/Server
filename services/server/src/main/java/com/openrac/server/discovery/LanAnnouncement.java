package com.openrac.server.discovery;

import com.openrac.utils.logger.Log;

import java.io.IOException;
import java.net.DatagramPacket;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.InterfaceAddress;
import java.net.MulticastSocket;
import java.net.NetworkInterface;
import java.net.SocketTimeoutException;
import java.nio.BufferUnderflowException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/** IPv4 DNS-SD for the launcher's local PTR scan and ordinary multicast listeners. */
public final class LanAnnouncement implements AutoCloseable {
    private static final InetSocketAddress GROUP = new InetSocketAddress("224.0.0.251", 5353);
    private static final String SERVICE = "_openrac._tcp.local";
    private static final int TTL = 120;
    private final Map<MulticastSocket, Service> sockets = new HashMap<>();

    /** Publish only on interfaces where the game socket accepts connections. */
    public void start(InetSocketAddress bound) {
        try {
            for (NetworkInterface network : NetworkInterface.networkInterfaces().toList()) {
                if (!network.isUp() || network.isLoopback() || !network.supportsMulticast()) continue;
                for (InterfaceAddress link : network.getInterfaceAddresses()) {
                    InetAddress ip = link.getAddress();
                    if (!(ip instanceof Inet4Address) || !bound.getAddress().isAnyLocalAddress() && !bound.getAddress().equals(ip)) continue;
                    try {
                        listen(network, link, bound.getPort());
                    } catch (IOException failure) {
                        Log.warning("Cannot announce on " + network.getName() + ". Check UDP port 5353.");
                    }
                    break;
                }
            }
        } catch (IOException failure) {
            Log.warning("Cannot enumerate LAN interfaces.");
        }
        if (sockets.isEmpty()) Log.warning("LAN_ANNOUNCE needs a multicast IPv4 interface.");
    }

    private void listen(NetworkInterface network, InterfaceAddress link, int port) throws IOException {
        MulticastSocket socket = new MulticastSocket(null);
        try {
            socket.setReuseAddress(true);
            socket.bind(new InetSocketAddress(GROUP.getPort()));
            socket.setNetworkInterface(network);
            socket.setTimeToLive(255);
            socket.joinGroup(GROUP, network);
            socket.setSoTimeout(1000);
            Service service = new Service(link.getAddress().getAddress(), port);
            sockets.put(socket, service);
            Thread.ofPlatform().daemon().name("lan-" + network.getName()).start(() -> serve(socket, link, service));
        } catch (IOException failure) {
            socket.close();
            throw failure;
        }
    }

    private static void serve(MulticastSocket socket, InterfaceAddress link, Service service) {
        byte[] input = new byte[1501];
        DatagramPacket packet = new DatagramPacket(input, input.length);
        long next = System.nanoTime();
        long allow = next;
        try {
            while (!socket.isClosed()) {
                long now = System.nanoTime();
                if (now >= next) {
                    send(socket, GROUP, service.answer(0, TTL, null));
                    next = now + TimeUnit.SECONDS.toNanos(TTL / 2);
                }
                packet.setLength(input.length);
                try {
                    socket.receive(packet);
                } catch (SocketTimeoutException timeout) {
                    continue;
                }
                now = System.nanoTime();
                if (now < allow || packet.getPort() == 0 || packet.getLength() == input.length
                        || !service.local(packet.getAddress(), link.getNetworkPrefixLength())) continue;
                ByteBuffer query = ByteBuffer.wrap(input, 0, packet.getLength());
                boolean legacy = packet.getPort() != GROUP.getPort();
                int question = service.question(query);
                if (question < 0) continue;
                boolean unicast = legacy || question == 1;
                InetSocketAddress destination = unicast ? (InetSocketAddress) packet.getSocketAddress() : GROUP;
                send(socket, destination, service.answer(legacy ? query.getShort(0) : 0, legacy ? 10 : TTL,
                        legacy ? query.slice(12, query.position() - 12) : null));
                allow = now + TimeUnit.MILLISECONDS.toNanos(50);
            }
        } catch (IOException failure) {
            if (!socket.isClosed()) Log.warning("LAN announcement stopped.");
        } finally {
            socket.close();
        }
    }

    private static void send(MulticastSocket socket, InetSocketAddress target, byte[] answer) throws IOException {
        socket.send(new DatagramPacket(answer, answer.length, target));
    }

    /** Close all sockets, waking any blocked receive immediately. */
    @Override
    public void close() {
        sockets.forEach((socket, service) -> {
            try (socket) {
                if (!socket.isClosed()) send(socket, GROUP, service.answer(0, 0, null));
            } catch (IOException failure) {
                Log.debug("Could not withdraw the LAN announcement.");
            }
        });
        sockets.clear();
    }

    /** The host and instance labels are unique per local endpoint. */
    static final class Service {
        private final byte[] ip;
        private final int port;
        private final String host;
        private final String instance;

        Service(byte[] ip, int port) {
            this.ip = ip;
            this.port = port;
            String label = "openrac-" + java.util.HexFormat.of().formatHex(ip) + "-" + port;
            host = label + ".local";
            instance = label + "." + SERVICE;
        }

        boolean local(InetAddress address, int bits) {
            if (!(address instanceof Inet4Address) || bits <= 0 || bits > 32 || address.isMulticastAddress()) return false;
            int difference = ByteBuffer.wrap(ip).getInt() ^ ByteBuffer.wrap(address.getAddress()).getInt();
            return difference >>> (32 - bits) == 0;
        }

        /** A single uncompressed question, exactly as the launcher sends it. */
        int question(ByteBuffer wire) {
            try {
                wire.getShort();
                if (wire.getShort() != 0 || wire.getShort() != 1 || wire.getInt() != 0 || wire.getShort() != 0) return -1;
                StringBuilder name = new StringBuilder();
                for (int n = wire.get() & 255; n != 0; n = wire.get() & 255) {
                    if (n > 63 || name.length() + n > 253) return -1;
                    if (!name.isEmpty()) name.append('.');
                    for (int i = 0; i < n; i++) name.append((char) (wire.get() & 255));
                }
                int type = wire.getShort() & 65535;
                int group = wire.getShort() & 65535;
                if ((group & 32767) != 1 || wire.hasRemaining()) return -1;
                String label = name.toString();
                if ((type == 12 || type == 255) && SERVICE.equalsIgnoreCase(label)
                        || (type == 33 || type == 16 || type == 255) && instance.equalsIgnoreCase(label)
                        || (type == 1 || type == 255) && host.equalsIgnoreCase(label)) return group >>> 15;
            } catch (BufferUnderflowException truncated) {
                return -1;
            }
            return -1;
        }

        private static void name(ByteBuffer out, String value) {
            for (String label : value.split("\\.")) out.put((byte) label.length()).put(label.getBytes(StandardCharsets.US_ASCII));
            out.put((byte) 0);
        }

        private static void record(ByteBuffer out, String owner, int type, int ttl, ByteBuffer data) {
            name(out, owner);
            int group = type == 12 || ttl == 10 ? 1 : 0x8001;
            out.putShort((short) type).putShort((short) group).putInt(ttl).putShort((short) data.position()).put(data.flip());
        }

        byte[] answer(int id, int ttl, ByteBuffer question) {
            ByteBuffer out = ByteBuffer.allocate(1024);
            out.putShort((short) id).putShort((short) 0x8400).putShort((short) (question == null ? 0 : 1))
                    .putShort((short) 4).putInt(0);
            if (question != null) out.put(question);
            ByteBuffer data = ByteBuffer.allocate(128);
            name(data, instance);
            record(out, SERVICE, 12, ttl, data);
            data.clear().putInt(0).putShort((short) port);
            name(data, host);
            record(out, instance, 33, ttl, data);
            record(out, instance, 16, ttl, data.clear().put((byte) 0));
            record(out, host, 1, ttl, data.clear().put(ip));
            return java.util.Arrays.copyOf(out.array(), out.position());
        }
    }
}
