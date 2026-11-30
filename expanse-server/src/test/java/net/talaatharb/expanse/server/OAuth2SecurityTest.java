package net.talaatharb.expanse.server;

import static org.assertj.core.api.Assertions.*;

import com.nimbusds.jose.JOSEObjectType;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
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
import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import net.talaatharb.expanse.connector.ConnectorConfiguration;
import net.talaatharb.expanse.connector.WorkbenchClient;
import net.talaatharb.expanse.dto.ApiModels.*;
import net.talaatharb.expanse.server.SecurityConfiguration.OAuth2Settings;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * OAuth2 mode end to end: an in-test identity provider publishes discovery and signing keys and issues RSA-signed
 * access tokens; the real Feign connector authenticates with client credentials.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "spring.datasource.url=jdbc:h2:mem:oauth2;DB_CLOSE_DELAY=-1",
        "expanse.samples.seed=false",
        "expanse.security.mode=oauth2",
        "expanse.security.oauth2.write-role=expanse-editor",
        "expanse.security.oauth2.admin-role=expanse-admin",
        "expanse.api-token=" + OAuth2SecurityTest.STATIC_TOKEN,
        "expanse.auth.mode=client-credentials",
        "expanse.auth.client-id=expanse-mcp",
        "expanse.auth.client-secret=test-secret",
        "expanse.server-url=http://127.0.0.1:${local.server.port}",
        "spring.cloud.openfeign.lazy-attributes-resolution=true"})
@Import(ConnectorConfiguration.class)
class OAuth2SecurityTest {
    static final String STATIC_TOKEN = "static-owner-0123456789012345678901234567890";
    private static final RSAKey KEY = rsa("idp-key");
    private static final RSAKey FORGED = rsa("idp-key");
    private static final HttpServer IDP = identityProvider();
    private static final String ISSUER = "http://127.0.0.1:" + IDP.getAddress().getPort() + "/realms/expanse";

    @Autowired
    private WorkbenchClient client;
    @LocalServerPort
    private int port;

    @DynamicPropertySource
    static void issuer(DynamicPropertyRegistry registry) {
        registry.add("expanse.security.oauth2.issuer-uri", () -> ISSUER);
        registry.add("expanse.auth.issuer-uri", () -> ISSUER);
    }

    @AfterAll
    static void stopIdentityProvider() {
        IDP.stop(0);
    }

    @Test
    void connectorClientCredentialsAuthenticateAsTheServiceAccountSubject() {
        assertThat(client.me()).isEqualTo(new CallerView("svc-0001", "service-account-expanse-mcp", null, "oauth2",
                ISSUER, true, false, true));
        assertThat(client.create(new CreateProject("Created with OAuth2")).name()).isEqualTo("Created with OAuth2");
    }

    @Test
    void onlyValidTokensFromTheIssuerForThisAudienceAuthenticate() throws Exception {
        var viewer = request("GET", "/api/v1/me", token(c -> c.subject("user-viewer").claim("preferred_username",
                "viewer")), null);
        assertThat(viewer.statusCode()).isEqualTo(200);
        assertThat(new ObjectMapper().readValue(viewer.body(), CallerView.class)).isEqualTo(new CallerView(
                "user-viewer", "viewer", null, "oauth2", ISSUER, false, false, true));
        assertThat(request("GET", "/api/v1/capabilities", token(c -> c.subject("user-viewer")), null).statusCode())
                .isEqualTo(200);
        assertThat(request("POST", "/api/v1/projects", token(c -> c.subject("user-viewer")), "{\"name\":\"x\"}")
                .statusCode()).as("authenticated without the write role").isEqualTo(403);
        assertThat(request("POST", "/api/v1/projects", token(c -> c.subject("user-editor")
                .claim("realm_access", Map.of("roles", List.of("expanse-editor")))), "{\"name\":\"x\"}")
                .statusCode()).isEqualTo(200);

        var rejected = Map.of(
                "no token", "",
                "static API token", STATIC_TOKEN,
                "wrong audience", token(c -> c.subject("u").audience("account")),
                "wrong issuer", token(c -> c.subject("u").issuer("https://other.example/realms/expanse")),
                "expired", token(c -> c.subject("u").expirationTime(Date.from(Instant.now().minusSeconds(120)))),
                "no subject", token(c -> c.subject(null)),
                "forged signature", sign(FORGED, claims(c -> c.subject("u"))));
        for (var entry : rejected.entrySet()) {
            var response = request("GET", "/api/v1/me", entry.getValue().isEmpty() ? null : entry.getValue(), null);
            assertThat(response.statusCode()).as(entry.getKey()).isEqualTo(401);
            assertThat(response.body()).as(entry.getKey()).contains("\"code\":\"UNAUTHORIZED\"");
        }
        assertThat(request("GET", "/actuator/health", null, null).statusCode()).isEqualTo(200);
    }

