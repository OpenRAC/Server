package com.openrac.api.model.message.web;

import com.openrac.api.model.message.MessageResponse;

import java.util.List;

/**
 * The caller's own account.
 * @param account The account.
 * @param name Its current name.
 * @param tag The start of its key, or empty.
 * @param keyBound Whether a launcher key owns it.
 * @param nameReservedUntil When an unbound name is released, or null.
 * @param hasPassword Whether it set a website password.
 * @param needs The steps left to secure it.
 * @param role Its staff role, or "player".
 * @param privacy Its website settings.
 * @param sanctions The sanctions that apply now.
 */

public record WebAccountResponse(long account, String name, String tag, boolean keyBound, String nameReservedUntil, boolean hasPassword,
                                 List<String> needs, String role, WebPrivacyResponse privacy, List<WebSanctionResponse> sanctions) implements MessageResponse {}
