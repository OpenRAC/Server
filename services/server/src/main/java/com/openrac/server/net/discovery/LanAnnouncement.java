package com.openrac.server.net.discovery;

import com.openrac.common.utils.logger.Log;
import com.openrac.server.net.discovery.ServiceRecord.Question;
import com.openrac.server.system.constants.DiscoveryConstants;

import java.io.IOException;
import java.net.DatagramPacket;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.InterfaceAddress;
import java.net.MulticastSocket;
import java.net.NetworkInterface;
import java.net.SocketTimeoutException;
import java.nio.ByteBuffer;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/**
 * Announces the server on the local network over IPv4, for the launcher's scan and any other
 * multicast DNS client. Each network has a socket and a thread of its own.
 */

public final class LanAnnouncement implements AutoCloseable {
    private static final InetSocketAddress group = new InetSocketAddress(DiscoveryConstants.MULTICAST_GROUP, DiscoveryConstants.MULTICAST_PORT);

    private final Map<MulticastSocket, ServiceRecord> sockets = new HashMap<>();

    /**
     * Withdraws the announcements. Closing a socket wakes its thread at once.
     */

    @Override
    public void close() {
        sockets.forEach((socket, service) -> {
            try (socket) {
                // A lifetime of zero withdraws the announcement.
                if (!socket.isClosed()) send(socket, group, service.createAnswer(0, 0, null));
            } catch (IOException exception) {
                Log.debug("Could not withdraw the LAN announcement.");
            }
        });
        sockets.clear();
    }

    /**
     * Announces the server on every network its game port accepts connections from.
     * @param bound Where the game port listens.
     */

    public void start(InetSocketAddress bound) {
        try {
            for (NetworkInterface network : NetworkInterface.networkInterfaces().toList()) {
                // Nobody else is on the loopback.
                if (!network.isUp() || network.isLoopback() || !network.supportsMulticast()) continue;

                InterfaceAddress link = findLink(network, bound.getAddress());

                // The server does not listen on every network.
                if (link != null) announce(network, link, bound.getPort());
            }
        } catch (IOException exception) {
            Log.warning("Cannot enumerate LAN interfaces.");
        }

        // Without one nobody on the LAN finds the server.
        if (sockets.isEmpty()) Log.warning("LAN_ANNOUNCE needs a multicast IPv4 interface.");
    }

    /**
     * Finds the address the server has on a network.
     * @param network The network interface.
     * @param bound The address the game port listens on.
     * @return Its first IPv4 address players can reach, or null.
     */

    private static InterfaceAddress findLink(NetworkInterface network, InetAddress bound) {
        for (InterfaceAddress link : network.getInterfaceAddresses()) {
            InetAddress address = link.getAddress();

            // Announce only an address the game port listens on.
            if (address instanceof Inet4Address && (bound.isAnyLocalAddress() || bound.equals(address))) return link;
        }

        return null;
    }

    /**
     * Starts answering on one network.
     * @param network The network interface.
     * @param link The server's address on it.
     * @param port The game port.
     */

    private void announce(NetworkInterface network, InterfaceAddress link, int port) {
        try {
            MulticastSocket socket = open(network);
            ServiceRecord service = new ServiceRecord(link.getAddress().getAddress(), port);

            sockets.put(socket, service);
            Thread.ofPlatform().daemon().name("lan-" + network.getName()).start(() -> serve(socket, link, service));
        } catch (IOException exception) {
            Log.warning("Cannot announce on " + network.getName() + ". Check UDP port 5353.");
        }
    }

    /**
     * Opens a socket on the multicast group.
     * @param network The network interface.
     * @return The socket.
     * @throws IOException If the port is taken or the group cannot be joined.
     */

    private static MulticastSocket open(NetworkInterface network) throws IOException {
        MulticastSocket socket = new MulticastSocket(null);

        try {
            // The system's own resolver listens on the same port.
            socket.setReuseAddress(true);
            socket.bind(new InetSocketAddress(group.getPort()));
            socket.setNetworkInterface(network);
            socket.setTimeToLive(DiscoveryConstants.PACKET_TTL);
            socket.joinGroup(group, network);
            socket.setSoTimeout(DiscoveryConstants.RECEIVE_TIMEOUT_MS);

            return socket;
        } catch (IOException exception) {
            socket.close();
            throw exception;
        }
    }

