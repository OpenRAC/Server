package com.openrac.server.moderation;

import com.openrac.hub.accounts.identity.Change;
import com.openrac.hub.moderation.banlist.BanList;
import com.openrac.identity.PlayerKeys;
import com.openrac.identity.ServerKey;
import com.openrac.net.NetworkConstants;
import com.openrac.net.packets.DiscRegion;
import com.openrac.net.packets.Opcodes;
import com.openrac.net.packets.Packets;
import com.openrac.net.packets.model.InputBuffer;
import com.openrac.net.packets.model.OutputBuffer;
import com.openrac.net.packets.out.HelloPacket;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.spec.PKCS8EncodedKeySpec;
import java.security.spec.X509EncodedKeySpec;
import java.util.HexFormat;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;

/** Offline list publisher and signed name removal client. The private key stays in the operator's directory. */

public final class Publish {
    private Publish() {}

    static ServerKey create(Path folder) throws Exception {
        Files.createDirectory(folder, PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rwx------")));
        KeyPair pair = KeyPairGenerator.getInstance("Ed25519").generateKeyPair();
        Files.write(folder.resolve("issuer.pk8"), pair.getPrivate().getEncoded(), StandardOpenOption.CREATE_NEW);
        Files.write(folder.resolve("issuer.pub"), pair.getPublic().getEncoded(), StandardOpenOption.CREATE_NEW);
        return new ServerKey.Jdk(pair);
    }

    static ServerKey load(Path folder) throws Exception {
        KeyFactory factory = KeyFactory.getInstance("Ed25519");
        java.security.PublicKey pub = factory.generatePublic(new X509EncodedKeySpec(Files.readAllBytes(folder.resolve("issuer.pub"))));
        java.security.PrivateKey secret = factory.generatePrivate(new PKCS8EncodedKeySpec(Files.readAllBytes(folder.resolve("issuer.pk8"))));
        return new ServerKey.Jdk(new KeyPair(pub, secret));
    }

    static String remove(ServerKey signer, String root, long next, String reason) {
        if (!PlayerKeys.valid(root) || next < 1 || !reason.matches("[ -~]{1,128}") || reason.isBlank()) throw new IllegalArgumentException("Invalid removal");
        String value = HexFormat.of().formatHex(reason.getBytes(StandardCharsets.US_ASCII));
        String body = "openrac-id-v1:" + root + ":" + next + ":remove:" + signer.publicKey() + ":" + value + ":0";
        return Change.read(body + ":" + signer.sign(body.getBytes(StandardCharsets.US_ASCII))).signed();
    }

    static String release(ServerKey signer, String draft) {
        BanList list = ModerationStore.json.fromJson(draft, BanList.class);
        String document = list.sign(signer);
        BanList.verify(document, list.issuer(), signer.publicKey());
        return document;
    }

    private static void send(DataOutputStream out, OutputBuffer frame) throws IOException {
        out.writeInt(frame.size());
        out.write(frame.toByteArray());
        out.flush();
    }

    private static byte[] receive(DataInputStream in) throws IOException {
        int length = in.readInt();
        if (length < 1 || length > 8192) throw new IOException("Invalid hub response");
        byte[] frame = new byte[length];
        in.readFully(frame);
        return frame;
    }

    /** Use the launcher's ACCOUNT identity exchange over TLS with hostname verification. */

    private static void apply(String host, int port, String signed, long version) throws IOException {
        try (SSLSocket socket = (SSLSocket)SSLSocketFactory.getDefault().createSocket()) {
            socket.connect(new InetSocketAddress(host, port), 5000);
            socket.setSoTimeout(5000);
            javax.net.ssl.SSLParameters parameters = socket.getSSLParameters();
            parameters.setEndpointIdentificationAlgorithm("HTTPS");
            parameters.setProtocols(new String[]{"TLSv1.3"});
            socket.setSSLParameters(parameters);
            socket.startHandshake();
            DataInputStream in = new DataInputStream(socket.getInputStream());
            DataOutputStream out = new DataOutputStream(socket.getOutputStream());
            HelloPacket hello = new HelloPacket("launcher-1", "Player", NetworkConstants.CLIENT_KEYS, 0, "", DiscRegion.UNKNOWN, 0);
            hello.writeString("none");
            send(out, hello);
            byte[] greeting = receive(in), offer = receive(in);
            if (greeting.length != 5 || greeting[0] != 0 || offer.length < 14 || offer[0] != 6 || (offer[13] & 192) != 192)
                throw new IOException("This endpoint is not a key hub");
            OutputBuffer request = new OutputBuffer();
            request.writeUnsignedByte(Packets.ACCOUNT.ordinal());
            request.writeUnsignedByte(Opcodes.Account.IDENTITY.ordinal());
            request.writeString("apply:" + signed);
            request.writeString("");
            send(out, request);
            byte[] reply = receive(in);
            if (reply.length >= 2 && reply[0] == 10 && reply[1] == 3) reply = receive(in);
            InputBuffer answer = new InputBuffer(reply);
            if (answer.readUnsignedByte() != Packets.ACCOUNT.ordinal() || answer.readUnsignedByte() != Opcodes.Account.REPLY.ordinal()
                    || !answer.readStrictString(8188).startsWith("ok:" + version + "::") || answer.size() != 0)
                throw new IOException("Hub did not confirm the removal");
        }
    }

    /**
     * Creates an issuer, signs a release or submits a public removal.
     * @param args Command, private directory and operation arguments.
     * @throws Exception If the key, draft, signature or server reply fails validation.
     */

    public static void main(String[] args) throws Exception {
        if (args.length < 2) throw new IllegalArgumentException("Use key, sign or remove followed by the key directory");
        Path folder = Path.of(args[1]);
        if (args[0].equals("key") && args.length == 2) System.out.println(create(folder).publicKey());
        else if (args[0].equals("sign") && args.length == 4) {
            String document = release(load(folder), Files.readString(Path.of(args[2])));
            Files.writeString(Path.of(args[3]), document, StandardOpenOption.CREATE_NEW);
        } else if (args[0].equals("remove") && args.length == 7) {
            long next = Long.parseLong(args[5]);
            String signed = remove(load(folder), args[4], next, args[6]);
            apply(args[2], Integer.parseInt(args[3]), signed, next);
            System.out.println(signed);
        } else throw new IllegalArgumentException("Check the publishing arguments");
    }
}
