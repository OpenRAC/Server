package com.openrac.common.net.packets.model.players;

import java.util.List;

/**
 * Public directory projection for separate processes without PostgreSQL.
 * @param boot The hub lifetime it was made in.
 * @param players Every account.
 * @param log The signed name log.
 */

public record PlayerDirectory(String boot, List<DirectoryPlayer> players, List<String> log) {}
