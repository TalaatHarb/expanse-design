package net.talaatharb.expanse.server;

import java.util.Optional;
import java.util.stream.Collectors;
import net.talaatharb.expanse.application.Caller;
import net.talaatharb.expanse.application.CurrentCaller;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Component;

/**
 * Maps the Spring Security principal to a transport-neutral {@link Caller}. In OAuth2 mode the ID is the configured
 * principal claim ({@code sub} by default), which is stable per user at one issuer; in token mode it is
 * {@code token:owner} or {@code token:reader}.
 */
@Component
public class SecurityCurrentCaller implements CurrentCaller {
    @Override
    public Optional<Caller> get() {
        var authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null || !authentication.isAuthenticated()
                || authentication instanceof AnonymousAuthenticationToken) {
            return Optional.empty();
        }
        var permissions = authentication.getAuthorities().stream().map(GrantedAuthority::getAuthority)
                .filter(a -> a.equals(Caller.READ) || a.equals(Caller.WRITE) || a.equals(Caller.ADMIN)).collect(Collectors.toSet());
        if (authentication instanceof JwtAuthenticationToken jwt) {
            var token = jwt.getToken();
            String name = token.getClaimAsString("preferred_username");
            if (name == null || name.isBlank()) {
                name = token.getClaimAsString("name");
            }
            return Optional.of(new Caller(jwt.getName(), name, token.getClaimAsString("email"), "oauth2",
                    token.getIssuer() == null ? null : token.getIssuer().toString(), permissions));
        }
        return Optional.of(new Caller("token:" + authentication.getName(), authentication.getName(), null, "token",
                null,
                permissions));
    }
}