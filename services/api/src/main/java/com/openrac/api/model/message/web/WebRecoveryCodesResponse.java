package com.openrac.api.model.message.web;

import com.openrac.api.model.message.MessageResponse;

import java.util.List;

/**
 * A fresh set of recovery codes, shown once.
 * @param recoveryCodes The codes.
 */

public record WebRecoveryCodesResponse(List<String> recoveryCodes) implements MessageResponse {}
