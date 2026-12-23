package com.openrac.common.net.packets.model.menus;

/**
 * The API asking for one server's menus. A stale registration number cannot select another hub
 * lifetime.
 * @param boot The hub lifetime the number belongs to.
 * @param server The server's number in the hub's list.
 */

public record UiMenuRequest(String boot, int server) {}
