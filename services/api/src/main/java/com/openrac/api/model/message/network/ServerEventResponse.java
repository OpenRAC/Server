package com.openrac.api.model.message.network;

import com.openrac.api.model.message.history.EventResponse;

/**
 * Tells every open event stream what happened on a server.
 * @param server The server's registration.
 * @param event What happened.
 */

public record ServerEventResponse(int server, EventResponse event) {}
