package com.openrac.api.model.message.history;

import com.openrac.common.net.packets.values.Receipt;

/**
 * How often one signature arrived.
 * @param source SERVER or PLAYER.
 * @param status What the hub made of it.
 * @param issuer The server that signed it.
 * @param signature The signature.
 * @param count How many times.
 * @param firstAt The first time.
 * @param lastAt The last time.
 */

public record ReceiptResponse(String source, Receipt status, String issuer, String signature, long count, String firstAt, String lastAt) {}
