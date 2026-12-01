package com.healthcheckassistant.v2.scheduling.oracle;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Stage 07B W3 test tool: a plain HTTP/1.1 client over a real TCP socket to {@code 127.0.0.1:<port>} (no proxy, no
 * cookie store, no redirects). Every header is set explicitly by the test, so what reaches the server is exactly what the
 * test sends. Never prints credentials, the Authorization header, cookies or tokens.
 */
final class PlanStoreHttpClient {
    static final String CSRF_PATH = "/api/v2/plan-store/csrf";
    static final String CSRF_COOKIE = "HC_V2_PLANSTORE_CSRF";
    static final String CSRF_HEADER = "X-HC-V2-CSRF";

    /** A response as received: status, all headers, raw body and its JSON (null if not JSON). */
    record Reply(int status, Map<String, List<String>> headers, String raw, JsonNode json) {
        String header(String name) { return headers.getOrDefault(name.toLowerCase(), List.of()).stream().findFirst().orElse(null); }
        List<String> all(String name) { return headers.getOrDefault(name.toLowerCase(), List.of()); }
        String code() { return json == null || json.get("code") == null ? null : json.get("code").asText(); }
    }

    /** The token pair from {@code GET /api/v2/plan-store/csrf}: the raw Set-Cookie line, the cookie value and the token. */
    record Csrf(String setCookie, String cookie, String token, String headerName) {}

    private final HttpClient http = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1)
            .proxy(HttpClient.Builder.NO_PROXY).followRedirects(HttpClient.Redirect.NEVER)
            .connectTimeout(Duration.ofSeconds(5)).build();
    private final ObjectMapper json = new ObjectMapper();
    private final String base;

    PlanStoreHttpClient(int port) { this.base = "http://" + PlanStoreHttpServer.LOOPBACK + ":" + port; }

    static String basic(String user, String password) {
        return "Basic " + Base64.getEncoder().encodeToString((user + ":" + password).getBytes(StandardCharsets.UTF_8));
    }

    /** Sends one request. {@code headers} may be empty; {@code body} null sends no body (Content-Length: 0 for POST). */
    Reply send(String method, String path, Map<String, String> headers, String body) {
        var builder = HttpRequest.newBuilder(URI.create(base + path)).timeout(Duration.ofSeconds(60));
        headers.forEach(builder::header);
        var publisher = body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body);
        builder.method(method, publisher);
        try {
            var response = http.send(builder.build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            JsonNode node = null;
            if (response.body() != null && !response.body().isBlank()) {
                try { node = json.readTree(response.body()); } catch (IOException notJson) { node = null; }
            }
            return new Reply(response.statusCode(), response.headers().map(), response.body(), node);
        } catch (IOException e) {
            throw new IllegalStateException("HTTP " + method + " " + path + " failed: " + e.getClass().getSimpleName(), e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    Reply get(String path, String user, String password) {
        return send("GET", path, user == null ? Map.of() : Map.of("Authorization", basic(user, password)), null);
    }

    /** Fetches a CSRF token pair as {@code user}; fails unless the server answers 200 with a Set-Cookie line. */
    Csrf csrf(String user, String password) {
        var reply = get(CSRF_PATH, user, password);
        if (reply.status() != 200) throw new IllegalStateException("CSRF token endpoint answered " + reply.status());
        var line = reply.all("set-cookie").stream().filter(c -> c.startsWith(CSRF_COOKIE + "=")).findFirst()
                .orElseThrow(() -> new IllegalStateException("no " + CSRF_COOKIE + " cookie"));
        var value = line.substring(CSRF_COOKIE.length() + 1).split(";", 2)[0];
        return new Csrf(line, value, reply.json().get("token").asText(), reply.json().get("headerName").asText());
    }

    /** Headers of a command: any argument may be null to leave that header out. */
    static Map<String, String> command(String user, String password, Csrf cookieFrom, Csrf headerFrom, String key, Object stateRev) {
        var headers = new LinkedHashMap<String, String>();
        if (user != null) headers.put("Authorization", basic(user, password));
        if (cookieFrom != null) headers.put("Cookie", CSRF_COOKIE + "=" + cookieFrom.cookie());
        if (headerFrom != null) headers.put(CSRF_HEADER, headerFrom.token());
        if (key != null) headers.put("Idempotency-Key", key);
        if (stateRev != null) headers.put("X-HC-State-Rev", stateRev.toString());
        return headers;
    }

    static String commandPath(String session, String task, String action) {
        return "/api/v2/sessions/" + session + "/tasks/" + task + "/" + action;
    }
}
