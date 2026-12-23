package com.openrac.api.service.web;

import com.openrac.api.model.message.web.WebAccountResponse;
import com.openrac.api.model.message.web.WebPrivacyResponse;
import com.openrac.api.model.request.web.WebPrivacyRequest;
import com.openrac.common.database.web.WebPlayerDao;
import com.openrac.common.database.web.WebPlayerRow;
import com.openrac.common.system.constants.AccountConstants;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/**
 * Reads the signed-in account and changes its website settings.
 */

public final class WebAccountService {
    private static final String BIND_KEY = "bind_key";
    private static final String SET_PASSWORD = "set_password";
    private final WebSanctionService sanctions;

    /**
     * @param sanctions Reads the sanctions in force.
     */

    public WebAccountService(WebSanctionService sanctions) {
        this.sanctions = sanctions;
    }

    /**
     * @param viewer The signed-in player.
     * @return Its account and settings.
     */

    public WebAccountResponse getAccount(WebViewer viewer) {
        WebPlayerRow own = viewer.getOwn();
        return new WebAccountResponse(own.accountId(), own.name(), own.getTag(), own.isBound(), getReservationEnd(viewer), own.hasPassword(),
                getNeeds(own), own.role(), WebPrivacyResponse.of(own.privacy()), sanctions.getActiveSanctions(viewer));
    }

    /**
     * Changes some website settings.
     * @param viewer The signed-in player.
     * @param request The settings to replace.
     * @return The account with its new settings.
     */

    public WebAccountResponse changePrivacy(WebViewer viewer, WebPrivacyRequest request) {
        WebPlayerRow own = viewer.getOwn();
        new WebPlayerDao(viewer.getSql()).savePrivacy(own.accountId(), request.applyTo(own.privacy()));
        viewer.forgetPlayer(own.accountId());

        return getAccount(viewer);
    }

    /**
     * @param viewer The signed-in player.
     * @return When its name is released, or null once a key or password account holds it.
     */

    private String getReservationEnd(WebViewer viewer) {
        WebPlayerRow own = viewer.getOwn();

        // Only a website account without a key loses its name.
        if (own.isBound() || !own.hasPassword()) return null;

        Instant start = new WebPlayerDao(viewer.getSql()).findReservationStart(own.accountId());

        // A game password also holds the name for good.
        return start == null ? null : start.plus(AccountConstants.NAME_RESERVATION).toString();
    }

    /**
     * @param own The signed-in player.
     * @return The steps left to secure the account, in either order.
     */

    private static List<String> getNeeds(WebPlayerRow own) {
        List<String> needs = new ArrayList<>();

        // A key proves ownership in the game.
        if (!own.isBound()) needs.add(BIND_KEY);

        // A password signs in without the launcher.
        if (!own.hasPassword()) needs.add(SET_PASSWORD);

        return needs;
    }
}
