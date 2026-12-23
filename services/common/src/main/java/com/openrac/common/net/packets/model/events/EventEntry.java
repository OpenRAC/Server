package com.openrac.common.net.packets.model.events;

/**
 * An event as the hub numbers it, across reports and server reconnects.
 * @param sequence Its number in this hub lifetime.
 * @param server The registration that reported it, zero for the hub itself.
 * @param event What happened.
 */

public record EventEntry(long sequence, int server, ServerEvent event) {}
