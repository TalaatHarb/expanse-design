package net.talaatharb.expanse.server;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.net.InetAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import lombok.extern.slf4j.Slf4j;
import net.talaatharb.expanse.dto.ApiModels.ApiError;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtValidators;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.jwt.SupplierJwtDecoder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.security.web.context.SecurityContextHolderFilter;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Two authentication modes share one set of access rules:
 * <ul>
 *   <li>{@code token} (default): static owner/read-only bearer tokens from {@code EXPANSE_API_TOKEN} and
 *       {@code EXPANSE_READ_TOKEN}. Suited to the local server, scripts and the MCP bridge.</li>
 *   <li>{@code oauth2}: JWT access tokens from an OIDC provider, enabled with {@code EXPANSE_SECURITY_MODE=oauth2}
 *       and {@code EXPANSE_OAUTH2_ISSUER_URI}. Static tokens are rejected in this mode.</li>
 * </ul>
 * Either way the principal ID is available through {@link SecurityCurrentCaller}.
 */
@Configuration(proxyBeanMethods = false)
public class SecurityConfiguration {
    static final String[] PUBLIC_PATHS = {"/actuator/health", "/actuator/health/**", "/actuator/info",
            "/v3/api-docs", "/v3/api-docs/**", "/swagger-ui.html", "/swagger-ui/**"};

    /** Server-side security settings, bound from {@code expanse.security.*} (see application.yml). */
    public record OAuth2Settings(String issuerUri, String jwkSetUri, String audience, String principalClaim,
                                 String rolesClaim, String writeRole, String adminRole, boolean requireHttps) {
        public OAuth2Settings {
            issuerUri = trim(issuerUri);
            jwkSetUri = trim(jwkSetUri);
            audience = trim(audience);
            principalClaim = trim(principalClaim).isEmpty() ? "sub" : trim(principalClaim);
            rolesClaim = trim(rolesClaim);
            writeRole = trim(writeRole);
            adminRole = trim(adminRole);
        }

        /** Fails fast on settings that would silently weaken or break authentication. */
        public OAuth2Settings validated() {
            if (issuerUri.isEmpty()) {
                throw new IllegalArgumentException("EXPANSE_SECURITY_MODE=oauth2 requires EXPANSE_OAUTH2_ISSUER_URI");
            }
            checkUrl("EXPANSE_OAUTH2_ISSUER_URI", issuerUri, requireHttps);
            if (!jwkSetUri.isEmpty()) {
                checkUrl("EXPANSE_OAUTH2_JWK_SET_URI", jwkSetUri, requireHttps);
            }
            if (audience.isEmpty()) {
                throw new IllegalArgumentException("EXPANSE_OAUTH2_AUDIENCE must name this server's audience");
            }
            return this;
        }

        private static void checkUrl(String name, String value, boolean requireHttps) {
            URI uri;
            try {
                uri = URI.create(value);
            } catch (IllegalArgumentException e) {
                throw new IllegalArgumentException(name + " is not a valid URL");
            }
            String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
            if (!scheme.equals("https") && !scheme.equals("http") || uri.getHost() == null
                    || uri.getRawUserInfo() != null || uri.getRawQuery() != null || uri.getRawFragment() != null) {
                throw new IllegalArgumentException(name + " must be an absolute http(s) URL without credentials, "
                        + "query or fragment");
            }
            if (requireHttps && scheme.equals("http") && !loopback(uri.getHost())) {
                throw new IllegalArgumentException(name + " must use HTTPS unless it is a loopback address "
                        + "(set EXPANSE_OAUTH2_REQUIRE_HTTPS=false only for development networks)");
            }
        }

        private static String trim(String value) {
            return value == null ? "" : value.trim();
        }
    }

