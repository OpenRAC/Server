package com.openrac.api.net.netty;

import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import io.netty.channel.Channel;
import io.netty.channel.ChannelFutureListener;
import io.netty.channel.ChannelHandlerContext;
import io.netty.handler.codec.http.DefaultFullHttpResponse;
import io.netty.handler.codec.http.HttpHeaderNames;
import io.netty.handler.codec.http.HttpHeaders;
import io.netty.handler.codec.http.HttpRequest;
import io.netty.handler.codec.http.HttpResponse;
import io.netty.handler.codec.http.HttpResponseStatus;
import io.netty.handler.codec.http.HttpUtil;
import io.netty.handler.codec.http.HttpVersion;

import com.openrac.api.net.http.ApiResponse;
import com.openrac.api.net.http.HttpCall;
import com.openrac.api.system.constants.HttpConstants;
import com.openrac.api.utils.AddressUtils;
import com.openrac.common.utils.Utils;

import java.nio.charset.StandardCharsets;
import java.util.List;

/**
 * Translates between Netty's messages and the router's.
 */

public final class HttpMessages {
    private static final String CONTENT_POLICY = "default-src 'none'; frame-ancestors 'none'; base-uri 'none'; form-action 'none'";
    private static final String FEATURE_POLICY = "camera=(), microphone=(), geolocation=()";

    private HttpMessages() {}

    /**
     * @param channel The connection.
     * @param request The request's head.
     * @param content Its decoded body.
     * @return The request, for the router.
     */

    public static HttpCall toCall(Channel channel, HttpRequest request, String content) {
        HttpHeaders headers = request.headers();
        String ip = AddressUtils.resolveClient(Utils.getAddress(channel.remoteAddress()), headers.getAll(HttpConstants.FORWARDED_HEADER));
        boolean administrative = headers.getAll(HttpConstants.ADMIN_HEADER).equals(List.of(HttpConstants.ADMIN_HEADER_VALUE));
        return new HttpCall(request.method().name(), request.uri(), ip, getSingle(headers, HttpHeaderNames.AUTHORIZATION), administrative,
                getSingle(headers, HttpHeaderNames.ORIGIN), content);
    }

    /**
     * @param headers The request's headers.
     * @param name A header that must not repeat.
     * @return Its value, empty when absent or repeated.
     */

    private static String getSingle(HttpHeaders headers, CharSequence name) {
        List<String> values = headers.getAll(name);
        // Two credentials would leave it open which one counts.
        return values.size() == 1 ? values.getFirst() : "";
    }

    /**
     * Applies the same policy to answers, errors and the event stream.
     * @param headers The response's headers.
     */

    public static void protect(HttpHeaders headers) {
        headers.set("Content-Security-Policy", CONTENT_POLICY).set("X-Frame-Options", "DENY").set("Referrer-Policy", "no-referrer")
                .set("Cross-Origin-Resource-Policy", "same-origin").set("Permissions-Policy", FEATURE_POLICY)
                .set("X-Content-Type-Options", "nosniff").set(HttpHeaderNames.CACHE_CONTROL, "no-store");
    }

    /**
     * Completes one exchange and closes the connection.
     * @param context The connection.
     * @param answer The encoded answer.
     */

    public static void send(ChannelHandlerContext context, ApiResponse answer) {
        ByteBuf body = Unpooled.wrappedBuffer(answer.body().getBytes(StandardCharsets.UTF_8));
        HttpResponse response = new DefaultFullHttpResponse(HttpVersion.HTTP_1_1, HttpResponseStatus.valueOf(answer.status()), body);
        protect(response.headers());
        response.headers().set(HttpHeaderNames.CONTENT_TYPE, answer.type()).set(HttpHeaderNames.CONNECTION, "close");
        HttpUtil.setContentLength(response, body.readableBytes());
        context.writeAndFlush(response).addListener(ChannelFutureListener.CLOSE);
    }
}
