package com.openrac.hub.social;

import com.openrac.common.net.packets.Opcodes;
import com.openrac.common.net.packets.Packets;
import com.openrac.common.net.packets.model.InputBuffer;
import com.openrac.common.net.packets.model.OutputBuffer;
import com.openrac.common.net.packets.model.hello.DiscRegion;
import com.openrac.common.net.packets.out.AccountPacket;
import com.openrac.common.net.packets.out.HelloPacket;
import com.openrac.common.system.constants.CapabilityConstants;
import com.openrac.hub.social.model.HomeEndpoint;
import com.openrac.hub.social.model.MirrorDelivery;
import com.openrac.hub.system.constants.MirrorConstants;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.ByteBuffer;
import javax.net.ssl.SSLParameters;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;

/**
 * Hands an image to a mirror, over the same protocol a launcher speaks. It only dials the operator's
 * own destinations, never an address from a player's profile.
 */

final class MirrorClient {

    /**
     * Delivers one image and waits for the mirror's acknowledgement.
     * @param delivery The image and its destination.
     * @throws IOException When the mirror is unreachable or refuses it.
     */

    static void deliver(MirrorDelivery delivery) throws IOException {
        try (SSLSocket socket = connect(delivery.target())) {
            DataOutputStream output = new DataOutputStream(socket.getOutputStream());
            DataInputStream input = new DataInputStream(socket.getInputStream());
            HelloPacket hello = new HelloPacket("launcher-1", "Player", CapabilityConstants.CLIENT_KEYS, 0, "", DiscRegion.UNKNOWN, 0);

            hello.writeString("none");
            send(output, hello);
            receive(input, Packets.HELLO);
            receive(input, Packets.UDP);

            AccountPacket image = new AccountPacket(Opcodes.Account.IDENTITY, "home:" + delivery.record());

            image.writeString("");
            send(output, image);

            InputBuffer reply = receive(input, Packets.ACCOUNT);

            // Anything but ok leaves the delivery queued.
            if (reply.readUnsignedByte() != Opcodes.Account.REPLY.ordinal() || !"ok".equals(reply.readString()))
                throw new IOException("Mirror refused revision.");
        }
    }

    /**
     * @param target The mirror's address.
     * @return A connection to a host whose certificate names it.
     * @throws IOException When the mirror is unreachable.
     */

    private static SSLSocket connect(String target) throws IOException {
        SSLSocket socket = (SSLSocket) SSLSocketFactory.getDefault().createSocket();

        try {
            socket.connect(new InetSocketAddress(HomeEndpoint.getHost(target), HomeEndpoint.getPort(target)), MirrorConstants.CONNECT_TIMEOUT_MS);
            socket.setSoTimeout(MirrorConstants.READ_TIMEOUT_MS);
            socket.setEnabledProtocols(new String[] {"TLSv1.3"});
            SSLParameters parameters = socket.getSSLParameters();

            parameters.setEndpointIdentificationAlgorithm("HTTPS");
            socket.setSSLParameters(parameters);
            socket.startHandshake();

            return socket;
        } catch (IOException | RuntimeException exception) {
            socket.close();
            throw exception;
        }
    }

    /**
     * @param output The connection.
     * @param frame The packet.
     * @throws IOException When it cannot be written.
     */

    private static void send(DataOutputStream output, OutputBuffer frame) throws IOException {
        output.writeInt(frame.size());
        frame.writeTo(output);
        output.flush();
    }

    /**
     * @param input The connection.
     * @param expected The packet that must come next.
     * @return Its payload.
     * @throws IOException When something else comes.
     */

    private static InputBuffer receive(DataInputStream input, Packets expected) throws IOException {
        for (int i = 0; i <= MirrorConstants.MAX_NOTICES; i++) {
            int size = input.readInt();

            // The length comes from another machine.
            if (size < 1 || size > MirrorConstants.MAX_FRAME_LENGTH) throw new IOException("Invalid frame.");

            byte[] frame = new byte[size];

            input.readFully(frame);
            InputBuffer payload = new InputBuffer(ByteBuffer.wrap(frame));
            int packet = payload.readUnsignedByte();

            // The answer this step waits for.
            if (packet == expected.ordinal()) return payload;

            // The hub may greet its players with a notice first.
            if (packet != Packets.UI.ordinal()) break;
        }

        throw new IOException("Invalid response.");
    }
}
