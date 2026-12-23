package com.openrac.api.net.http;

/**
 * One HTTP request as the transport received it, before any decoding.
 * @param method The verb.
 * @param uri The request target, query included.
 * @param ip The verified peer address.
 * @param authorization The only Authorization header, else empty.
 * @param administrative Whether the administrative header came along.
 * @param origin The only Origin header, else empty.
 * @param content The body, else empty.
 */

public record HttpCall(String method, String uri, String ip, String authorization, boolean administrative, String origin, String content) {}
