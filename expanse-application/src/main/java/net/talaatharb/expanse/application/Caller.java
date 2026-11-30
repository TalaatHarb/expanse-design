package net.talaatharb.expanse.application;

import java.util.Objects;
import java.util.Set;

/**
 * The authenticated principal behind a request, independent of how it authenticated. {@code id} is stable for the
 * same principal across requests and sessions (the OIDC subject in OAuth2 mode, {@code token:owner} or
 * {@code token:reader} in token mode), so it can key future per-project authorization.
 *
 * @param id             stable principal identifier
 * @param name           display name (preferred username when the identity provider supplies one)
 * @param email          email address when the identity provider supplies one, otherwise null
 * @param authentication {@code token} or {@code oauth2}
 * @param issuer         token issuer in OAuth2 mode, otherwise null
 * @param permissions    coarse server-wide permissions ({@code READ}, {@code WRITE}, {@code ADMIN})
 */
public record Caller(String id, String name, String email, String authentication, String issuer,
                     Set<String> permissions) {
    public static final String READ = "READ";
    public static final String WRITE = "WRITE";
    /** Sees and manages every project when per-project authorization is enabled. */
    public static final String ADMIN = "ADMIN";

    public Caller {
        Objects.requireNonNull(id, "Caller ID");
        Objects.requireNonNull(authentication, "Authentication");
        name = name == null || name.isBlank() ? id : name;
        email = email == null || email.isBlank() ? null : email;
        permissions = Set.copyOf(permissions);
    }

    public boolean canWrite() {
        return permissions.contains(WRITE);
    }

    public boolean isAdmin() {
        return permissions.contains(ADMIN);
    }
}