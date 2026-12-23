package com.openrac.api.net.http;

import io.netty.handler.codec.http.HttpMethod;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.openrac.api.model.message.SuccessResponse;

import java.nio.charset.StandardCharsets;
import java.util.List;

/**
 * Decoding requests as strangers send them.
 */

@DisplayName("Request decoding")
class ApiRequestTests {
    private static final RouteTable routes = new RouteTable();
    private static final String LOGIN = "/v1/auth/login";
    private static final String DUPLICATE_FIELDS = "{\"a\":1,\"a\":2}";
    private static final String REASON = "{\"reason\":\"spam\"}";

    @BeforeAll
    static void addRoutes() {
        RouteHandler handler = context -> new SuccessResponse();
        routes.add(Route.of(HttpMethod.POST, LOGIN, Access.STAFF_GUEST, "AUTH_LOGIN").handle(handler));
        routes.add(Route.of(HttpMethod.GET, "/v1/web/names/{name:name}", Access.WEBSITE_VISITOR, "NAME").handle(handler));
        routes.add(Route.staff(HttpMethod.POST, "/v1/reports", "REPORTS").handle(handler));
    }

    @Test
    @DisplayName("A field given twice is refused")
    void testDuplicateFields() {
        ApiException refusal = Assertions.assertThrows(ApiException.class, () -> decode("POST", LOGIN, DUPLICATE_FIELDS));
        Assertions.assertEquals(422, refusal.status);
    }

    @Test
    @DisplayName("Escaped names are decoded once, and filters and bodies are read apart")
    void testDecoding() {
        Assertions.assertEquals("Nick Name", decode("GET", "/v1/web/names/Nick%20Name", "").getParameter("name"));
        Assertions.assertEquals("Nick+%20", decode("GET", "/v1/web/names/Nick+%2520", "").getParameter("name"));
        ApiRequest report = decode("POST", "/v1/reports?reveal=true", REASON);
        Assertions.assertTrue(report.getFilters().isRevealing());
        Assertions.assertEquals("spam", report.getBody().getText("reason", 16));
    }

    @Test
    @DisplayName("No damaged request gets past an ordinary refusal")
    void testDamagedRequests() {
        for (String sample : List.of(LOGIN + "\n" + DUPLICATE_FIELDS, LOGIN + "\n" + REASON, "/v1/web/names/Nick%20Name\n",
                "/v1/reports?reveal=true\n" + REASON)) {
            byte[] bytes = sample.getBytes(StandardCharsets.UTF_8);

            for (int i = 0; i < bytes.length; i++) {
                decodeAnything(new String(bytes, 0, i, StandardCharsets.UTF_8));
                byte original = bytes[i];
                for (int value = 0; value < 128; value++) {
                    bytes[i] = (byte) value;
                    decodeAnything(new String(bytes, StandardCharsets.UTF_8));
                }
                bytes[i] = original;
            }
        }
    }

    /**
     * Decodes a request that may be refused, but must not break the decoder.
     * @param request The target, a line feed and the body.
     */

    private static void decodeAnything(String request) {
        String[] parts = request.split("\n", 2);
        String body = parts.length == 2 ? parts[1] : "";

        try {
            decode(body.isEmpty() ? "GET" : "POST", parts[0], body);
        } catch (ApiException refused) {
            Assertions.assertTrue(refused.status >= 400 && refused.status < 500, request);
        }
    }

    /**
     * @param method The verb.
     * @param uri The request target.
     * @param body The body, empty for none.
     * @return The decoded request.
     */

    private static ApiRequest decode(String method, String uri, String body) {
        return new ApiRequest(new HttpCall(method, uri, "192.0.2.1", "", true, "", body), routes);
    }
}
