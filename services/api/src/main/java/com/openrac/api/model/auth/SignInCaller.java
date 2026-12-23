package com.openrac.api.model.auth;

import java.util.function.LongConsumer;

/**
 * Who is trying to sign in.
 * @param ip The address the request came from. A sign-in must finish where it began.
 * @param network What attempts are counted by. One household holds a whole IPv6 network.
 * @param identified Told which account the attempt is about, also when it fails.
 */

public record SignInCaller(String ip, String network, LongConsumer identified) {}