    @Test
    void oauth2SettingsFailFastOnMissingOrInsecureIssuers() {
        assertThatThrownBy(() -> new OAuth2Settings("", "", "expanse-server", "sub", "", "", "", true).validated())
                .hasMessageContaining("EXPANSE_OAUTH2_ISSUER_URI");
        assertThatThrownBy(() -> new OAuth2Settings("http://idp.example/realms/x", "", "expanse-server", "sub", "",
                "", "", true).validated()).hasMessageContaining("HTTPS");
        assertThatThrownBy(() -> new OAuth2Settings("https://idp.example/realms/x", "", " ", "sub", "", "", "", true)
                .validated()).hasMessageContaining("AUDIENCE");
        assertThat(new OAuth2Settings("http://keycloak:8081/realms/x", "http://keycloak:8081/certs", "expanse-server",
                "", "", "", "", false).validated().principalClaim()).isEqualTo("sub");
    }

    @Test
    void projectsArePrivateToTheirMembersInOAuth2Mode() throws Exception {
        String alice = user("alice", "expanse-editor");
        String bob = user("bob", "expanse-editor");
        String admin = user("root", "expanse-editor", "expanse-admin");
        String idle = user("never-signed-in", "expanse-editor");
        assertThat(json(request("GET", "/api/v1/me", bob, null)).get("projectSharing").asBoolean()).isTrue();

        String id = json(request("POST", "/api/v1/projects", alice, "{\"name\":\"Private\"}")).get("id").asText();
        String project = "/api/v1/projects/" + id;
        assertThat(json(request("GET", project + "/members", alice, null)).findValuesAsText("role"))
                .containsExactly("OWNER");
        assertThat(ids(request("GET", "/api/v1/projects?offset=0&limit=100", bob, null))).doesNotContain(id);
        assertError(request("GET", project, bob, null), 404, "PROJECT_NOT_FOUND");
        assertError(request("GET", project + "/document", bob, null), 404, "PROJECT_NOT_FOUND");
        assertError(request("POST", project + "/live", bob, "{\"timeStepS\":null,\"timeScale\":null,"
                + "\"zeroInitialConditions\":null,\"paused\":true}"), 404, "PROJECT_NOT_FOUND");
        assertError(request("PUT", project + "/members", bob, grant("bob", "OWNER")), 404, "PROJECT_NOT_FOUND");
        assertError(request("GET", project + "/comments", bob, null), 404, "PROJECT_NOT_FOUND");
        assertError(request("POST", project + "/presence?clientId=bob-1", bob, null), 404, "PROJECT_NOT_FOUND");

        assertThat(json(request("GET", "/api/v1/users?query=BO", alice, null)).findValuesAsText("id"))
                .containsExactly("bob");
        assertError(request("GET", "/api/v1/users?query=b", alice, null), 400, "INVALID_QUERY");
        assertError(request("PUT", project + "/members", alice, grant("never-signed-in", "VIEWER")), 404,
                "USER_NOT_FOUND");
        assertError(request("GET", project, idle, null), 404, "PROJECT_NOT_FOUND");

        var shared = json(request("PUT", project + "/members", alice, grant("bob", "viewer")));
        assertThat(shared.findValuesAsText("principalId")).containsExactly("alice", "bob");
        assertThat(shared.findValuesAsText("grantedBy")).containsExactly("alice", "alice");
        assertThat(request("GET", project, bob, null).statusCode()).isEqualTo(200);
        assertThat(ids(request("GET", "/api/v1/projects?offset=0&limit=100", bob, null))).containsExactly(id);
        assertError(request("POST", project + "/changes", bob, rename(0, "Viewer edit")), 403, "PROJECT_FORBIDDEN");
        assertThat(request("POST", project + "/changes/preview", bob, rename(0, "Preview")).statusCode())
                .isEqualTo(200);
        assertError(request("PUT", project + "/members", bob, grant("bob", "OWNER")), 403, "PROJECT_FORBIDDEN");
        var thread = json(request("POST", project + "/comments", alice, comment(null, "Review please")));
        var reply = json(request("POST", project + "/comments", bob, comment(thread.get("id").asText(), "On it")));
        assertThat(reply.get("authorName").asText()).isEqualTo("bob");
        assertError(request("PUT", project + "/comments/" + thread.get("id").asText(), bob,
                "{\"body\":null,\"resolved\":true}"), 403, "COMMENT_FORBIDDEN");
        assertError(request("PUT", project + "/comments/" + reply.get("id").asText(), alice,
                "{\"body\":\"Edited\",\"resolved\":null}"), 403, "COMMENT_FORBIDDEN");
        json(request("POST", project + "/presence?clientId=bob-1", bob, null));
        assertThat(json(request("GET", project + "/presence", alice, null)).findValuesAsText("principalId"))
                .containsExactly("bob");
        assertThat(json(request("GET", project + "/revisions?limit=5", bob, null)).findValuesAsText("authorId"))
                .containsExactly("alice");

        request("PUT", project + "/members", alice, grant("bob", "EDITOR"));
        assertThat(json(request("POST", project + "/changes", bob, rename(0, "Shared"))).get("revision").asLong())
                .isEqualTo(1);
        assertError(request("DELETE", project + "?expectedRevision=1", bob, null), 403, "PROJECT_FORBIDDEN");

        assertError(request("DELETE", project + "/members?principalId=alice", alice, null), 409, "LAST_OWNER");
        assertError(request("PUT", project + "/members", alice, grant("alice", "EDITOR")), 409, "LAST_OWNER");
        assertThat(request("GET", project, admin, null).statusCode()).as("admin").isEqualTo(200);
        assertThat(ids(request("GET", "/api/v1/projects?offset=0&limit=100", admin, null))).contains(id);

        assertThat(json(request("DELETE", project + "/members?principalId=bob", bob, null))).isEmpty();
        assertError(request("GET", project, bob, null), 404, "PROJECT_NOT_FOUND");
        assertThat(request("DELETE", project + "?expectedRevision=1", alice, null).statusCode()).isEqualTo(204);
    }

