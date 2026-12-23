package com.openrac.api.net.http;

import io.netty.handler.codec.http.QueryStringDecoder;
import io.netty.util.NetUtil;

import com.openrac.api.system.constants.HttpConstants;
import com.openrac.common.utils.IpPrefix;

/**
 * A decoded request: its route, path parameters, filters and body. Decoding is strict and bounded,
 * and nothing changes afterwards.
 */

public final class ApiRequest {
    private final HttpCall call;
    private final RouteMatch match;
    private final QueryFilters filters;
    private final RequestBody body;
    private final String network;
    private final String path;

    /**
     * @param call The request as received.
     * @param routes What it may be for.
     */

    ApiRequest(HttpCall call, RouteTable routes) {
        this.call = call;
        network = getNetwork(call.ip());
        try {
            QueryStringDecoder uri = new QueryStringDecoder(call.uri());
            path = uri.rawPath();
            // A fragment never reaches a server, so this is no browser's link.
            if (call.uri().contains("#")) throw ApiException.missing();

            match = routes.resolve(call.method(), path);
            filters = new QueryFilters(uri.parameters());
            body = new RequestBody(BodyParser.parse(call.content(), match.route().getStructures()));
        } catch (IllegalArgumentException | IllegalStateException malformed) {
            throw ApiException.malformed();
        }
    }

    /**
     * @param ip A peer address.
     * @return The network it is throttled as. The audit keeps the full address.
     */

    private static String getNetwork(String ip) {
        byte[] bytes = NetUtil.createByteArrayFromIpAddressString(ip);
        // Embedded channels have no numeric address.
        if (bytes == null) return ip;

        return IpPrefix.network(bytes, bytes.length == 4 ? HttpConstants.IPV4_NETWORK_BITS : HttpConstants.IPV6_NETWORK_BITS);
    }

    /**
     * @return Whether the administrative header came along.
     */

    boolean isAdministrative() {
        return call.administrative();
    }

    /**
     * @return Whether a body came along.
     */

    boolean hasContent() {
        return !call.content().isEmpty();
    }

    /**
     * @return The route it resolved to.
     */

    public Route getRoute() {
        return match.route();
    }

    /**
     * @return The path without its query, still escaped.
     */

    public String getPath() {
        return path;
    }

    /**
     * @param name A parameter of the route's path.
     * @return Its decoded value.
     */

    public String getParameter(String name) {
        return match.parameters().get(name);
    }

    /**
     * @param name A parameter holding an id.
     * @return Its value.
     */

    public long getId(String name) {
        return RequestBody.parseId(getParameter(name));
    }

    /**
     * @return The first path parameter, which names what a change is about.
     */

    String getTarget() {
        return match.getTarget();
    }

    /**
     * @return Its query filters.
     */

    public QueryFilters getFilters() {
        return filters;
    }

    /**
     * @return Its body, without fields when none was sent.
     */

    public RequestBody getBody() {
        return body;
    }

    /**
     * @return The caller's full address.
     */

    public String getIp() {
        return call.ip();
    }

    /**
     * @return The network the caller is throttled as: one IPv4 address or one IPv6 /64.
     */

    public String getNetwork() {
        return network;
    }

    /**
     * @return The only Authorization header, else empty.
     */

    public String getAuthorization() {
        return call.authorization();
    }

    /**
     * @return The only Origin header, else empty.
     */

    public String getOrigin() {
        return call.origin();
    }
}
