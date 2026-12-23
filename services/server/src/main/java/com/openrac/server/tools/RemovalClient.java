package com.openrac.server.tools;

import com.openrac.common.net.packets.Opcodes;
import com.openrac.common.net.packets.Packets;
import com.openrac.common.net.packets.model.InputBuffer;
import com.openrac.common.net.packets.model.OutgoingPacket;
import com.openrac.common.net.packets.model.OutputBuffer;
import com.openrac.common.net.packets.model.hello.DiscRegion;
import com.openrac.common.net.packets.out.HelloPacket;
import com.openrac.common.system.constants.CapabilityConstants;
import com.openrac.common.system.constants.TlsConstants;
import com.openrac.server.system.constants.PublisherConstants;

import java.io.Closeable;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.net.InetSocketAddress;
import javax.net.ssl.SSLParameters;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;

/** Submits a signed name removal to a hub over TLS, in the launcher's place. */

final class RemovalClient implements Closeable {
    private final SSLSocket socket;
    private final DataInputStream in;
    private final DataOutputStream out;

    /**
     * Connects to the hub and verifies its certificate against its name.
     * @param host The hub's name.
     * @param port The hub's port.
     * @throws IOException If the connection or the certificate fails.
     */

    RemovalClient(String host, int port) throws IOException {
        socket = (SSLSocket) SSLSocketFactory.getDefault().createSocket();

        try {
            connect(host, port);
            in = new DataInputStream(socket.getInputStream());
            out = new DataOutputStream(socket.getOutputStream());
        } catch (IOException exception) {
            socket.close();
            throw exception;
        }
    }

    /**
     * Closes the connection.
     * @throws IOException If the socket cannot be closed.
     */

    @Override
    public void close() throws IOException {
        socket.close();
    }

    /**
     * Opens the connection and finishes the handshake.
     * @param host The hub's name.
     * @param port The hub's port.
     * @throws IOException If the connection or the certificate fails.
     */

    private void connect(String host, int port) throws IOException {
        socket.connect(new InetSocketAddress(host, port), PublisherConstants.TIMEOUT_MS);
        socket.setSoTimeout(PublisherConstants.TIMEOUT_MS);

        SSLParameters parameters = socket.getSSLParameters();

        parameters.setEndpointIdentificationAlgorithm("HTTPS");
        parameters.setProtocols(new String[]{TlsConstants.PROTOCOL});
        socket.setSSLParameters(parameters);
        socket.startHandshake();
    }

    /**
     * Submits a signed removal and waits until the hub confirms it.
     * @param signed The signed change.
     * @param version The version it asks for.
     * @throws IOException If this is no hub with keys, or it refuses.
     */

    void submit(String signed, long version) throws IOException {
        greet();

        OutgoingPacket request = new OutgoingPacket(Packets.ACCOUNT.ordinal(), Opcodes.Account.IDENTITY.ordinal());

        request.writeString("apply:" + signed);
        request.writeString("");
        send(request);

        byte[] reply = receive();

        // The hub's notice comes ahead of the answer.
        if (reply.length >= 2 && reply[0] == Packets.UI.ordinal() && reply[1] == Opcodes.Ui.NOTICE.ordinal()) reply = receive();

        // Anything but the confirmed version means nothing changed.
        if (!isConfirmed(new InputBuffer(reply), version)) throw new IOException("Hub did not confirm the removal");
    }

    /**
     * Introduces itself like a launcher and checks that the other end is a hub with keys.
     * @throws IOException If it is anything else.
     */

    private void greet() throws IOException {
        HelloPacket hello = new HelloPacket("launcher-1", "Player", CapabilityConstants.CLIENT_KEYS, 0, "", DiscRegion.UNKNOWN, 0);

        hello.writeString("none");
        send(hello);

        byte[] greeting = receive();
        byte[] offer = receive();

        // Only a hub with keys takes removals.
        if (greeting.length != PublisherConstants.GREETING_BYTES || greeting[0] != Packets.HELLO.ordinal() || !isKeyHub(offer))
            throw new IOException("This endpoint is not a key hub");
    }

    /**
     * Sends one packet with its length ahead of it.
     * @param packet The packet.
     * @throws IOException If the connection fails.
     */

    private void send(OutputBuffer packet) throws IOException {
        out.writeInt(packet.size());
        out.write(packet.toByteArray());
        out.flush();
    }

    /**
     * Reads one packet.
     * @return The packet without its length.
     * @throws IOException If the connection fails or the length is out of range.
     */

    private byte[] receive() throws IOException {
        int length = in.readInt();

        // The hub's answers are all short.
        if (length < 1 || length > PublisherConstants.MAX_FRAME_BYTES) throw new IOException("Invalid hub response");

        byte[] frame = new byte[length];

        in.readFully(frame);

        return frame;
    }

    /**
     * @param offer The hub's second packet.
     * @return Whether its feature byte shows a hub that takes keys.
     */

    private static boolean isKeyHub(byte[] offer) {
        return offer.length > PublisherConstants.FEATURES_OFFSET && offer[0] == Packets.UDP.ordinal()
                && (offer[PublisherConstants.FEATURES_OFFSET] & PublisherConstants.KEY_HUB_FEATURES) == PublisherConstants.KEY_HUB_FEATURES;
    }

    /**
     * @param reply The hub's answer.
     * @param version The version asked for.
     * @return Whether the hub now holds that version.
     */

    private static boolean isConfirmed(InputBuffer reply, long version) {
        return reply.readUnsignedByte() == Packets.ACCOUNT.ordinal() && reply.readUnsignedByte() == Opcodes.Account.REPLY.ordinal()
                && reply.readStrictString(PublisherConstants.MAX_REPLY_BYTES).startsWith("ok:" + version + "::") && reply.size() == 0;
    }
}
