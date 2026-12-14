package com.talentforge.api.it;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.MissingNode;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.CookieManager;
import java.net.CookiePolicy;
import java.net.HttpCookie;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Optional;

/**
 * One browser: its own cookie jar (session + XSRF-TOKEN), talking to the API
 * over real HTTP. Safe to use from several threads at once (same session).
 */
final class ApiClient {

    static final ObjectMapper JSON = new ObjectMapper();
    static final String SESSION_COOKIE = "TF_SESSION";

    record Response(int status, JsonNode body) {

        String code() {
            return body.path("code").asText(null);
        }
    }

    private final String base;
    private final CookieManager cookies = new CookieManager(null, CookiePolicy.ACCEPT_ALL);
    private final HttpClient http;
    private volatile String csrfToken;

    ApiClient(int port) {
        this.base = "http://localhost:" + port;
        this.http = HttpClient.newBuilder().cookieHandler(cookies).connectTimeout(Duration.ofSeconds(5)).build();
    }

    /** Signs in and fetches the CSRF token issued for the new session. */
    ApiClient signIn(String email, String password) {
        Response login = login(email, password);
        if (login.status() != 200) {
            throw new IllegalStateException("sign-in failed for " + email + ": " + login);
        }
        return this;
    }

    Response login(String email, String password) {
        Response response = post("/v1/auth/login", JSON.createObjectNode().put("email", email).put("password", password));
        // The API clears the CSRF cookie at sign-in; fetch the new token.
        refreshCsrf();
        return response;
    }

    String refreshCsrf() {
        Response response = send(HttpRequest.newBuilder(uri("/v1/auth/csrf")).GET(), null);
        csrfToken = response.body().path("token").asText();
        return csrfToken;
    }

    String csrfToken() {
        return csrfToken == null ? refreshCsrf() : csrfToken;
    }

    Optional<String> sessionId() {
        return cookies.getCookieStore().getCookies().stream()
                .filter(c -> c.getName().equals(SESSION_COOKIE))
                .map(HttpCookie::getValue)
                .findFirst();
    }

    Response get(String path) {
        return send(HttpRequest.newBuilder(uri(path)).GET(), null);
    }

    Response post(String path, Object body) {
        return post(path, body, csrfToken());
    }

    /** A write that sends the given CSRF header value, or none when {@code null}. */
    Response post(String path, Object body, String csrfHeader) {
        HttpRequest.Builder request = HttpRequest.newBuilder(uri(path))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(write(body)));
        return send(request, csrfHeader);
    }

    private Response send(HttpRequest.Builder request, String csrfHeader) {
        request.timeout(Duration.ofSeconds(30)).header("Accept", "application/json");
        if (csrfHeader != null) {
            request.header("X-XSRF-TOKEN", csrfHeader);
        }
        try {
            HttpResponse<String> response = http.send(request.build(), HttpResponse.BodyHandlers.ofString());
            return new Response(response.statusCode(), read(response.body()));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    /** A request that carries only the given raw cookie header and no cookie jar. */
    static Response getWithCookie(int port, String path, String cookieHeader) {
        HttpRequest request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                .header("Accept", "application/json").header("Cookie", cookieHeader).GET().build();
        try {
            HttpResponse<String> response = HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.ofString());
            return new Response(response.statusCode(), read(response.body()));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    private URI uri(String path) {
        return URI.create(base + path);
    }

    private static String write(Object body) {
        try {
            return JSON.writeValueAsString(body);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static JsonNode read(String text) {
        if (text == null || text.isBlank()) {
            return MissingNode.getInstance();
        }
        try {
            return JSON.readTree(text);
        } catch (IOException e) {
            return JSON.getNodeFactory().textNode(text);
        }
    }
}
