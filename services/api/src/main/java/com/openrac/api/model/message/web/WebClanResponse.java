package com.openrac.api.model.message.web;

import com.openrac.api.model.message.MessageResponse;

import java.util.List;

/**
 * A clan and the members the reader may see.
 * @param id The clan.
 * @param tag Its tag, or "#" and its id when the tag is empty or shared.
 * @param name Its name.
 * @param members The visible members.
 */

public record WebClanResponse(long id, String tag, String name, List<WebPlayerResponse> members) implements MessageResponse {}
