package com.openrac.api.model.message.web;

import com.openrac.api.model.message.MessageResponse;

import java.util.List;

/**
 * Everything the website keeps about the caller, without any secret.
 * @param me The account.
 * @param stats Its totals on every board.
 * @param membership Its clan.
 * @param friends Its friends and requests.
 * @param blocks The players it blocked.
 * @param matches Every game it played.
 * @param devices Its approved launchers.
 * @param sessions Its signed-in browsers.
 * @param sanctions Every ban and mute.
 */

public record WebExportResponse(WebAccountResponse me, WebStatsResponse stats, WebMembershipResponse membership, List<WebFriendResponse> friends,
                                List<WebPlayerResponse> blocks, List<WebMatchResponse> matches, List<WebDeviceResponse> devices,
                                List<WebSessionInfoResponse> sessions, List<WebSanctionResponse> sanctions) implements MessageResponse {}
