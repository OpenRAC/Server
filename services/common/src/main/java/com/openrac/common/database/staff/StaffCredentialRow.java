package com.openrac.common.database.staff;

/**
 * What an operator signs in with. It never leaves the service.
 * @param account The account.
 * @param name Its name.
 * @param passwordHash The hash checked first: the website's, the game's, or the one from the host.
 * @param granted When the role was last granted, in milliseconds since 1970.
 * @param sealedSeed The encrypted authenticator seed, null before enrollment.
 * @param lastStep The last accepted authenticator step.
 * @param olderPasswordHash The hash that worked before the website had one, or null.
 * @param playerKey The account's public key, or null.
 */

public record StaffCredentialRow(long account, String name, String passwordHash, long granted, String sealedSeed, long lastStep,
                                 String olderPasswordHash, String playerKey) {}
