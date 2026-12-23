package com.openrac.common.net.tls;

import io.netty.channel.Channel;
import io.netty.channel.ChannelHandler;
import io.netty.channel.ChannelInitializer;
import io.netty.handler.ssl.OpenSsl;
import io.netty.handler.ssl.OpenSslSessionContext;
import io.netty.handler.ssl.SslContext;
import io.netty.handler.ssl.SslContextBuilder;
import io.netty.handler.ssl.SslProvider;
import io.netty.handler.ssl.util.FingerprintTrustManagerFactory;
import io.netty.util.AttributeKey;
import org.bouncycastle.operator.OperatorCreationException;

import com.openrac.common.system.constants.TlsConstants;
import com.openrac.common.utils.HashUtils;
import com.openrac.common.utils.logger.Log;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.cert.X509Certificate;
import java.util.concurrent.Semaphore;

/**
 * Shares one TLS session cache and one signing identity across a service's listeners.
 */

public final class ServerTls {
    public static final AttributeKey<Integer> handshakeMillis = AttributeKey.valueOf(ServerTls.class, "handshakeMillis");

    private static final AttributeKey<ServerIdentity> signingKey = AttributeKey.valueOf(ServerTls.class, "identity");
    private static final Semaphore handshakes = new Semaphore(TlsConstants.MAX_HANDSHAKES);

    private final ServerIdentity identity;
    private final SslContext context;
    private final X509Certificate certificate;

    /**
     * @param directory The service's own directory.
     * @param files Its TLS certificate and key.
     */

    private ServerTls(Path directory, TlsCertificate files) throws GeneralSecurityException, IOException {
        identity = ServerIdentity.load(directory);
        certificate = TlsCertificate.getLeaf(files.chain());
        certificate.checkValidity();
        context = SslContextBuilder.forServer(files.chain().toFile(), files.key().toFile())
                .sslProvider(getProvider()).protocols(TlsConstants.PROTOCOL).build();

        // Let the native engine manage its own session ticket keys.
        if (context.sessionContext() instanceof OpenSslSessionContext nativeSessions) nativeSessions.setTicketKeys();

        Log.notice(directory + " uses " + TlsConstants.PROTOCOL + " (" + getProvider() + "), certificate SHA-256 " + getFingerprint(certificate) + ".");
        Log.notice(directory + " TLS public key SHA-256 " + HashUtils.toHex(certificate.getPublicKey().getEncoded()) + ".");
        Log.notice(directory + " Ed25519 public key SHA-256 " + identity.getFingerprint() + ".");

        // Operators need to know when old clients can expose passwords.
        if (TlsConstants.ALLOW_PLAIN) Log.warning("ALLOW_PLAIN is enabled. Legacy connections have no encryption.");
    }

    /**
     * @param service The directory name for this service under TLS_DIRECTORY.
     * @return The loaded service, ready before any listener binds.
     */

    public static ServerTls load(String service) {
        return load(Path.of(TlsConstants.DIRECTORY).resolve(service));
    }

    /**
     * @param directory The service's own data directory.
     * @return The loaded TLS configuration.
     */

    public static ServerTls load(Path directory) {
        try {
            Files.createDirectories(directory);

            return new ServerTls(directory, TlsCertificate.load(directory, TlsConstants.CERTIFICATE, TlsConstants.CERTIFICATE_KEY));
        } catch (GeneralSecurityException | IOException | OperatorCreationException exception) {
            throw new IllegalStateException("Cannot load TLS or signing keys in " + directory, exception);
        }
    }

    /**
     * Configures the outbound registration link before it can send a region key or player token.
     * @param localHub The in-process hub, or null for an external hub.
     * @return A TLS client authenticating either a pinned leaf or a public hostname.
     */

    public static SslContext hubClient(ServerTls localHub) {
        SslContextBuilder client = SslContextBuilder.forClient().sslProvider(getProvider()).protocols(TlsConstants.PROTOCOL);

        try {
            // A public hub must pass both chain and hostname verification.
            if (localHub == null && TlsConstants.HUB_CERTIFICATE.isBlank()) return client.endpointIdentificationAlgorithm("HTTPS").build();

            // A local or explicitly pinned hub may have no DNS name.
            X509Certificate leaf = localHub == null ? TlsCertificate.getLeaf(Path.of(TlsConstants.HUB_CERTIFICATE)) : localHub.certificate;

            leaf.checkValidity();

            return client.endpointIdentificationAlgorithm(null)
                    .trustManager(FingerprintTrustManagerFactory.builder("SHA-256").fingerprints(getFingerprint(leaf)).build()).build();
        } catch (GeneralSecurityException | IOException exception) {
            throw new IllegalStateException("Cannot set up TLS to the hub.", exception);
        }
    }

    /**
     * Delays a framed refusal until the listener has selected plain traffic or completed TLS.
     * @param channel The connection to turn away.
     * @param reply Sends the refusal and closes.
     */

    public static void refuseWhenReady(Channel channel, Runnable reply) {
        TlsDetector detector = channel.pipeline().get(TlsDetector.class);

        // Without a detector the transport is already decided.
        if (detector == null) reply.run();
        else detector.setRefusal(reply);
    }

    /**
     * Keeps admission and address limits active while waiting for a ClientHello.
     * @param application The normal packet or HTTP pipeline.
     * @param http Whether to refuse legacy traffic with an HTTP response.
     * @return A shared initializer for the listener.
     */

    public ChannelHandler secure(ChannelHandler application, boolean http) {
        return secure(application, http, TlsConstants.ALLOW_PLAIN);
    }

    /**
     * @param application Protocol after negotiation.
     * @param http Whether a refusal needs HTTP framing.
     * @param allowPlain False for listeners carrying administrative credentials.
     * @return A transport enforcing the listener's TLS policy.
     */

    public ChannelHandler secure(ChannelHandler application, boolean http, boolean allowPlain) {
        return new ChannelInitializer<Channel>() {
            /**
             * @param channel The accepted connection.
             */

            @Override
            protected void initChannel(Channel channel) {
                channel.attr(signingKey).set(identity);
                channel.pipeline().addLast(new TlsDetector(context, handshakes, allowPlain, http), application);
            }
        };
    }

    /**
     * @param certificate The leaf exchanged during the handshake.
     * @return Its SHA-256 pin.
     */

    private static String getFingerprint(X509Certificate certificate) throws GeneralSecurityException {
        return HashUtils.toHex(certificate.getEncoded());
    }

    /**
     * @return The fastest available engine that supports the required version.
     */

    private static SslProvider getProvider() {
        // Some platforms cannot load Netty's native library.
        return OpenSsl.isAvailable() && SslProvider.isTlsv13Supported(SslProvider.OPENSSL) ? SslProvider.OPENSSL : SslProvider.JDK;
    }

    /**
     * @param channel A player connection on this listener.
     * @return The identity for future login challenges and server list entries.
     */

    public static ServerIdentity getIdentity(Channel channel) {
        return channel.attr(signingKey).get();
    }

    /**
     * @return The service's persistent identity, available before the listener binds.
     */

    public ServerIdentity getIdentity() {
        return identity;
    }

    /**
     * @return The shared context for this service's connections.
     */

    SslContext getContext() {
        return context;
    }
}
