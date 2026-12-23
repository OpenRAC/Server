package com.openrac.api.service.web;

import com.openrac.api.model.auth.WebSession;

/**
 * Recent proof that the player at the browser owns the account.
 * @param session The session that asked.
 * @param passwordHash The password in force at the time, or null.
 * @param launcher Whether a fresh launcher sign-in stood in for the password.
 */

public record WebConfirmation(WebSession session, String passwordHash, boolean launcher) {}
