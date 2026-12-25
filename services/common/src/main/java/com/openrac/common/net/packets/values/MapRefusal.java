package com.openrac.common.net.packets.values;

/**
 * Why a server gives no map file, as a MAPS REFUSED says it.
 */

public enum MapRefusal {
    NONE, // Never sent.
    TICKET, // The ticket belongs to no player who is here.
    NO_SUCH_MAP, // The server does not offer that file.
    BUSY, // Too many downloads run already.
    TOO_FAST // This player has downloaded too much lately.
}
