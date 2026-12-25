package com.openrac.api;

import com.openrac.common.utils.auth.ServerKey;
import com.openrac.common.utils.auth.TestKeys;
import com.openrac.hub.directory.Change;
import com.openrac.hub.directory.Directory;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.List;

/**
 * A launcher identity whose signed records are public test vectors. It moves a website name onto its key.
 * @param start The record that publishes the key.
 * @param reservation The record that claims a name nobody registered.
 * @param migration The record that claims the name with the website password.
 * @param device The launcher's signing key.
 */

public record TestIdentity(String start, String reservation, String migration, ServerKey device) {
    private static final String RECORDS = "/public-records.txt";
    private static final int RESERVATION_OFFSET = 1;
    private static final int MIGRATION_OFFSET = 2;

    /**
     * @return The identity that owns Nick.
     */

    public static TestIdentity nick() {
        return load(0, 11);
    }

    /**
     * @return The identity that owns Clank.
     */

    public static TestIdentity clank() {
        return load(10, 13);
    }

    /**
     * @param first The line of its first record.
     * @param seed The byte its device key repeats.
     * @return The identity.
     */

    private static TestIdentity load(int first, int seed) {
        try (InputStream file = TestIdentity.class.getResourceAsStream(RECORDS)) {
            List<String> records = new String(file.readAllBytes(), StandardCharsets.UTF_8).lines().toList();
            String start = records.get(first);
            return new TestIdentity(start, records.get(first + RESERVATION_OFFSET), records.get(first + MIGRATION_OFFSET),
                    TestKeys.fixture(seed, Change.read(start).value()));
        } catch (IOException failure) {
            throw new UncheckedIOException(failure);
        } catch (GeneralSecurityException failure) {
            throw new IllegalStateException(failure);
        }
    }

    /**
     * Publishes the key without claiming the name.
     * @param directory The name directory.
     * @param now The time in seconds.
     */

    public void publish(Directory directory, long now) {
        directory.request("apply:" + start, "", now);
    }

    /**
     * Publishes the key and claims a free name with it.
     * @param directory The name directory.
     * @param now The time in seconds.
     */

    public void reserve(Directory directory, long now) {
        publish(directory, now);
        directory.request("apply:" + reservation, "", now);
    }

    /**
     * Claims the website name with its password.
     * @param directory The name directory.
     * @param password The website password.
     * @param now The time in seconds.
     */

    public void claim(Directory directory, String password, long now) {
        directory.request("apply:" + migration, password, now);
    }

    /**
     * Moves the website name onto the launcher's key.
     * @param directory The name directory.
     * @param password The website password.
     * @param now The time in seconds.
     */

    public void bind(Directory directory, String password, long now) {
        publish(directory, now);
        claim(directory, password, now);
    }

    /**
     * Approves another device, which asks for it first.
     * @param directory The name directory.
     * @param other The new device.
     * @param version The revision this makes.
     * @param now The time in seconds.
     */

    public void link(Directory directory, ServerKey other, long version, long now) {
        String body = other.publicKey() + ":" + now;
        directory.request("pair:" + body + ":" + other.sign(("openrac-pair-v1:" + body).getBytes(StandardCharsets.UTF_8)), "", now);
        change(directory, device, "link", other.publicKey(), version, now);
    }

    /**
     * Removes another device.
     * @param directory The name directory.
     * @param other The device's key.
     * @param version The revision this makes.
     * @param now The time in seconds.
     */

    public void revoke(Directory directory, String other, long version, long now) {
        change(directory, device, "revoke", other, version, now);
    }

    /**
     * Replaces every device with the paper key.
     * @param directory The name directory.
     * @param other The new device's key.
     * @param version The revision this makes.
     * @param now The time in seconds.
     * @throws GeneralSecurityException If the paper key cannot be made.
     */

    public void recover(Directory directory, String other, long version, long now) throws GeneralSecurityException {
        change(directory, TestKeys.fixture(1, getRoot()), "recover", other, version, now);
    }

    /**
     * @param directory The name directory.
     * @param author The key that signs.
     * @param action What it does.
     * @param value The device it names.
     * @param version The revision this makes.
     * @param now The time in seconds.
     */

    private void change(Directory directory, ServerKey author, String action, String value, long version, long now) {
        String body = String.join(":", "openrac-id-v1", getRoot(), Long.toString(version), action, author.publicKey(), value, "0");
        directory.request("apply:" + TestKeys.sign(body, author), "", now);
    }

    /**
     * Founds a clan, once the name is bound.
     * @param directory The name directory.
     * @param name The clan's name and tag, separated by a comma.
     * @param now The time in seconds.
     */

    public void createClan(Directory directory, String name, long now) {
        String command = "openrac-social-v1|" + getRoot() + "|" + device.publicKey() + "|clan|1|" + name;
        directory.request("home:" + command + "|" + device.sign(command.getBytes(StandardCharsets.UTF_8)), "", now);
    }

    /**
     * @return The identity's permanent root key.
     */

    public String getRoot() {
        return Change.read(start).root();
    }
}
