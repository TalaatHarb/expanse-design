package net.talaatharb.expanse.connector;

import static org.assertj.core.api.Assertions.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import net.talaatharb.expanse.connector.OAuth2AccessTokens.Grant;
import net.talaatharb.expanse.connector.OAuth2AccessTokens.OAuth2Exception;
import net.talaatharb.expanse.connector.OAuth2AccessTokens.Settings;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class OAuth2AccessTokensTest {
    private final ObjectMapper mapper = new ObjectMapper();
    private final List<Map<String, String>> tokenRequests = new ArrayList<>();
    private final List<String> authorizations = new ArrayList<>();
    private final AtomicInteger issued = new AtomicInteger();
    private final MutableClock clock = new MutableClock();
    private HttpServer idp;
    private String issuer;
    private String discoveredIssuer;
    private String expectedChallenge;

    @BeforeEach
    void startIdentityProvider() throws IOException {
        idp = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        issuer = "http://127.0.0.1:" + idp.getAddress().getPort() + "/realms/test";
        discoveredIssuer = issuer;
        idp.createContext("/realms/test/.well-known/openid-configuration", exchange -> respond(exchange, 200,
                mapper.writeValueAsString(Map.of("issuer", discoveredIssuer,
                        "token_endpoint", issuer + "/token", "authorization_endpoint", issuer + "/auth"))));
        idp.createContext("/realms/test/token", exchange -> {
            var form = OAuth2AccessTokens.parseQuery(new String(exchange.getRequestBody().readAllBytes(),
                    StandardCharsets.UTF_8));
            tokenRequests.add(form);
            authorizations.add(exchange.getRequestHeaders().getFirst("Authorization"));
            if ("authorization_code".equals(form.get("grant_type"))
                    && !OAuth2AccessTokens.challenge(form.get("code_verifier")).equals(expectedChallenge)) {
                respond(exchange, 400, "{\"error\":\"invalid_grant\"}");
                return;
            }
            int n = issued.incrementAndGet();
            boolean refreshable = !"client_credentials".equals(form.get("grant_type"));
            respond(exchange, 200, "{\"access_token\":\"access-" + n + "\",\"token_type\":\"Bearer\","
                    + "\"expires_in\":300" + (refreshable ? ",\"refresh_token\":\"refresh-" + n + "\"" : "") + "}");
        });
        idp.start();
    }

    @AfterEach
    void stop() {
        idp.stop(0);
    }

    @Test
    void clientCredentialsAreCachedUntilShortlyBeforeExpiryAndSentWithBasicAuth() {
        var tokens = provider(new Settings(Grant.CLIENT_CREDENTIALS, issuer + "/", "expanse-mcp", "s3cret",
                null, 0, null), uri -> fail("no browser for a service account"));
        assertThat(tokens.accessToken()).isEqualTo("access-1");
        assertThat(tokens.accessToken()).isEqualTo("access-1");
        assertThat(tokenRequests).hasSize(1);
        assertThat(tokenRequests.getFirst()).containsEntry("grant_type", "client_credentials")
                .containsEntry("scope", "openid").doesNotContainKey("client_secret");
        assertThat(authorizations.getFirst()).isEqualTo("Basic " + Base64.getEncoder()
                .encodeToString("expanse-mcp:s3cret".getBytes(StandardCharsets.UTF_8)));

        clock.advance(Duration.ofSeconds(271));
        assertThat(tokens.accessToken()).as("renewed inside the 30 s expiry margin").isEqualTo("access-2");
        tokens.clear();
        assertThat(tokens.accessToken()).isEqualTo("access-3");
    }

    @Test
    void browserLoginUsesPkceAndStateThenRefreshesWithoutAnotherLogin() {
        var logins = new AtomicInteger();
        var tokens = provider(new Settings(Grant.AUTHORIZATION_CODE, issuer, "expanse-desktop", null, "openid profile",
                0, Duration.ofSeconds(10)), login -> {
            logins.incrementAndGet();
            var query = OAuth2AccessTokens.parseQuery(login.getRawQuery());
            assertThat(login.toString()).startsWith(issuer + "/auth?");
            assertThat(query).containsEntry("response_type", "code").containsEntry("client_id", "expanse-desktop")
                    .containsEntry("scope", "openid profile").containsEntry("code_challenge_method", "S256");
            assertThat(query.get("redirect_uri")).matches("http://127\\.0\\.0\\.1:\\d+/callback");
            expectedChallenge = query.get("code_challenge");
            assertThat(get(query.get("redirect_uri") + "?state=forged&code=evil").statusCode()).isEqualTo(400);
            var callback = get(query.get("redirect_uri") + "?state=" + query.get("state") + "&code=the-code");
            assertThat(callback.statusCode()).isEqualTo(200);
            assertThat(callback.body()).contains("Signed in");
        });
        assertThat(tokens.accessToken()).isEqualTo("access-1");
        assertThat(tokenRequests.getFirst()).containsEntry("grant_type", "authorization_code")
                .containsEntry("code", "the-code").containsEntry("client_id", "expanse-desktop")
                .containsKey("code_verifier");

        clock.advance(Duration.ofMinutes(5));
        assertThat(tokens.accessToken()).isEqualTo("access-2");
        assertThat(tokenRequests.get(1)).containsEntry("grant_type", "refresh_token")
                .containsEntry("refresh_token", "refresh-1");
        assertThat(logins).hasValue(1);
    }

    @Test
    void refusedLoginsMismatchedIssuersAndInsecureProvidersFail() {
        var refused = provider(new Settings(Grant.AUTHORIZATION_CODE, issuer, "expanse-desktop", null, null, 0,
                Duration.ofSeconds(10)), login -> {
            var query = OAuth2AccessTokens.parseQuery(login.getRawQuery());
            get(query.get("redirect_uri") + "?state=" + query.get("state") + "&error=access_denied");
        });
        assertThatThrownBy(refused::accessToken).isInstanceOf(OAuth2Exception.class).hasMessageContaining("access_denied");

        discoveredIssuer = "https://evil.example/realms/test";
        var mismatched = provider(new Settings(Grant.CLIENT_CREDENTIALS, issuer, "expanse-mcp", "s", null, 0, null),
                uri -> { });
        assertThatThrownBy(mismatched::accessToken).isInstanceOf(OAuth2Exception.class)
                .hasMessageContaining("expected '" + issuer + "'");

        assertThatThrownBy(() -> new Settings(Grant.CLIENT_CREDENTIALS, "http://idp.example/realms/x", "c", "s",
                null, 0, null)).hasMessageContaining("HTTPS");
        assertThatThrownBy(() -> new Settings(Grant.CLIENT_CREDENTIALS, "https://idp.example/realms/x", "c", "",
                null, 0, null)).hasMessageContaining("client-secret");
        assertThatThrownBy(() -> AccessTokenProvider.staticToken("short")).hasMessageContaining("32");
    }

    private OAuth2AccessTokens provider(Settings settings, java.util.function.Consumer<URI> browser) {
        return new OAuth2AccessTokens(settings, HttpClient.newHttpClient(), mapper, browser, clock);
    }

    private static HttpResponse<String> get(String url) {
        try (var http = HttpClient.newHttpClient()) {
            return http.send(HttpRequest.newBuilder(URI.create(url)).build(), HttpResponse.BodyHandlers.ofString());
        } catch (IOException | InterruptedException e) {
            throw new IllegalStateException(e);
        }
    }

    private static void respond(HttpExchange exchange, int status, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json");
        exchange.sendResponseHeaders(status, bytes.length);
        try (var out = exchange.getResponseBody()) {
            out.write(bytes);
        }
    }

    private static final class MutableClock extends Clock {
        private Instant now = Instant.parse("2025-01-01T00:00:00Z");

        void advance(Duration duration) {
            now = now.plus(duration);
        }

        @Override
        public ZoneOffset getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(java.time.ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    }
}