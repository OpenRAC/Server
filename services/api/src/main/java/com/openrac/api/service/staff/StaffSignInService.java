package com.openrac.api.service.staff;

import com.openrac.api.model.auth.SignInCaller;
import com.openrac.api.model.auth.WebSession;
import com.openrac.api.model.message.staff.ChallengeResponse;
import com.openrac.api.model.message.staff.SessionTokenResponse;
import com.openrac.api.model.request.SignInCodeRequest;
import com.openrac.api.model.request.SignInRequest;
import com.openrac.api.net.http.ApiException;
import com.openrac.api.system.constants.AuthConstants;
import com.openrac.api.utils.ExpiringMap;
import com.openrac.api.utils.auth.AuthenticatorCodes;
import com.openrac.api.utils.auth.Passwords;
import com.openrac.api.utils.auth.Secrets;
import com.openrac.api.utils.auth.SeedCipher;
import com.openrac.common.database.Sql;
import com.openrac.common.database.players.PlayerDao;
import com.openrac.common.database.players.PlayerRow;
import com.openrac.common.database.staff.StaffCredentialRow;
import com.openrac.common.database.staff.StaffDao;
import com.openrac.common.database.staff.TwoFactorDao;
import com.openrac.common.database.web.WebSessionDao;
import com.openrac.common.utils.auth.PlayerKeys;
import com.openrac.common.utils.auth.ServerKey;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;

/**
 * Signs operators in. A password, or a website session, only buys a challenge that an authenticator
 * has to answer from the same address. Once a key holds the account, only a launcher sign-in does.
 */

public final class StaffSignInService {
    private final ExpiringMap<Challenge> challenges = new ExpiringMap<>(AuthConstants.MAX_CHALLENGES, AuthConstants.CHALLENGE_LIFETIME);
    private final String placeholderHash = Passwords.hash(Secrets.createToken());
    private final SeedCipher seeds;
    private final AttemptLimiter limiter;
    private final StaffSessionService sessions;
    private final Clock clock;

    /**
     * @param identity The API's own key, which protects the stored seeds.
     * @param limiter Counts wrong passwords and codes.
     * @param sessions Signs the operator in.
     * @param clock Tells the authenticator's time.
     */

    public StaffSignInService(ServerKey identity, AttemptLimiter limiter, StaffSessionService sessions, Clock clock) {
        this.seeds = new SeedCipher(identity);
        this.limiter = limiter;
        this.sessions = sessions;
        this.clock = clock;
    }

    /**
     * Compares the password. Names without a role take as long as operators.
     * @param sql The pool. No connection is held while hashing.
     * @param request The name and password.
     * @param caller Who asks.
     * @return What is left to do in the request's transaction, which issues the challenge.
     */

    public Function<Sql, ChallengeResponse> begin(Sql sql, SignInRequest request, SignInCaller caller) {
        AttemptLimiter.Attempts address = limiter.countAddress(caller.network());
        AttemptLimiter.Attempts account = limiter.countName(request.username());
        StaffCredentialRow operator = findOperator(sql, request.username());
        if (operator != null) caller.identified().accept(operator.account());

        if (!matches(request.password(), operator)) {
            limiter.fail(address, account);
            throw ApiException.unauthorized();
        }
        requireLauncher(operator, false);

        return transaction -> {
            StaffCredentialRow current = findOperator(transaction, request.username());
            // The role or password may have changed while hashing.
            if (current == null || !getFingerprint(current).equals(getFingerprint(operator))) throw ApiException.unauthorized();

            return issueChallenge(current, caller, null);
        };
    }

    /**
     * Takes a website session instead of the password.
     * @param sql The request's transaction.
     * @param session The website session.
     * @param caller Who asks.
     * @return The challenge.
     */

    public ChallengeResponse begin(Sql sql, WebSession session, SignInCaller caller) {
        long account = session.account();
        limiter.countWebsite(account);
        PlayerRow player = new PlayerDao(sql).find(account);
        StaffCredentialRow operator = player == null ? null : findOperator(sql, player.name());
        // Most players hold no role.
        if (operator == null || operator.account() != account) throw ApiException.unauthorized();

        requireLauncher(operator, session.isLauncher());
        return issueChallenge(operator, caller, session.isLauncher() ? session.tokenHash() : null);
    }