    /**
     * Repeats the announcement and answers queries until the socket closes.
     * @param socket The network's socket.
     * @param link The server's address on it.
     * @param service What it announces.
     */

    private static void serve(MulticastSocket socket, InterfaceAddress link, ServiceRecord service) {
        // One byte more than fits shows a packet that is too long.
        DatagramPacket packet = new DatagramPacket(new byte[DiscoveryConstants.MAX_QUERY_BYTES + 1], DiscoveryConstants.MAX_QUERY_BYTES + 1);
        long nextAnnouncement = System.nanoTime();
        long nextAnswer = nextAnnouncement;

        try (socket) {
            while (!socket.isClosed()) {
                long now = System.nanoTime();

                // Caches drop the server when it falls silent.
                if (now >= nextAnnouncement) {
                    send(socket, group, service.createAnswer(0, DiscoveryConstants.RECORD_TTL_SECONDS, null));
                    nextAnnouncement = now + TimeUnit.SECONDS.toNanos(DiscoveryConstants.RECORD_TTL_SECONDS / 2);
                }

                // Nothing arrived before the next announcement was due.
                if (!receive(socket, packet)) continue;

                long received = System.nanoTime();

                // A flood gets no more answers than a normal network.
                if (received < nextAnswer || !isLocalQuery(packet, link, service)) continue;

                // Only real answers count towards the limit.
                if (answer(socket, packet, service)) nextAnswer = received + TimeUnit.MILLISECONDS.toNanos(DiscoveryConstants.ANSWER_INTERVAL_MS);
            }
        } catch (IOException exception) {
            // Closing the socket ends the wait the same way.
            if (!socket.isClosed()) Log.warning("LAN announcement stopped.");
        }
    }

    /**
     * Waits a moment for a query.
     * @param socket The network's socket.
     * @param packet Where it goes.
     * @return Whether one arrived.
     * @throws IOException If the socket failed or closed.
     */

    private static boolean receive(MulticastSocket socket, DatagramPacket packet) throws IOException {
        packet.setLength(packet.getData().length);

        try {
            socket.receive(packet);
            return true;
        } catch (SocketTimeoutException exception) {
            return false;
        }
    }

    /**
     * Answers a query: to its sender when it asks for that or cannot take multicast, else to
     * everybody.
     * @param socket The network's socket.
     * @param packet The query.
     * @param service What the network is told.
     * @return Whether it was one for this service.
     * @throws IOException If the answer cannot be sent.
     */

    private static boolean answer(MulticastSocket socket, DatagramPacket packet, ServiceRecord service) throws IOException {
        ByteBuffer query = ByteBuffer.wrap(packet.getData(), 0, packet.getLength());
        Question question = service.readQuestion(query);

        // It asks for another service.
        if (question == Question.NONE) return false;

        InetSocketAddress sender = (InetSocketAddress) packet.getSocketAddress();

        // A plain resolver uses its own port and expects its question back.
        if (packet.getPort() != group.getPort()) {
            ByteBuffer asked = query.slice(DiscoveryConstants.DNS_HEADER_BYTES, query.position() - DiscoveryConstants.DNS_HEADER_BYTES);

            send(socket, sender, service.createAnswer(query.getShort(0), DiscoveryConstants.LEGACY_TTL_SECONDS, asked));
            return true;
        }

        send(socket, question == Question.UNICAST ? sender : group, service.createAnswer(0, DiscoveryConstants.RECORD_TTL_SECONDS, null));
        return true;
    }

    /**
     * Sends one datagram.
     * @param socket The network's socket.
     * @param target Where it goes.
     * @param answer The datagram.
     * @throws IOException If it cannot be sent.
     */

    private static void send(MulticastSocket socket, InetSocketAddress target, byte[] answer) throws IOException {
        socket.send(new DatagramPacket(answer, answer.length, target));
    }

    /**
     * @param packet A received datagram.
     * @param link The server's address on the network.
     * @param service What it announces.
     * @return Whether it is short enough for a query and from the same network.
     */

    private static boolean isLocalQuery(DatagramPacket packet, InterfaceAddress link, ServiceRecord service) {
        return packet.getPort() != 0 && packet.getLength() <= DiscoveryConstants.MAX_QUERY_BYTES && service.isLocal(packet.getAddress(), link.getNetworkPrefixLength());
    }
}
