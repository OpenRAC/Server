package com.openrac.api.model.message.history;

import com.openrac.api.model.message.Unwrapped;

/**
 * One fair play flag.
 * @param event What happened.
 * @param source Which check raised it.
 * @param verdict What staff decided, or PENDING or OBSERVED.
 * @param weight How much the reporter's word counted.
 */

public record FlagResponse(@Unwrapped EventResponse event, String source, String verdict, double weight) {}
