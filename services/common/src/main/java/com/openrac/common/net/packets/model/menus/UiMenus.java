package com.openrac.common.net.packets.model.menus;

import java.util.List;

/**
 * Every menu one server publishes. It is bound to the registration channel rather than the reported
 * server name.
 * @param items The menus.
 * @param truncated Whether the server has more than it may publish.
 */

public record UiMenus(List<UiMenu> items, boolean truncated) {}
