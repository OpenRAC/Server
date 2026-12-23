package com.openrac.common.net.packets.values;

/**
 * Delivery outcomes for an exact signed result.
 */

public enum Receipt {
    STORED, DUPLICATE, REJECTED, CONFLICT, DELETED, UNTRUSTED
}