    /**
     * Checks the authenticator's code. A challenge is spent even by a wrong one.
     * @param sql The request's transaction, holding the staff lock.
     * @param request The challenge and code.
     * @param caller Who asks.
     * @param enrolling Whether the code proves a new authenticator.
     * @return The session.
     */

    public synchronized SessionTokenResponse finish(Sql sql, SignInCodeRequest request, SignInCaller caller, boolean enrolling) {
        AttemptLimiter.Attempts address = limiter.countAddress(caller.network());
        Challenge challenge = challenges.remove(PlayerKeys.hash(request.challenge()), clock.millis());
        // A stolen challenge is worthless from another address.
        if (challenge == null || !challenge.ip().equals(caller.ip())) {
            limiter.fail(address);
            throw ApiException.unauthorized();
        }
        AttemptLimiter.Attempts account = limiter.countName(challenge.username());
        try {
            StaffCredentialRow operator = findOperator(sql, challenge.username());
            if (operator != null) caller.identified().accept(operator.account());

            // Changing a role or password ends every sign-in under way.
            if (operator == null || !Secrets.isEqual(challenge.fingerprint(), getFingerprint(operator))) throw ApiException.unauthorized();
            // So does ending the website session it came from.
            if (challenge.isLauncher() && new WebSessionDao(sql).find(challenge.website(), clock.millis()) == null) throw ApiException.unauthorized();

            SessionTokenResponse session = checkCode(sql, operator, challenge, request.code(), enrolling);
            limiter.forgive(account);
            return session;
        } catch (ApiException failure) {
            limiter.fail(address, account);
            throw failure;
        }
    }

    /**
     * @param sql The request's transaction or the pool.
     * @param name An account's name.
     * @return Its credentials, or null when it holds no role that counts.
     */

    private StaffCredentialRow findOperator(Sql sql, String name) {
        return new StaffDao(sql).findCredentials(name, clock.millis());
    }

    /**
     * @param password What was typed.
     * @param operator The operator of that name, or null.
     * @return Whether it is the operator's password.
     */

    private boolean matches(String password, StaffCredentialRow operator) {
        // Bcrypt would ignore the rest of a longer one.
        if (password.isEmpty() || password.getBytes(StandardCharsets.UTF_8).length > AuthConstants.MAX_PASSWORD_BYTES) return false;

        boolean known = operator != null && operator.passwordHash() != null;
        // An unknown name must cost the same comparison.
        boolean matched = Passwords.matches(password, known ? operator.passwordHash() : placeholderHash);
        if (!known || matched) return known && matched;

        // A website password does not retire the one from before.
        String older = operator.olderPasswordHash();
        return older != null && !older.equals(operator.passwordHash()) && Passwords.matches(password, older);
    }

    /**
     * @param operator An operator who proved the first factor.
     * @param launcher Whether the launcher's key signed for it.
     */

    private static void requireLauncher(StaffCredentialRow operator, boolean launcher) {
        // A stolen password must not open a key's account.
        if (operator.playerKey() != null && !launcher) throw new ApiException(409, "LAUNCHER_REQUIRED", "Sign in on the website with your launcher.");
    }

    /**
     * @param operator An operator who proved the first factor.
     * @param caller Who asks.
     * @param website The hashed token of the launcher's website session, or null after a password.
     * @return The challenge, with a new authenticator's seed when there is none yet.
     */

    private ChallengeResponse issueChallenge(StaffCredentialRow operator, SignInCaller caller, String website) {
        String token = Secrets.createToken();
        byte[] seed = operator.sealedSeed() == null ? Secrets.createBytes(AuthConstants.SEED_BYTES) : null;
        challenges.put(PlayerKeys.hash(token), new Challenge(operator.name(), getFingerprint(operator), caller.ip(), website, seed), clock.millis());
        if (seed == null) return new ChallengeResponse("totp_required", token, null);

        return new ChallengeResponse("totp_setup_required", token, AuthenticatorCodes.createSetupUri(operator.name(), seed));
    }

