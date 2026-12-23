package com.openrac.api;

import java.io.IOException;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.SocketException;
import java.util.ArrayList;
import java.util.List;

/**
 * Four ports on loopback that were free a moment ago.
 * @param game The game server's, free for TCP and UDP.
 * @param hub The hub's.
 * @param api The API's.
 * @param mods The mod store's.
 */

record LoopbackPorts(int game, int hub, int api, int mods) {
    static final String HOST = "127.0.0.1";
    private static final int COUNT = 4;

    /**
     * Holds every socket until all ports are found, so none is handed out twice.
     * @return Four ports that are free now.
     * @throws IOException If loopback has none left.
     */

    static LoopbackPorts find() throws IOException {
        InetAddress local = InetAddress.getByName(HOST);
        List<ServerSocket> sockets = new ArrayList<>();

        try {
            while (sockets.size() < COUNT) reserve(sockets, local);

            List<Integer> free = sockets.stream().map(ServerSocket::getLocalPort).toList();
            return new LoopbackPorts(free.get(0), free.get(1), free.get(2), free.get(3));
        } finally {
            for (ServerSocket socket : sockets) socket.close();
        }
    }

    /**
     * @param sockets Where to keep the socket when its port is also free for UDP.
     * @param local The loopback address.
     * @throws IOException If no TCP port is free.
     */

    private static void reserve(List<ServerSocket> sockets, InetAddress local) throws IOException {
        ServerSocket socket = new ServerSocket(0, 1, local);

        try (DatagramSocket ignored = new DatagramSocket(socket.getLocalPort(), local)) {
            sockets.add(socket);
        } catch (SocketException occupied) {
            socket.close();
        }
    }
}