    private static String user(String subject, String... roles) {
        return token(c -> c.subject(subject).claim("preferred_username", subject)
                .claim("email", subject + "@example.com").claim("realm_access", Map.of("roles", List.of(roles))));
    }

    private static String grant(String principal, String role) {
        return "{\"principalId\":\"" + principal + "\",\"role\":\"" + role + "\"}";
    }

    private static String comment(String parentId, String body) {
        return "{\"componentId\":null,\"parentId\":" + (parentId == null ? "null" : "\"" + parentId + "\"")
                + ",\"body\":\"" + body + "\"}";
    }

    private static String rename(long revision, String name) {
        return "{\"expectedRevision\":" + revision + ",\"operations\":[{\"op\":\"rename_project\",\"name\":\""
                + name + "\"}]}";
    }

    private static JsonNode json(HttpResponse<String> response) throws IOException {
        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
        return new ObjectMapper().readTree(response.body());
    }

    private static List<String> ids(HttpResponse<String> response) throws IOException {
        return json(response).findValuesAsText("id");
    }

    private static void assertError(HttpResponse<String> response, int status, String code) {
        assertThat(response.statusCode()).as(response.body()).isEqualTo(status);
        assertThat(response.body()).contains("\"code\":\"" + code + "\"");
    }

    private static String token(Consumer<JWTClaimsSet.Builder> customize) {
        return sign(KEY, claims(customize));
    }

