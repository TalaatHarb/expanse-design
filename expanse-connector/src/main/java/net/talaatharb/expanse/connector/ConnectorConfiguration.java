package net.talaatharb.expanse.connector;

import com.fasterxml.jackson.databind.ObjectMapper;
import feign.Request;
import feign.RequestInterceptor;
import feign.Retryer;
import feign.codec.ErrorDecoder;
import java.io.IOException;
import java.net.URI;
import java.util.Locale;
import java.util.concurrent.TimeUnit;
import net.talaatharb.expanse.dto.ApiModels.ApiError;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.cloud.openfeign.EnableFeignClients;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Lazy;

@Configuration(proxyBeanMethods = false)
@EnableFeignClients(clients = WorkbenchClient.class)
public class ConnectorConfiguration {
    /**
     * How the client authenticates, from {@code expanse.auth.mode} / {@code EXPANSE_AUTH_MODE}: {@code token}
     * (default, the static {@code EXPANSE_API_TOKEN}), {@code client-credentials} (OAuth2 service account, e.g. the
     * MCP bridge) or {@code oidc-login} (interactive browser sign-in with PKCE, e.g. the desktop).
     */
    @Bean
    @Lazy
    AccessTokenProvider accessTokens(ObjectMapper mapper,
            @Value("${expanse.auth.mode:${EXPANSE_AUTH_MODE:token}}") String mode,
            @Value("${expanse.api-token:${EXPANSE_API_TOKEN:}}") String token,
            @Value("${expanse.auth.issuer-uri:${EXPANSE_AUTH_ISSUER_URI:}}") String issuer,
            @Value("${expanse.auth.client-id:${EXPANSE_AUTH_CLIENT_ID:}}") String clientId,
            @Value("${expanse.auth.client-secret:${EXPANSE_AUTH_CLIENT_SECRET:}}") String clientSecret,
            @Value("${expanse.auth.scope:${EXPANSE_AUTH_SCOPE:openid}}") String scope,
            @Value("${expanse.auth.redirect-port:${EXPANSE_AUTH_REDIRECT_PORT:0}}") int redirectPort) {
        return switch (mode.strip().toLowerCase(Locale.ROOT)) {
            case "token" -> AccessTokenProvider.staticToken(token);
            case "client-credentials" -> new OAuth2AccessTokens(new OAuth2AccessTokens.Settings(
                    OAuth2AccessTokens.Grant.CLIENT_CREDENTIALS, issuer, clientId.isBlank() ? "expanse-mcp" : clientId,
                    clientSecret, scope, 0, null), mapper, ConnectorConfiguration::openBrowser);
            case "oidc-login" -> new OAuth2AccessTokens(new OAuth2AccessTokens.Settings(
                    OAuth2AccessTokens.Grant.AUTHORIZATION_CODE, issuer,
                    clientId.isBlank() ? "expanse-desktop" : clientId, clientSecret, scope, redirectPort, null),
                    mapper, ConnectorConfiguration::openBrowser);
            default -> throw new IllegalArgumentException(
                    "expanse.auth.mode must be token, client-credentials or oidc-login, not '" + mode + "'");
        };
    }

    @Bean
    @Lazy
    RequestInterceptor credentials(AccessTokenProvider tokens,
                                   @Value("${expanse.server-url:http://127.0.0.1:8765}") String url) {
        URI uri = URI.create(url);
        if (uri.getHost() == null || uri.getUserInfo() != null || uri.getQuery() != null
                || uri.getFragment() != null || (!"https".equals(uri.getScheme())
                && !("http".equals(uri.getScheme()) && loopback(uri.getHost())))) {
            throw new IllegalArgumentException("Use HTTPS for remote servers; HTTP is allowed only on loopback");
        }
        return template -> template.header("Authorization", "Bearer " + tokens.accessToken());
    }

    static boolean loopback(String host) {
        return "127.0.0.1".equals(host) || "localhost".equalsIgnoreCase(host) || "[::1]".equals(host);
    }

    /** Opens the sign-in page in the system browser; the URL is also logged for headless use. */
    static void openBrowser(URI uri) {
        try {
            if (java.awt.Desktop.isDesktopSupported()
                    && java.awt.Desktop.getDesktop().isSupported(java.awt.Desktop.Action.BROWSE)) {
                java.awt.Desktop.getDesktop().browse(uri);
            }
        } catch (IOException | UnsupportedOperationException | SecurityException e) {
            // The provider already logged the URL to open manually.
        }
    }

    @Bean
    Retryer noMutationRetries() {
        return Retryer.NEVER_RETRY;
    }

    @Bean
    Request.Options requestOptions() {
        return new Request.Options(3, TimeUnit.SECONDS, 20, TimeUnit.SECONDS, false);
    }

    @Bean
    ErrorDecoder apiErrors(ObjectMapper mapper) {
        return (method, response) -> {
            if (response.body() != null) {
                try (var input = response.body().asInputStream()) {
                    ApiError error = mapper.readValue(input, ApiError.class);
                    if (error == null || error.code() == null || error.message() == null) {
                        throw new IOException("Missing structured API error fields");
                    }
                    return new ConnectorException(response.status(), error);
                } catch (IOException e) {
                    return new ConnectorException(response.status(), new ApiError("INVALID_SERVER_RESPONSE",
                            "Server returned HTTP " + response.status() + " without a readable API error.", null));
                }
            }
            return new ConnectorException(response.status(), new ApiError("REMOTE_ERROR",
                    "Server returned HTTP " + response.status(), null));
        };
    }
}
