package com.openrac.api.service.web;

import com.openrac.api.net.http.ApiException;
import com.openrac.common.database.Sql;
import com.openrac.common.database.web.WebPlayerDao;
import com.openrac.common.database.web.WebPlayerRow;
import com.openrac.common.model.web.Visibility;
import com.openrac.common.net.packets.model.web.WebClan;
import com.openrac.common.net.packets.model.web.WebOperation;
import com.openrac.common.net.packets.model.web.WebReply;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Who reads a page, and what that person may see. It lives for one request and reads each player,
 * the clans and the reader's friendships at most once.
 */

public final class WebViewer {
    private static final String FRIEND = "accepted";
    private final Sql sql;
    private final WebHubService hub;
    private final WebGameService games;
    private final WebPlayerDao players;
    private final long accountId;
    private final Map<Long, WebPlayerRow> loaded = new HashMap<>();
    private WebReply home; // Null until friendships are needed.
    private List<WebClan> clans; // Null until clans are needed.
    private WebGameSource gameSource; // Null until scores are needed.

    /**
     * @param sql The request's transaction.
     * @param hub Reads friendships and clans.
     * @param games Opens the game history.
     * @param accountId The signed-in account, or 0 for a visitor.
     */

    WebViewer(Sql sql, WebHubService hub, WebGameService games, long accountId) {
        this.sql = sql;
        this.hub = hub;
        this.games = games;
        this.accountId = accountId;
        players = new WebPlayerDao(sql);
    }

    /**
     * Reads several players at once.
     * @param accountIds The accounts, at least one.
     */

    void loadPlayers(List<Long> accountIds) {
        for (WebPlayerRow player : players.findByIds(accountIds)) loaded.put(player.accountId(), player);
    }

    /**
     * Forgets a player whose settings just changed.
     * @param account The account.
     */

    void forgetPlayer(long account) {
        loaded.remove(account);
    }

    /**
     * Finds a player by its current name. A similar spelling is never offered instead.
     * @param name The name, in any case.
     * @return The player.
     */

    WebPlayerRow requirePlayer(String name) {
        WebPlayerRow player = players.findByName(name);

        // Names are public, so an unknown one may say so.
        if (player == null) throw ApiException.missing();

        loaded.put(player.accountId(), player);
        return player;
    }

    /**
     * @param player Any player.
     * @param visibility Who the player lets see something.
     * @return Whether that includes the reader.
     */

    private boolean canSee(WebPlayerRow player, Visibility visibility) {
        // Everyone sees their own page in full.
        if (player.accountId() == accountId) return true;

        return switch (visibility) {
            case PUBLIC -> true;
            case FRIENDS -> isFriend(player);
            case PRIVATE -> false;
        };
    }

    /**
     * @param player Any player.
     * @return Whether the reader may see its profile.
     */

    boolean canSeeProfile(WebPlayerRow player) {
        return canSee(player, player.privacy().profile());
    }

    /**
     * @param player Any player.
     * @return Whether the reader may see its last visit.
     */

    boolean canSeeLastSeen(WebPlayerRow player) {
        return canSee(player, player.privacy().lastSeen());
    }

    /**
     * @param player Any player.
     * @return Whether the reader may see its match history.
     */

    boolean canSeeMatches(WebPlayerRow player) {
        return canSee(player, player.privacy().matches());
    }

    /**
     * @param player Any other player.
     * @return Whether both accepted the friendship. A pending request grants nothing.
     */

    private boolean isFriend(WebPlayerRow player) {
        return !isVisitor() && FRIEND.equals(getHome().friends().get(player.accountId()));
    }

    /**
     * @return Whether nobody is signed in.
     */

    private boolean isVisitor() {
        return accountId == 0;
    }

    /**
     * @return The request's transaction.
     */

    Sql getSql() {
        return sql;
    }

    /**
     * @return The signed-in account, or 0 for a visitor.
     */

    long getAccountId() {
        return accountId;
    }

    /**
     * @return The signed-in player.
     */

    WebPlayerRow getOwn() {
        WebPlayerRow own = getPlayer(accountId);

        // The account may be deleted while its session lingers.
        if (own == null) throw ApiException.unauthorized();

        return own;
    }

    /**
     * @param account An account, or 0 for a guest.
     * @return The player, or null for a guest or a deleted account.
     */

    WebPlayerRow getPlayer(long account) {
        // Guests have no web identity.
        if (account <= 0) return null;

        WebPlayerRow player = loaded.get(account);

        // Pages often name the same player twice.
        if (player != null) return player;

        player = players.findById(account);

        // A deleted account may still be named in an old game.
        if (player != null) loaded.put(account, player);

        return player;
    }

    /**
     * @param account An account.
     * @return The player when this request already read it, else null.
     */

    WebPlayerRow getLoadedPlayer(long account) {
        return loaded.get(account);
    }

    /**
     * @return Every player who appears on the boards.
     */

    List<WebPlayerRow> getRankedPlayers() {
        return players.findRanked();
    }

    /**
     * @return The reader's friends, blocks, devices and clan.
     */

    WebReply getHome() {
        // Private home records exist only after key binding.
        if (home == null) home = getOwn().isBound() ? hub.call(WebOperation.HOME, accountId, 0, "", "") : new WebReply("ok", accountId);

        return home;
    }

    /**
     * @return Every clan of the hub.
     */

    List<WebClan> getClans() {
        // One listing serves the whole page.
        if (clans == null) clans = hub.call(WebOperation.CLANS, 0, 0, "", "").clans();

        return clans;
    }

    /**
     * @return The game history. Call it only after the privacy checks, since it reads every result.
     */

    WebGameSource getGames() {
        // One history serves the whole page.
        if (gameSource == null) gameSource = games.open(sql);

        return gameSource;
    }
}
