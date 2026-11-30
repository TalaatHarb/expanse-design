package net.talaatharb.expanse.connector;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Consumer;
import java.util.stream.Collectors;
import lombok.extern.slf4j.Slf4j;

/**
 * Obtains access tokens from an OpenID Connect provider (for example Keycloak) and caches them in memory until
 * shortly before they expire, refreshing with the refresh token when one was issued. Endpoints come from the
 * issuer's discovery document. Two grants are supported:
 * <ul>
 *   <li>{@link Grant#CLIENT_CREDENTIALS} for unattended clients such as the MCP bridge (confidential client);</li>
 *   <li>{@link Grant#AUTHORIZATION_CODE} for people: the system browser opens the provider's login page and the
 *       code returns to a one-shot listener on {@code 127.0.0.1} (RFC 8252), protected by PKCE S256 and a state
 *       check.</li>
 * </ul>
 * Tokens are never written to disk.
 */
@Slf4j
public final class OAuth2AccessTokens implements AccessTokenProvider {
    public enum Grant { CLIENT_CREDENTIALS, AUTHORIZATION_CODE }

    /**
     * @param redirectPort loopback port for the login callback; 0 picks a free port (the provider must allow any
     *                     port for {@code http://127.0.0.1}, as Keycloak does for a port-less redirect URI)
     */
    public record Settings(Grant grant, String issuerUri, String clientId, String clientSecret, String scope,
                           int redirectPort, Duration loginTimeout) {
        public Settings {
            Objects.requireNonNull(grant, "grant");
            issuerUri = strip(issuerUri).replaceAll("/+$", "");
            clientId = strip(clientId);
            clientSecret = strip(clientSecret);
            scope = strip(scope).isEmpty() ? "openid" : strip(scope);
            loginTimeout = loginTimeout == null ? Duration.ofMinutes(5) : loginTimeout;
            if (issuerUri.isEmpty()) {
                throw new IllegalArgumentException("Set expanse.auth.issuer-uri (EXPANSE_AUTH_ISSUER_URI) to the "
                        + "identity provider's issuer URL");
            }
            requireSecureUrl("The issuer URL", issuerUri);
            if (clientId.isEmpty()) {
                throw new IllegalArgumentException("Set expanse.auth.client-id (EXPANSE_AUTH_CLIENT_ID)");
            }
            if (grant == Grant.CLIENT_CREDENTIALS && clientSecret.isEmpty()) {
                throw new IllegalArgumentException("Client credentials need expanse.auth.client-secret "
                        + "(EXPANSE_AUTH_CLIENT_SECRET)");
            }
            if (redirectPort < 0 || redirectPort > 65535) {
                throw new IllegalArgumentException("expanse.auth.redirect-port must be 0-65535");
            }
        }

        private static String strip(String value) {
            return value == null ? "" : value.strip();
        }
    }

    private static final Duration EXPIRY_MARGIN = Duration.ofSeconds(30);
    private final Settings settings;
    private final HttpClient http;
    private final ObjectMapper mapper;
    private final Consumer<URI> browser;
    private final Clock clock;
    private final SecureRandom random = new SecureRandom();
    private String tokenEndpoint;
    private String authorizationEndpoint;
    private String accessToken;
    private String refreshToken;
    private Instant expiresAt = Instant.MIN;