    @Bean
    SecurityFilterChain apiSecurity(HttpSecurity http, ObjectMapper mapper,
            @Value("${expanse.security.mode:${EXPANSE_SECURITY_MODE:token}}") String mode,
            @Value("${expanse.api-token:${EXPANSE_API_TOKEN:}}") String token,
            @Value("${expanse.read-token:${EXPANSE_READ_TOKEN:}}") String readToken,
            @Value("${expanse.security.oauth2.issuer-uri:}") String issuerUri,
            @Value("${expanse.security.oauth2.jwk-set-uri:}") String jwkSetUri,
            @Value("${expanse.security.oauth2.audience:expanse-server}") String audience,
            @Value("${expanse.security.oauth2.principal-claim:sub}") String principalClaim,
            @Value("${expanse.security.oauth2.roles-claim:realm_access.roles}") String rolesClaim,
            @Value("${expanse.security.oauth2.write-role:}") String writeRole,
            @Value("${expanse.security.oauth2.admin-role:}") String adminRole,
            @Value("${expanse.security.oauth2.require-https:true}") boolean requireHttps) throws Exception {
        AuthenticationEntryPoint unauthorized = (req, res, e) ->
                error(res, mapper, 401, "UNAUTHORIZED", "A valid bearer token is required");
        http.csrf(csrf -> csrf.disable())
                .cors(cors -> cors.disable())
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(auth -> auth
                        // Liveness and API documentation carry no project data.
                        .requestMatchers(HttpMethod.GET, PUBLIC_PATHS).permitAll()
                        .requestMatchers(HttpMethod.GET, "/api/v1/**").authenticated()
                        // Read-only computations that never persist anything.
                        .requestMatchers(HttpMethod.POST, "/api/v1/projects/*/changes/preview",
                                "/api/v1/projects/*/simulations", "/api/v1/projects/*/live", "/api/v1/projects/*/artwork",
                                "/api/v1/live/**").authenticated()
                        // Live sessions are transient and never touch the stored project.
                        .requestMatchers(HttpMethod.DELETE, "/api/v1/live/*").authenticated()
                        // Review comments and presence sit beside the design: read-only callers may take part;
                        // the application layer applies the per-comment and per-project rules.
                        .requestMatchers("/api/v1/projects/*/comments", "/api/v1/projects/*/comments/*",
                                "/api/v1/projects/*/presence").authenticated()
                        .requestMatchers("/api/v1/**").hasAuthority("WRITE")
                        .anyRequest().denyAll())
                .exceptionHandling(errors -> errors
                        .authenticationEntryPoint(unauthorized)
                        .accessDeniedHandler((req, res, e) -> error(res, mapper, 403, "FORBIDDEN",
                                "This caller cannot perform this operation")))
                .addFilterAfter(new AuditFilter(), SecurityContextHolderFilter.class);
        switch (mode.trim().toLowerCase(Locale.ROOT)) {
            case "token" -> {
                validateTokens(token, readToken);
                http.addFilterBefore(new TokenFilter(token, readToken), UsernamePasswordAuthenticationFilter.class);
            }
            case "oauth2" -> {
                var settings = new OAuth2Settings(issuerUri, jwkSetUri, audience, principalClaim, rolesClaim,
                        writeRole, adminRole, requireHttps).validated();
                if (!token.isEmpty() || !readToken.isEmpty()) {
                    AuditFilter.LOG.warn("EXPANSE_SECURITY_MODE=oauth2: static API tokens are ignored and rejected");
                }
                http.oauth2ResourceServer(server -> server
                        .authenticationEntryPoint(unauthorized)
                        .jwt(jwt -> jwt.decoder(decoder(settings)).jwtAuthenticationConverter(converter(settings))));
            }
            default -> throw new IllegalArgumentException(
                    "EXPANSE_SECURITY_MODE must be 'token' (default) or 'oauth2', not '" + mode + "'");
        }
        return http.build();
    }

    /** Lazy so the server starts even when the identity provider comes up later; keys are fetched on first use. */
    static JwtDecoder decoder(OAuth2Settings settings) {
        return new SupplierJwtDecoder(() -> {
            NimbusJwtDecoder decoder = settings.jwkSetUri().isEmpty()
                    ? NimbusJwtDecoder.withIssuerLocation(settings.issuerUri()).build()
                    : NimbusJwtDecoder.withJwkSetUri(settings.jwkSetUri()).build();
            decoder.setJwtValidator(new DelegatingOAuth2TokenValidator<>(
                    JwtValidators.createDefaultWithIssuer(settings.issuerUri()),
                    claim("aud", settings.audience(), jwt -> jwt.getAudience() != null
                            && jwt.getAudience().contains(settings.audience())),
                    claim(settings.principalClaim(), "a principal ID", jwt -> {
                        String id = jwt.getClaimAsString(settings.principalClaim());
                        return id != null && !id.isBlank();
                    })));
            return decoder;
        });
    }

    static JwtAuthenticationConverter converter(OAuth2Settings settings) {
        var converter = new JwtAuthenticationConverter();
        converter.setPrincipalClaimName(settings.principalClaim());
        converter.setJwtGrantedAuthoritiesConverter(jwt -> {
            Collection<GrantedAuthority> authorities = new ArrayList<>();
            authorities.add(new SimpleGrantedAuthority("READ"));
            var roles = roles(jwt, settings.rolesClaim());
            if (settings.writeRole().isEmpty() || roles.contains(settings.writeRole())) {
                authorities.add(new SimpleGrantedAuthority("WRITE"));
            }
            if (!settings.adminRole().isEmpty() && roles.contains(settings.adminRole())) {
                authorities.add(new SimpleGrantedAuthority("ADMIN"));
            }
            return authorities;
        });
        return converter;
    }