    private static JWTClaimsSet claims(Consumer<JWTClaimsSet.Builder> customize) {
        var builder = new JWTClaimsSet.Builder().issuer(issuerUri()).audience(List.of("expanse-server", "account"))
                .issueTime(new Date()).expirationTime(Date.from(Instant.now().plusSeconds(300)));
        customize.accept(builder);
        return builder.build();
    }

    private static String issuerUri() {
        return "http://127.0.0.1:" + IDP.getAddress().getPort() + "/realms/expanse";
    }

    private static String sign(RSAKey key, JWTClaimsSet claims) {
        try {
            var jwt = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.RS256).keyID(key.getKeyID())
                    .type(JOSEObjectType.JWT).build(), claims);
            jwt.sign(new RSASSASigner(key));
            return jwt.serialize();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static RSAKey rsa(String id) {
        try {
            return new RSAKeyGenerator(2048).keyID(id).generate();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static HttpServer identityProvider() {
        try {
            var server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
            String base = "/realms/expanse";
            server.createContext(base + "/.well-known/openid-configuration", exchange -> json(exchange, 200,
                    "{\"issuer\":\"" + issuerUri(server) + "\",\"jwks_uri\":\"" + issuerUri(server) + "/certs\","
                            + "\"token_endpoint\":\"" + issuerUri(server) + "/token\","
                            + "\"authorization_endpoint\":\"" + issuerUri(server) + "/auth\","
                            + "\"subject_types_supported\":[\"public\"]}"));
            server.createContext(base + "/certs", exchange -> json(exchange, 200,
                    new JWKSet(KEY.toPublicJWK()).toString()));
            server.createContext(base + "/token", exchange -> {
                String form = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
                String expected = "Basic " + java.util.Base64.getEncoder()
                        .encodeToString("expanse-mcp:test-secret".getBytes(StandardCharsets.UTF_8));
                if (!form.contains("grant_type=client_credentials")
                        || !expected.equals(exchange.getRequestHeaders().getFirst("Authorization"))) {
                    json(exchange, 401, "{\"error\":\"invalid_client\"}");
                    return;
                }
                String access = sign(KEY, new JWTClaimsSet.Builder().issuer(issuerUri(server)).subject("svc-0001")
                        .audience("expanse-server").claim("preferred_username", "service-account-expanse-mcp")
                        .claim("realm_access", Map.of("roles", List.of("expanse-editor")))
                        .issueTime(new Date()).expirationTime(Date.from(Instant.now().plusSeconds(300))).build());
                json(exchange, 200, "{\"access_token\":\"" + access + "\",\"token_type\":\"Bearer\",\"expires_in\":300}");
            });
            server.start();
            return server;
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String issuerUri(HttpServer server) {
        return "http://127.0.0.1:" + server.getAddress().getPort() + "/realms/expanse";
    }

    private static void json(HttpExchange exchange, int status, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json");
        exchange.sendResponseHeaders(status, bytes.length);
        try (var out = exchange.getResponseBody()) {
            out.write(bytes);
        }
    }

    private HttpResponse<String> request(String method, String path, String token, String body) throws Exception {
        var builder = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                .header("Content-Type", "application/json");
        if (token != null) {
            builder.header("Authorization", "Bearer " + token);
        }
        builder.method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body));
        try (var http = HttpClient.newHttpClient()) {
            return http.send(builder.build(), HttpResponse.BodyHandlers.ofString());
        }
    }
}