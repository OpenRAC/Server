package com.openrac.api.utils.auth;

import com.openrac.api.system.constants.AuthConstants;

import java.net.URLEncoder;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.Locale;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * The six digits an authenticator app shows, as RFC 6238 defines them.
 */

public final class AuthenticatorCodes {
    private static final String ALGORITHM = "HmacSHA1"; // The only one every app supports.

    private AuthenticatorCodes() {}

    /**
     * @param seed An authenticator's seed.
     * @param step The half minute since 1970.
     * @return The code it shows then.
     */

    public static String create(byte[] seed, long step) {
        try {
            Mac hmac = Mac.getInstance(ALGORITHM);
            hmac.init(new SecretKeySpec(seed, ALGORITHM));
            byte[] digest = hmac.doFinal(ByteBuffer.allocate(Long.BYTES).putLong(step).array());
            // The last four bits pick where the number starts.
            int offset = digest[digest.length - 1] & 0xF;
            return String.format(Locale.ROOT, "%06d", (ByteBuffer.wrap(digest).getInt(offset) & Integer.MAX_VALUE) % AuthConstants.CODE_RANGE);
        } catch (GeneralSecurityException failure) {
            throw new IllegalStateException(failure);
        }
    }

    /**
     * @param seed An authenticator's seed.
     * @param code What the operator typed.
     * @param now The current time in milliseconds.
     * @param lastStep The last step this operator used, which never works again.
     * @return The step the code belongs to, or -1 for a wrong or used code.
     */

    public static long findStep(byte[] seed, String code, long now, long lastStep) {
        long current = now / AuthConstants.CODE_STEP;
        long accepted = -1;
        // Every step is compared, so timing tells nothing.
        for (long step = current - AuthConstants.CODE_DRIFT; step <= current + AuthConstants.CODE_DRIFT; step++)
            if (Secrets.isEqual(code, create(seed, step)) && step > lastStep) accepted = step;

        return accepted;
    }

    /**
     * @param name The operator's name, shown in the app.
     * @param seed The new authenticator's seed.
     * @return What the app reads from a QR code.
     */

    public static String createSetupUri(String name, byte[] seed) {
        String label = URLEncoder.encode(name, StandardCharsets.UTF_8).replace("+", "%20");
        return "otpauth://totp/OpenRAC:" + label + "?secret=" + Secrets.toBase32(seed) + "&issuer=OpenRAC&digits=6&period=30";
    }
}