    /** Reads a dotted claim path such as {@code realm_access.roles} as a list of strings. */
    static List<String> roles(Jwt jwt, String path) {
        if (path.isEmpty()) {
            return List.of();
        }
        Object node = jwt.getClaims();
        for (String part : path.split("\\.")) {
            node = node instanceof Map<?, ?> map ? map.get(part) : null;
        }
        if (node instanceof Collection<?> values) {
            return values.stream().filter(String.class::isInstance).map(String.class::cast).toList();
        }
        return node instanceof String value ? List.of(value.split("[\\s,]+")) : List.of();
    }

    private static OAuth2TokenValidator<Jwt> claim(String name, String expected,
                                                   java.util.function.Predicate<Jwt> valid) {
        var failure = new OAuth2Error("invalid_token", "The '" + name + "' claim must contain " + expected, null);
        return jwt -> valid.test(jwt) ? OAuth2TokenValidatorResult.success()
                : OAuth2TokenValidatorResult.failure(failure);
    }

    static boolean loopback(String host) {
        String bare = host.startsWith("[") && host.endsWith("]") ? host.substring(1, host.length() - 1) : host;
        if (bare.equalsIgnoreCase("localhost")) {
            return true;
        }
        if (!bare.matches("[0-9.]+|[0-9A-Fa-f:]+")) {
            return false;
        }
        try {
            return InetAddress.getByName(bare).isLoopbackAddress();
        } catch (IOException e) {
            return false;
        }
    }

    private static void validateTokens(String token, String readToken) {
        validateToken(token);
        if (!readToken.isEmpty()) {
            validateToken(readToken);
            if (token.equals(readToken)) {
                throw new IllegalArgumentException("Read-only and owner tokens must be different");
            }
        }
    }

    private static void validateToken(String token) {
        if (token.length() < 32 || !token.matches("[A-Za-z0-9._~-]+")) {
            throw new IllegalArgumentException("Set EXPANSE_API_TOKEN / EXPANSE_READ_TOKEN to distinct tokens of at least 32 URL-safe characters");
        }
    }

    private static void error(HttpServletResponse response, ObjectMapper mapper, int status,
                              String code, String message) throws IOException {
        response.setStatus(status);
        response.setContentType("application/json");
        mapper.writeValue(response.getOutputStream(), new ApiError(code, message, null));
    }

    private static final class TokenFilter extends OncePerRequestFilter {
        private final byte[] owner;
        private final byte[] reader;

        private TokenFilter(String owner, String reader) {
            this.owner = ("Bearer " + owner).getBytes(StandardCharsets.UTF_8);
            this.reader = reader.isEmpty() ? null : ("Bearer " + reader).getBytes(StandardCharsets.UTF_8);
        }

        @Override
        protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                        FilterChain chain) throws ServletException, IOException {
            String header = request.getHeader("Authorization");
            if (header != null) {
                byte[] candidate = header.getBytes(StandardCharsets.UTF_8);
                boolean write = MessageDigest.isEqual(owner, candidate);
                boolean read = reader != null && MessageDigest.isEqual(reader, candidate);
                if (write || read) {
                    SecurityContextHolder.getContext().setAuthentication(
                            new UsernamePasswordAuthenticationToken(write ? "owner" : "reader", null,
                                    List.of(new SimpleGrantedAuthority(write ? "WRITE" : "READ"))));
                }
            }
            chain.doFilter(request, response);
        }
    }

    /** Logs every state-changing call with the authenticated principal ID, in either mode. */
    @Slf4j
    private static final class AuditFilter extends OncePerRequestFilter {
        @Override
        protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                        FilterChain chain) throws ServletException, IOException {
            try {
                chain.doFilter(request, response);
            } finally {
                if (!"GET".equals(request.getMethod())) {
                    var caller = SecurityContextHolder.getContext().getAuthentication();
                    LOG.info("caller={} method={} path={} status={}",
                            caller == null || caller instanceof AnonymousAuthenticationToken
                                    || !caller.isAuthenticated() ? "unauthenticated" : caller.getName(),
                            request.getMethod(), request.getRequestURI(), response.getStatus());
                }
            }
        }
    }
}