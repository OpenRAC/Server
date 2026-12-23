package com.openrac.api.model.message.staff;

import com.openrac.api.model.message.MessageResponse;

/**
 * The first step of a staff sign-in: a code from an authenticator must follow.
 * @param status totp_required, or totp_setup_required for a first sign-in.
 * @param challenge Proves the password was right, for a few minutes and one attempt.
 * @param provisioningUri What a new authenticator scans, absent once one is enrolled.
 */

public record ChallengeResponse(String status, String challenge, String provisioningUri) implements MessageResponse {}
