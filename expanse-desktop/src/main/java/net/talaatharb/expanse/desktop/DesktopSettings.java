package net.talaatharb.expanse.desktop;

import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.net.URI;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Properties;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.Environment;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.StandardEnvironment;

/**
 * Connection settings edited in File > Settings and stored in {@code ~/.expanse-design/settings.properties}
 * (override the location with {@code expanse.settings-file}). The file sits below command-line options, system
 * properties and environment variables, so scripted launches keep working unchanged.
 */
final class DesktopSettings {
    static final String MODE = "expanse.mode";
    static final String SERVER_URL = "expanse.server-url";
    static final String API_TOKEN = "expanse.api-token";
    static final String DATA_DIR = "expanse.data-dir";
    static final String AUTH_MODE = "expanse.auth.mode";
    static final String ISSUER = "expanse.auth.issuer-uri";
    static final String CLIENT_ID = "expanse.auth.client-id";
    /** Comments, presence and activity in local mode (always on in remote mode). */
    static final String LOCAL_COLLABORATION = "expanse.collaboration.local";
    static final String TOKEN_AUTH = "token";
    static final String OIDC_LOGIN = "oidc-login";
    static final String DEFAULT_CLIENT_ID = "expanse-desktop";
    static final String DEFAULT_URL = "http://127.0.0.1:8765";

    private DesktopSettings() {
    }

    /**
     * Blank token or data directory means "use the default" (a generated local token, ~/.expanse-design).
     * {@code authMode} is {@code token} (static API token) or {@code oidc-login} (browser sign-in at
     * {@code issuerUri} as {@code clientId}); local mode always uses the generated token.
     * {@code localCollaboration} shows comments, presence and project activity in local mode too.
     */
    record Values(String mode, String serverUrl, String apiToken, String dataDir, String authMode, String issuerUri,
                  String clientId, boolean localCollaboration) {
        Values {
            mode = blank(mode) ? "local" : mode.strip();
            serverUrl = blank(serverUrl) ? DEFAULT_URL : serverUrl.strip();
            apiToken = apiToken == null ? "" : apiToken.strip();
            dataDir = dataDir == null ? "" : dataDir.strip();
            authMode = blank(authMode) ? TOKEN_AUTH : authMode.strip();
            issuerUri = issuerUri == null ? "" : issuerUri.strip();
            clientId = blank(clientId) ? DEFAULT_CLIENT_ID : clientId.strip();
        }

        Values(String mode, String serverUrl, String apiToken, String dataDir, String authMode, String issuerUri,
               String clientId) {
            this(mode, serverUrl, apiToken, dataDir, authMode, issuerUri, clientId, false);
        }

        Values(String mode, String serverUrl, String apiToken, String dataDir) {
            this(mode, serverUrl, apiToken, dataDir, null, null, null);
        }

        /** Whether the collaboration features (comments, presence, activity) are shown. */
        boolean collaboration() {
            return "remote".equals(mode) || localCollaboration;
        }

        Map<String, Object> properties() {
            Map<String, Object> map = new LinkedHashMap<>();
            map.put(MODE, mode);
            map.put(SERVER_URL, serverUrl);
            if (!apiToken.isEmpty()) {
                map.put(API_TOKEN, apiToken);
            }
            if (!dataDir.isEmpty()) {
                map.put(DATA_DIR, dataDir);
            }
            map.put(AUTH_MODE, authMode);
            if (!issuerUri.isEmpty()) {
                map.put(ISSUER, issuerUri);
            }
            if (!clientId.equals(DEFAULT_CLIENT_ID)) {
                map.put(CLIENT_ID, clientId);
            }
            if (localCollaboration) {
                map.put(LOCAL_COLLABORATION, "true");
            }
            return map;
        }
    }

    static Path file(Environment environment) {
        String configured = environment.getProperty("expanse.settings-file");
        return blank(configured) ? Path.of(System.getProperty("user.home"), ".expanse-design", "settings.properties")
                : Path.of(configured).toAbsolutePath();
    }

    /** The values in effect, whichever source (command line, environment, settings file) supplied them. */
    static Values effective(Environment environment) {
        return new Values(environment.getProperty(MODE), environment.getProperty(SERVER_URL),
                environment.getProperty(API_TOKEN, environment.getProperty("EXPANSE_API_TOKEN", "")),
                environment.getProperty(DATA_DIR, environment.getProperty("EXPANSE_DATA_DIR", "")),
                environment.getProperty(AUTH_MODE, environment.getProperty("EXPANSE_AUTH_MODE", "")),
                environment.getProperty(ISSUER, environment.getProperty("EXPANSE_AUTH_ISSUER_URI", "")),
                environment.getProperty(CLIENT_ID, environment.getProperty("EXPANSE_AUTH_CLIENT_ID", "")),
                Boolean.parseBoolean(environment.getProperty(LOCAL_COLLABORATION,
                        environment.getProperty("EXPANSE_COLLABORATION_LOCAL", "false")).strip()));
    }