    public OAuth2AccessTokens(Settings settings, ObjectMapper mapper, Consumer<URI> browser) {
        this(settings, HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5))
                .followRedirects(HttpClient.Redirect.NEVER).build(), mapper, browser, Clock.systemUTC());
    }

    OAuth2AccessTokens(Settings settings, HttpClient http, ObjectMapper mapper, Consumer<URI> browser, Clock clock) {
        this.settings = settings;
        this.http = http;
        this.mapper = mapper;
        this.browser = browser;
        this.clock = clock;
    }

    @Override
    public synchronized String accessToken() {
        if (accessToken != null && clock.instant().isBefore(expiresAt.minus(EXPIRY_MARGIN))) {
            return accessToken;
        }
        discover();
        if (refreshToken != null) {
            try {
                return store(post(form("grant_type", "refresh_token", "refresh_token", refreshToken)));
            } catch (OAuth2Exception expired) {
                LOG.info("Refreshing the access token failed ({}); authenticating again", expired.getMessage());
                refreshToken = null;
            }
        }
        return store(switch (settings.grant()) {
            case CLIENT_CREDENTIALS -> post(form("grant_type", "client_credentials", "scope", settings.scope()));
            case AUTHORIZATION_CODE -> login();
        });
    }

    @Override
    public synchronized void clear() {
        accessToken = null;
        refreshToken = null;
        expiresAt = Instant.MIN;
    }

    private void discover() {
        if (tokenEndpoint != null) {
            return;
        }
        JsonNode document = getJson(URI.create(settings.issuerUri() + "/.well-known/openid-configuration"));
        String issuer = document.path("issuer").asText("").replaceAll("/+$", "");
        if (!issuer.equals(settings.issuerUri())) {
            throw new OAuth2Exception("The discovery document names issuer '" + issuer + "', expected '"
                    + settings.issuerUri() + "'");
        }
        String token = document.path("token_endpoint").asText("");
        String authorization = document.path("authorization_endpoint").asText("");
        requireSecureUrl("The token endpoint", token);
        if (settings.grant() == Grant.AUTHORIZATION_CODE) {
            requireSecureUrl("The authorization endpoint", authorization);
        }
        tokenEndpoint = token;
        authorizationEndpoint = authorization;
    }

    /** Authorization Code with PKCE: browser login, code returned to a one-shot loopback listener. */
    private JsonNode login() {
        String verifier = randomUrlSafe(32);
        String state = randomUrlSafe(16);
        var result = new CompletableFuture<Map<String, String>>();
        HttpServer server;
        try {
            server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(),
                    settings.redirectPort()), 0);
        } catch (IOException e) {
            throw new OAuth2Exception("Cannot listen for the login callback on 127.0.0.1:" + settings.redirectPort()
                    + ": " + e.getMessage());
        }
        server.createContext("/callback", exchange -> {
            Map<String, String> query = parseQuery(exchange.getRequestURI().getRawQuery());
            boolean ok = state.equals(query.get("state")) && query.containsKey("code");
            byte[] page = ("<!doctype html><title>Expanse Design</title><p>"
                    + (ok ? "Signed in. You can close this window and return to Expanse Design."
                    : "Sign-in failed. Return to Expanse Design for details.") + "</p>")
                    .getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "text/html; charset=utf-8");
            exchange.getResponseHeaders().set("Cache-Control", "no-store");
            exchange.sendResponseHeaders(ok ? 200 : 400, page.length);
            try (var body = exchange.getResponseBody()) {
                body.write(page);
            }
            // Ignore stray requests (favicon, wrong state); only a matching state completes the login.
            if (state.equals(query.get("state"))) {
                result.complete(query);
            }
        });
        server.start();
        try {
            String redirect = "http://127.0.0.1:" + server.getAddress().getPort() + "/callback";
            URI login = URI.create(authorizationEndpoint + (authorizationEndpoint.contains("?") ? "&" : "?")
                    + encode(form("response_type", "code", "client_id", settings.clientId(), "redirect_uri", redirect,
                    "scope", settings.scope(), "state", state, "code_challenge", challenge(verifier),
                    "code_challenge_method", "S256")));
            LOG.info("Opening the browser to sign in; if it does not open, visit {}", login);
            browser.accept(login);
            Map<String, String> callback;
            try {
                callback = result.get(settings.loginTimeout().toMillis(), TimeUnit.MILLISECONDS);
            } catch (TimeoutException e) {
                throw new OAuth2Exception("Sign-in was not completed within " + settings.loginTimeout().toMinutes()
                        + " minutes");
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new OAuth2Exception("Sign-in was interrupted");
            } catch (ExecutionException e) {
                throw new OAuth2Exception("Sign-in failed: " + e.getCause().getMessage());
            }
            if (callback.containsKey("error")) {
                throw new OAuth2Exception("The identity provider refused sign-in: " + callback.get("error")
                        + (callback.containsKey("error_description") ? " (" + callback.get("error_description") + ")" : ""));
            }
            return post(form("grant_type", "authorization_code", "code", callback.get("code"),
                    "redirect_uri", redirect, "code_verifier", verifier));
        } finally {
            server.stop(0);
        }
    }

    private String store(JsonNode response) {
        String token = response.path("access_token").asText("");
        String type = response.path("token_type").asText("Bearer");
        if (token.isEmpty() || !type.equalsIgnoreCase("bearer")) {
            throw new OAuth2Exception("The identity provider did not return a bearer access token");
        }
        accessToken = token;
        long seconds = response.path("expires_in").asLong(60);
        expiresAt = clock.instant().plusSeconds(Math.max(seconds, 1));
        if (response.hasNonNull("refresh_token")) {
            refreshToken = response.get("refresh_token").asText();
        }
        return token;
    }

    private JsonNode post(Map<String, String> parameters) {
        var body = new LinkedHashMap<>(parameters);
        var request = HttpRequest.newBuilder(URI.create(tokenEndpoint)).timeout(Duration.ofSeconds(20))
                .header("Content-Type", "application/x-www-form-urlencoded").header("Accept", "application/json");
        if (settings.clientSecret().isEmpty()) {
            body.put("client_id", settings.clientId());
        } else {
            request.header("Authorization", "Basic " + Base64.getEncoder().encodeToString(
                    (formEncode(settings.clientId()) + ":" + formEncode(settings.clientSecret()))
                            .getBytes(StandardCharsets.UTF_8)));
        }
        var response = send(request.POST(HttpRequest.BodyPublishers.ofString(encode(body))).build());
        if (response.statusCode() != 200) {
            JsonNode error = readJson(response.body());
            throw new OAuth2Exception("The token endpoint returned HTTP " + response.statusCode()
                    + (error.hasNonNull("error") ? " (" + error.get("error").asText() + ")" : ""));
        }
        return readJson(response.body());
    }

    private JsonNode getJson(URI uri) {
        var response = send(HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(20))
                .header("Accept", "application/json").GET().build());
        if (response.statusCode() != 200) {
            throw new OAuth2Exception("Discovery at " + uri + " returned HTTP " + response.statusCode());
        }
        return readJson(response.body());
    }

    private HttpResponse<String> send(HttpRequest request) {
        try {
            return http.send(request, HttpResponse.BodyHandlers.ofString());
        } catch (IOException e) {
            throw new OAuth2Exception("Cannot reach the identity provider at " + request.uri().getHost() + ": "
                    + e.getMessage());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new OAuth2Exception("Interrupted while contacting the identity provider");
        }
    }

    private JsonNode readJson(String body) {
        try {
            JsonNode node = mapper.readTree(body);
            return node == null ? mapper.createObjectNode() : node;
        } catch (IOException e) {
            return mapper.createObjectNode();
        }
    }

    private String randomUrlSafe(int bytes) {
        byte[] value = new byte[bytes];
        random.nextBytes(value);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(value);
    }

    static String challenge(String verifier) {
        try {
            return Base64.getUrlEncoder().withoutPadding().encodeToString(
                    MessageDigest.getInstance("SHA-256").digest(verifier.getBytes(StandardCharsets.US_ASCII)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    static Map<String, String> parseQuery(String raw) {
        var map = new LinkedHashMap<String, String>();
        if (raw == null || raw.isEmpty()) {
            return map;
        }
        for (String pair : raw.split("&")) {
            int eq = pair.indexOf('=');
            String key = URLDecoder.decode(eq < 0 ? pair : pair.substring(0, eq), StandardCharsets.UTF_8);
            map.putIfAbsent(key, eq < 0 ? "" : URLDecoder.decode(pair.substring(eq + 1), StandardCharsets.UTF_8));
        }
        return map;
    }

    private static Map<String, String> form(String... pairs) {
        var map = new LinkedHashMap<String, String>();
        for (int i = 0; i < pairs.length; i += 2) {
            map.put(pairs[i], pairs[i + 1]);
        }
        return map;
    }

    private static String encode(Map<String, String> parameters) {
        return parameters.entrySet().stream().map(e -> formEncode(e.getKey()) + "=" + formEncode(e.getValue()))
                .collect(Collectors.joining("&"));
    }

    private static String formEncode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }

    /** HTTPS, or HTTP on a loopback host only; no credentials, query or fragment. */
    static void requireSecureUrl(String what, String value) {
        URI uri;
        try {
            uri = URI.create(value);
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException(what + " is not a valid URL");
        }
        String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
        if (uri.getHost() == null || uri.getRawUserInfo() != null || uri.getRawFragment() != null
                || !(scheme.equals("https") || scheme.equals("http") && ConnectorConfiguration.loopback(uri.getHost()))) {
            throw new IllegalArgumentException(what + " must use HTTPS (HTTP is allowed only on loopback): " + value);
        }
    }

    /** Raised when tokens cannot be obtained; surfaces to callers as a failed API call. */
    public static final class OAuth2Exception extends RuntimeException {
        public OAuth2Exception(String message) {
            super(message);
        }
    }
}