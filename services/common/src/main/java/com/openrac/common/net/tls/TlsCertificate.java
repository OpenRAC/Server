package com.openrac.common.net.tls;

import org.bouncycastle.asn1.x500.X500Name;
import org.bouncycastle.asn1.x509.BasicConstraints;
import org.bouncycastle.asn1.x509.Extension;
import org.bouncycastle.asn1.x509.GeneralName;
import org.bouncycastle.asn1.x509.GeneralNames;
import org.bouncycastle.asn1.x509.KeyUsage;
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder;
import org.bouncycastle.operator.OperatorCreationException;
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder;

import com.openrac.common.system.constants.TlsConstants;

import java.io.IOException;
import java.io.InputStream;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.security.GeneralSecurityException;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.SecureRandom;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.security.spec.ECGenParameterSpec;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Date;
import java.util.List;

/**
 * The PEM files used by Netty. Private deployments keep their first certificate across restarts.
 * @param chain The certificate chain, leaf first.
 * @param key Its unencrypted PKCS#8 key.
 */

record TlsCertificate(Path chain, Path key) {
    /**
     * @param directory The service's own data directory.
     * @param certificatePath The operator's certificate, empty for a private server.
     * @param keyPath The matching key.
     * @return The pair to serve.
     */

    static TlsCertificate load(Path directory, String certificatePath, String keyPath) throws IOException, GeneralSecurityException, OperatorCreationException {
        // Missing operator files must never trigger a new identity.
        if (certificatePath.isBlank() != keyPath.isBlank()) throw new IOException("Set TLS_CERT and TLS_KEY together.");

        // Managed certificates are never written by the service.
        if (!certificatePath.isBlank()) return new TlsCertificate(Path.of(certificatePath), Path.of(keyPath));

        TlsCertificate files = new TlsCertificate(directory.resolve("public/cert.pem"), directory.resolve("key.pem"));

        // A partial pair needs attention from the operator.
        if (Files.notExists(files.chain) && Files.notExists(files.key)) files.generate();

        return files;
    }

    /**
     * Creates an end-entity certificate for a private server without a DNS name. It names the loopback
     * addresses, so a client on the same host can verify them, and any TLS_NAMES the operator lists.
     */

    private void generate() throws IOException, GeneralSecurityException, OperatorCreationException {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("EC");

        generator.initialize(new ECGenParameterSpec(TlsConstants.CURVE));

        KeyPair pair = generator.generateKeyPair();
        byte[] certificate = sign(pair);

        Files.createDirectories(chain.getParent());
        ServerIdentity.writeSecret(key, encode("PRIVATE KEY", pair.getPrivate().getEncoded()));
        Files.write(chain, encode("CERTIFICATE", certificate), StandardOpenOption.CREATE_NEW);
    }

    /**
     * @param pair The key the certificate is for, which also signs it.
     * @return The DER certificate.
     */

    private static byte[] sign(KeyPair pair) throws IOException, OperatorCreationException {
        X500Name name = new X500Name("CN=OpenRAC");
        BigInteger serial = new BigInteger(TlsConstants.SERIAL_BITS, new SecureRandom()).setBit(TlsConstants.SERIAL_BITS - 1);
        Instant now = Instant.now();
        // A client's clock may run behind this one.
        Date start = Date.from(now.minus(1, ChronoUnit.DAYS));
        Date end = Date.from(now.plus(TlsConstants.CERTIFICATE_DAYS, ChronoUnit.DAYS));
        JcaX509v3CertificateBuilder builder = new JcaX509v3CertificateBuilder(name, serial, start, end, name, pair.getPublic());

        builder.addExtension(Extension.basicConstraints, true, new BasicConstraints(false));
        builder.addExtension(Extension.keyUsage, true, new KeyUsage(KeyUsage.digitalSignature));
        builder.addExtension(Extension.subjectAlternativeName, false, new GeneralNames(getAlternativeNames()));

        return builder.build(new JcaContentSignerBuilder("SHA256withECDSA").build(pair.getPrivate())).getEncoded();
    }

    /**
     * @param label The PEM type.
     * @param der The encoded object.
     * @return Its PEM bytes.
     */

    private static byte[] encode(String label, byte[] der) {
        String body = Base64.getMimeEncoder(64, new byte[] { '\n' }).encodeToString(der);

        return ("-----BEGIN " + label + "-----\n" + body + "\n-----END " + label + "-----\n").getBytes(StandardCharsets.US_ASCII);
    }

    /**
     * @param path A PEM certificate or chain.
     * @return The leaf certificate.
     */

    static X509Certificate getLeaf(Path path) throws IOException, GeneralSecurityException {
        try (InputStream input = Files.newInputStream(path)) {
            return (X509Certificate) CertificateFactory.getInstance("X.509").generateCertificate(input);
        }
    }

    /**
     * @return Loopback names plus the comma-separated DNS names or numeric addresses in TLS_NAMES.
     */

    private static GeneralName[] getAlternativeNames() {
        List<GeneralName> names = new ArrayList<>(List.of(new GeneralName(GeneralName.dNSName, "localhost"),
                new GeneralName(GeneralName.iPAddress, "127.0.0.1"), new GeneralName(GeneralName.iPAddress, "::1")));

        for (String entry : TlsConstants.NAMES.split(",")) {
            String name = entry.strip();

            // An empty setting still splits into one entry.
            if (name.isEmpty()) continue;

            // Clients look an address up among the addresses only.
            boolean numeric = name.matches("[0-9.]+") || name.contains(":");

            names.add(new GeneralName(numeric ? GeneralName.iPAddress : GeneralName.dNSName, name));
        }

        return names.toArray(new GeneralName[0]);
    }
}