    /**
     * @param sql The request's transaction.
     * @param operator The operator, read under the lock.
     * @param challenge The challenge it answers.
     * @param code The code it sent.
     * @param enrolling Whether the code proves a new authenticator.
     * @return The session.
     */

    private SessionTokenResponse checkCode(Sql sql, StaffCredentialRow operator, Challenge challenge, String code, boolean enrolling) {
        boolean enrolled = operator.sealedSeed() != null;
        // Nobody can replace a working authenticator by enrolling again.
        if (enrolling == enrolled || enrolling == (challenge.seed() == null)) throw ApiException.unauthorized();
        if (enrolling) return enroll(sql, operator, challenge, code);

        if (code.matches(AuthConstants.RECOVERY_CODE_PATTERN)) spendRecoveryCode(sql, operator.account(), code);
        else {
            byte[] seed = seeds.open(operator.account(), operator.sealedSeed());
            new TwoFactorDao(sql).updateStep(operator.account(), findStep(seed, code, operator.lastStep()));
        }
        return sessions.start(sql, operator.account(), challenge.isLauncher(), List.of());
    }

    /**
     * @param sql The request's transaction.
     * @param operator An operator without an authenticator.
     * @param challenge The challenge, which offered the seed.
     * @param code A code made from it.
     * @return The session, with the recovery codes that are shown only now.
     */

    private SessionTokenResponse enroll(Sql sql, StaffCredentialRow operator, Challenge challenge, String code) {
        byte[] seed = challenge.seed();
        TwoFactorDao factors = new TwoFactorDao(sql);
        factors.insert(operator.account(), seeds.seal(operator.account(), seed), findStep(seed, code, operator.lastStep()));
        List<String> recoveryCodes = new ArrayList<>();
        for (int i = 0; i < AuthConstants.RECOVERY_CODES; i++) {
            String recoveryCode = Secrets.toBase32(Secrets.createBytes(AuthConstants.RECOVERY_CODE_BYTES));
            factors.insertRecoveryCode(operator.account(), PlayerKeys.hash(recoveryCode));
            recoveryCodes.add(recoveryCode);
        }
        return sessions.start(sql, operator.account(), challenge.isLauncher(), recoveryCodes);
    }

    /**
     * @param seed An authenticator's seed.
     * @param code The code that was sent.
     * @param lastStep The step of the last accepted code. No code works twice.
     * @return The step it belongs to.
     */

    private long findStep(byte[] seed, String code, long lastStep) {
        long step = AuthenticatorCodes.findStep(seed, code, clock.millis(), lastStep);
        if (step < 0) throw ApiException.unauthorized();

        return step;
    }

    /**
     * @param sql The request's transaction.
     * @param account The operator.
     * @param code The recovery code that was sent.
     */

    private void spendRecoveryCode(Sql sql, long account, String code) {
        TwoFactorDao factors = new TwoFactorDao(sql);
        String hash = PlayerKeys.hash(code);
        boolean known = false;
        // Comparing all of them hides which one was close.
        for (String stored : factors.findRecoveryCodes(account)) known |= Secrets.isEqual(stored, hash);

        if (!known) throw ApiException.unauthorized();

        factors.deleteRecoveryCode(account, hash);
    }

    /**
     * @param operator An operator's credentials.
     * @return A digest that changes with the account, its role, its passwords and its key.
     */

    private static String getFingerprint(StaffCredentialRow operator) {
        return PlayerKeys.hash(String.join(":", Long.toString(operator.account()), Long.toString(operator.granted()),
                String.valueOf(operator.passwordHash()), String.valueOf(operator.olderPasswordHash()), String.valueOf(operator.playerKey())));
    }

    /**
     * A first factor waiting for the second. It never leaves this process.
     * @param username The operator's name.
     * @param fingerprint Its credentials when the first factor passed.
     * @param ip Where the sign-in began.
     * @param website The hashed token of the launcher's website session, or null after a password.
     * @param seed The new authenticator's seed, or null when one is enrolled.
     */

    private record Challenge(String username, String fingerprint, String ip, String website, byte[] seed) {
        /**
         * @return Whether the launcher's key signed for it.
         */

        boolean isLauncher() {
            return website != null;
        }
    }
}