    /** Adds the settings file just below the environment variables, so it only replaces built-in defaults. */
    static void load(ConfigurableEnvironment environment) {
        Path file = file(environment);
        if (!Files.isRegularFile(file)) {
            return;
        }
        var source = new MapPropertySource("expanse-settings", read(file).properties());
        var sources = environment.getPropertySources();
        if (sources.contains(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME)) {
            sources.addAfter(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME, source);
        } else {
            sources.addLast(source);
        }
    }

    static Values read(Path file) {
        var properties = new Properties();
        try (Reader reader = Files.newBufferedReader(file)) {
            properties.load(reader);
        } catch (IOException e) {
            throw new IllegalStateException("Cannot read the settings file " + file, e);
        }
        return new Values(properties.getProperty(MODE), properties.getProperty(SERVER_URL),
                properties.getProperty(API_TOKEN), properties.getProperty(DATA_DIR), properties.getProperty(AUTH_MODE),
                properties.getProperty(ISSUER), properties.getProperty(CLIENT_ID),
                Boolean.parseBoolean(properties.getProperty(LOCAL_COLLABORATION, "false").strip()));
    }

    /** Writes atomically; the file may hold a token, so it is owner-only where the file system supports it. */
    static void write(Path file, Values values) throws IOException {
        var properties = new Properties();
        values.properties().forEach((key, value) -> properties.setProperty(key, value.toString()));
        Path directory = file.toAbsolutePath().getParent();
        Files.createDirectories(directory);
        Path temp = Files.createTempFile(directory, "settings", ".tmp");
        try {
            if (FileSystems.getDefault().supportedFileAttributeViews().contains("posix")) {
                Files.setPosixFilePermissions(temp, PosixFilePermissions.fromString("rw-------"));
            }
            try (Writer writer = Files.newBufferedWriter(temp)) {
                properties.store(writer, "Expanse Design connection settings (File > Settings)");
            }
            try {
                Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            Files.deleteIfExists(temp);
        }
    }

    /** Returns a problem description, or null when the desktop can connect with these values. */
    static String validate(Values values) {
        URI uri;
        try {
            uri = URI.create(values.serverUrl());
        } catch (IllegalArgumentException e) {
            return "The server URL is not a valid URL";
        }
        boolean emptyPath = uri.getPath() == null || uri.getPath().isEmpty() || "/".equals(uri.getPath());
        if (uri.getHost() == null || uri.getUserInfo() != null || uri.getQuery() != null || uri.getFragment() != null
                || !emptyPath) {
            return "Use a server URL of the form scheme://host:port without a path";
        }
        if (!values.apiToken().isEmpty() && (values.apiToken().length() < 32
                || !values.apiToken().matches("[A-Za-z0-9._~-]+"))) {
            return "The API token must be at least 32 URL-safe characters";
        }
        switch (values.mode()) {
            case "local" -> {
                if (!"http".equals(uri.getScheme()) || !"127.0.0.1".equals(uri.getHost()) || uri.getPort() < 1) {
                    return "Local mode runs the server on this computer: use http://127.0.0.1:<port>";
                }
                if (!TOKEN_AUTH.equals(values.authMode())) {
                    return "Local mode always uses the generated API token; choose remote mode for OpenID Connect";
                }
            }
            case "remote" -> {
                boolean loopback = "127.0.0.1".equals(uri.getHost()) || "localhost".equals(uri.getHost())
                        || "[::1]".equals(uri.getHost());
                if (!"https".equals(uri.getScheme()) && !("http".equals(uri.getScheme()) && loopback)) {
                    return "Use HTTPS for remote servers; HTTP is allowed only on loopback";
                }
                switch (values.authMode()) {
                    case TOKEN_AUTH -> {
                        if (values.apiToken().isEmpty()) {
                            return "Remote mode needs the server's API token (owner token to edit, reader token to view)";
                        }
                    }
                    case OIDC_LOGIN -> {
                        String problem = issuerProblem(values.issuerUri());
                        if (problem != null) {
                            return problem;
                        }
                    }
                    default -> {
                        return "Sign-in must be token or oidc-login";
                    }
                }
            }
            default -> {
                return "Mode must be local or remote";
            }
        }
        return null;
    }

    private static String issuerProblem(String issuer) {
        if (issuer.isEmpty()) {
            return "OpenID Connect sign-in needs the identity provider's issuer URL";
        }
        URI uri;
        try {
            uri = URI.create(issuer);
        } catch (IllegalArgumentException e) {
            return "The issuer URL is not a valid URL";
        }
        boolean loopback = "127.0.0.1".equals(uri.getHost()) || "localhost".equals(uri.getHost())
                || "[::1]".equals(uri.getHost());
        if (uri.getHost() == null || uri.getUserInfo() != null || uri.getQuery() != null || uri.getFragment() != null
                || !"https".equals(uri.getScheme()) && !("http".equals(uri.getScheme()) && loopback)) {
            return "Use an HTTPS issuer URL (HTTP is allowed only on loopback), e.g. https://idp.example.com/realms/expanse";
        }
        return null;
    }

    private static boolean blank(String value) {
        return value == null || value.isBlank();
    }
}
