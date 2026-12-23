package com.openrac.common.database.results;

import com.openrac.common.net.packets.values.Receipt;

/**
 * How often one signature arrived from one kind of sender.
 * @param source SERVER or PLAYER.
 * @param status What the hub made of it.
 * @param issuer The server that signed it.
 * @param signature The signature.
 * @param first When it first arrived, in milliseconds since 1970.
 * @param last When it last arrived.
 * @param count How many times.
 */

public record ResultReceiptRow(String source, Receipt status, String issuer, String signature, long first, long last, long count) {}
