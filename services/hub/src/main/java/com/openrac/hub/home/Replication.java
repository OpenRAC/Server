package com.openrac.hub.home;

import com.google.gson.Gson;
import com.google.gson.JsonParseException;

import com.openrac.hub.accounts.identity.Profile;
import com.openrac.identity.PlayerKeys;
import com.openrac.identity.ServerKey;
import com.openrac.net.packets.DiscRegion;
import com.openrac.net.packets.Opcodes;
import com.openrac.net.packets.Packets;
import com.openrac.net.packets.model.InputBuffer;
import com.openrac.net.packets.model.OutputBuffer;
import com.openrac.net.packets.out.AccountPacket;
import com.openrac.net.packets.out.HelloPacket;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.Set;
import javax.net.ssl.SSLParameters;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;

/**
 * One ordering key per namespace. A mirror never votes, promotes itself or
 * processes a recovery. Removed homes get the same revision as their replacements
 * but a signed tombstone addressed specifically to the old endpoint.
 */
final class Replication {
    private static final Gson json = new Gson();

    /** A signed home revision addressed to one mirror. */

    record Image(String target, String root, long revision, long identity, String profile, String blob,
                 String backup, String candidate, long ready, long blocked, long recovered,
                 String decision, boolean removed) {}

    /** An outstanding delivery retained until the destination acknowledges it. */

    record Delivery(String root, long revision, String target, String record) {}

    static Delivery export(ServerKey key, Profile account, ProfileStore.State state, String endpoint) {
        boolean removed = account.deleted() || !state.homes.contains(endpoint);
        Image image = new Image(endpoint, account.root(), state.revision, account.version(),
                removed ? "" : state.profile, removed ? "" : state.blob.signed(), removed ? "" : state.recovery.backup,
                removed ? "" : account.waitState().candidate(), removed ? 0 : account.waitState().ready(),
                removed ? 0 : account.waitState().blocked(), removed ? 0 : account.recovered(), state.decision, removed);
        String body = "openrac-mirror-v1|" + key.publicKey() + "|" + json.toJson(image);
        return new Delivery(account.root(), state.revision, endpoint,
                body + "|" + key.sign(body.getBytes(StandardCharsets.UTF_8)));
    }

    static Image read(String signed) {
        try {
            int begin = signed.indexOf('|', 18);
            Image image = json.fromJson(signed.substring(begin + 1, signed.lastIndexOf('|')), Image.class);
            ProfileStore.require(image != null && image.root != null && PlayerKeys.valid(image.root) && image.revision > 0, "invalid");
            return image;
        } catch (JsonParseException | IndexOutOfBoundsException e) {
            throw new IllegalArgumentException("invalid");
        }
    }

    static void receive(String record, Set<String> authorities, String address, Map<String, String> mirrors, HomeStorage storage) {
        receive(record, authorities, address, mirrors, storage, ignored -> {});
    }

    static String receive(String record, Set<String> authorities, String address, Map<String, String> mirrors, HomeStorage storage,
                        java.util.function.Consumer<String> admit) {
        String[] fields = record.split("\\|", 3);
        ProfileStore.require(fields.length == 3 && fields[0].equals("openrac-mirror-v1") && authorities.contains(fields[1]), "owner");
        int end = record.lastIndexOf('|');
        ProfileStore.require(PlayerKeys.verify(fields[1], record.substring(0, end), record.substring(end + 1)), "owner");
        Image next = read(record);
        ProfileStore.require(!address.isEmpty() && address.equals(next.target), "owner");
        HomeQuota.profile(next.profile, next.blob, next.backup);
        admit.accept(next.root);
        String slot = fields[1] + "/" + next.root;
        String previous = mirrors.get(slot);
            // Lost acknowledgement.
        if (record.equals(previous)) return next.root;
        if (previous != null) {
            Image old = read(previous);
            ProfileStore.require(next.revision > old.revision && next.identity >= old.identity, "stale");
        }
        storage.save(Map.of(slot, record));
        mirrors.put(slot, record);
        return next.root;
    }

    /** Only operator-allowlisted TLS destinations. Never dial an arbitrary profile field. */
    static void deliver(Delivery job) throws IOException {
        int split = job.target.lastIndexOf(':');
        String host = job.target.substring(0, split);
        int port = Integer.parseInt(job.target.substring(split + 1));
        try (SSLSocket socket = (SSLSocket) SSLSocketFactory.getDefault().createSocket()) {
            socket.connect(new InetSocketAddress(host, port), 3000);
            socket.setSoTimeout(5000);
            socket.setEnabledProtocols(new String[]{"TLSv1.3"});
            SSLParameters parameters = socket.getSSLParameters();
            parameters.setEndpointIdentificationAlgorithm("HTTPS");
            socket.setSSLParameters(parameters);
            socket.startHandshake();
            DataOutputStream out = new DataOutputStream(socket.getOutputStream());
            DataInputStream in = new DataInputStream(socket.getInputStream());
            HelloPacket hello = new HelloPacket("launcher-1", "Player", 8, 0, "", DiscRegion.UNKNOWN, 0);
            hello.writeString("none");
            send(out, hello);
            receive(in, Packets.HELLO);
            receive(in, Packets.UDP);
            AccountPacket copy = new AccountPacket(Opcodes.Account.IDENTITY, "home:" + job.record);
            copy.writeString("");
            send(out, copy);
            InputBuffer reply = receive(in, Packets.ACCOUNT);
            if (reply.readUnsignedByte() != Opcodes.Account.REPLY.ordinal() || !"ok".equals(reply.readString()))
                throw new IOException("Mirror refused revision.");
        }
    }

    private static void send(DataOutputStream out, OutputBuffer frame) throws IOException {
        out.writeInt(frame.size());
        frame.writeTo(out);
        out.flush();
    }

    private static InputBuffer receive(DataInputStream in, Packets expected) throws IOException {
        for (int count = 0; count < 2; count++) {
            int size = in.readInt();
            if (size < 1 || size > 32768) throw new IOException("Invalid frame.");
            byte[] frame = new byte[size];
            in.readFully(frame);
            InputBuffer input = new InputBuffer(ByteBuffer.wrap(frame));
            int packet = input.readUnsignedByte();
            if (packet == expected.ordinal()) return input;
            if (packet != Packets.UI.ordinal()) break;
        }
        throw new IOException("Invalid response.");
    }
}
