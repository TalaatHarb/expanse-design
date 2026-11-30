package net.talaatharb.expanse.connector;

/**
 * Supplies the bearer token for each API call. {@code token} mode returns the static API token; the OAuth2 modes
 * obtain, cache and refresh access tokens from an OIDC identity provider ({@link OAuth2AccessTokens}).
 */
public interface AccessTokenProvider {
    /** A currently valid access token; may block while a token is obtained or refreshed. */
    String accessToken();

    /** Forgets cached tokens so the next call authenticates again (sign out). */
    default void clear() {
    }

    /** The static API token, validated like the server does. */
    static AccessTokenProvider staticToken(String token) {
        if (token == null || token.length() < 32 || !token.matches("[A-Za-z0-9._~-]+")) {
            throw new IllegalArgumentException("Set EXPANSE_API_TOKEN to at least 32 URL-safe characters");
        }
        return () -> token;
    }
}