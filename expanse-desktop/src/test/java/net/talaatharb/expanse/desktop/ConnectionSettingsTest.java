package net.talaatharb.expanse.desktop;

import static org.assertj.core.api.Assertions.assertThat;

import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.StandardEnvironment;

class ConnectionSettingsTest {
    private static final String TOKEN = "remote-owner-0123456789012345678901234567";

    @Test
    void settingsRoundTripAndOnlyReplaceDefaults(@TempDir Path dir) throws Exception {
        Path file = dir.resolve("nested").resolve("settings.properties");
        DesktopSettings.write(file, new DesktopSettings.Values("remote", " https://eda.example.com ", TOKEN, ""));
        assertThat(DesktopSettings.read(file))
                .isEqualTo(new DesktopSettings.Values("remote", "https://eda.example.com", TOKEN, ""));
        assertThat(Files.readString(file)).doesNotContain("expanse.data-dir");

        var environment = new StandardEnvironment();
        environment.getPropertySources().addFirst(new MapPropertySource("commandLineArgs",
                Map.of("expanse.settings-file", file.toString(), "expanse.server-url", "https://override.example.com")));
        DesktopSettings.load(environment);
        var effective = DesktopSettings.effective(environment);
        assertThat(effective.mode()).isEqualTo("remote");
        assertThat(effective.apiToken()).isEqualTo(TOKEN);
        assertThat(effective.serverUrl()).isEqualTo("https://override.example.com");
        assertThat(effective.collaboration()).as("always on for remote servers").isTrue();
    }

    @Test
    void collaborationIsOptInForLocalMode(@TempDir Path dir) throws Exception {
        Path file = dir.resolve("settings.properties");
        var local = new DesktopSettings.Values("local", null, null, null);
        assertThat(local.collaboration()).isFalse();
        DesktopSettings.write(file, local);
        assertThat(Files.readString(file)).doesNotContain(DesktopSettings.LOCAL_COLLABORATION);
        var enabled = new DesktopSettings.Values("local", null, null, null, null, null, null, true);
        DesktopSettings.write(file, enabled);
        assertThat(DesktopSettings.read(file)).isEqualTo(enabled);
        assertThat(enabled.collaboration()).isTrue();
    }

    @Test
    void validationMirrorsWhatTheConnectorAndLocalServerAccept() {
        assertThat(DesktopSettings.validate(new DesktopSettings.Values(null, null, null, null))).isNull();
        assertThat(DesktopSettings.validate(new DesktopSettings.Values("local", "http://localhost:8765", "", "")))
                .contains("127.0.0.1");
        assertThat(DesktopSettings.validate(new DesktopSettings.Values("remote", "https://eda.example.com", "", "")))
                .contains("token");
        assertThat(DesktopSettings.validate(new DesktopSettings.Values("remote", "http://eda.example.com", TOKEN, "")))
                .contains("HTTPS");
        assertThat(DesktopSettings.validate(new DesktopSettings.Values("remote", "https://eda.example.com/api", TOKEN,
                ""))).contains("without a path");
        assertThat(DesktopSettings.validate(new DesktopSettings.Values("remote", "https://eda.example.com", "short",
                ""))).contains("32");
        assertThat(DesktopSettings.validate(new DesktopSettings.Values("remote", "https://eda.example.com:8443", TOKEN,
                ""))).isNull();
    }

    @Test
    void openIdConnectSignInNeedsASecureIssuerAndOnlyAppliesToRemoteServers(@TempDir Path dir) throws Exception {
        var oidc = new DesktopSettings.Values("remote", "https://eda.example.com", "", "", "oidc-login",
                "https://idp.example.com/realms/expanse", null);
        assertThat(DesktopSettings.validate(oidc)).as("no static token needed").isNull();
        assertThat(oidc.clientId()).isEqualTo("expanse-desktop");
        assertThat(DesktopSettings.validate(new DesktopSettings.Values("remote", "https://eda.example.com", "", "",
                "oidc-login", "", null))).contains("issuer");
        assertThat(DesktopSettings.validate(new DesktopSettings.Values("remote", "https://eda.example.com", "", "",
                "oidc-login", "http://idp.example.com/realms/expanse", null))).contains("HTTPS");
        assertThat(DesktopSettings.validate(new DesktopSettings.Values("remote", "http://127.0.0.1:8765", "", "",
                "oidc-login", "http://localhost:8081/realms/expanse", null))).isNull();
        assertThat(DesktopSettings.validate(new DesktopSettings.Values("local", null, "", "", "oidc-login",
                "https://idp.example.com/realms/expanse", null))).contains("Local mode always uses");

        Path file = dir.resolve("settings.properties");
        DesktopSettings.write(file, oidc);
        assertThat(DesktopSettings.read(file)).isEqualTo(oidc);
        assertThat(Files.readString(file)).contains("expanse.auth.mode=oidc-login").doesNotContain("client-id");

        // An inherited EXPANSE_AUTH_MODE (for example for the MCP bridge) must not switch the local desktop to OIDC.
        var environment = new StandardEnvironment();
        environment.getPropertySources().addFirst(new MapPropertySource("commandLineArgs", Map.of(
                "expanse.mode", "local", "expanse.auth.mode", "oidc-login", "expanse.data-dir", dir.toString())));
        LocalServer.provisionToken(environment);
        assertThat(environment.getProperty("expanse.auth.mode")).isEqualTo("token");
        assertThat(environment.getProperty("expanse.api-token")).hasSizeGreaterThanOrEqualTo(32);
    }

    @Test
    void healthDistinguishesUpDegradedAndUnreachable() throws Exception {
        String[] reply = {"200", "{\"status\":\"UP\",\"groups\":[\"liveness\"]}"};
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/actuator/health", exchange -> {
            byte[] body = reply[1].getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(Integer.parseInt(reply[0]), body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();
        int closedPort;
        try (var socket = new ServerSocket(0)) {
            closedPort = socket.getLocalPort();
        }
        try (var monitor = new HealthMonitor()) {
            String url = "http://127.0.0.1:" + server.getAddress().getPort() + "/";
            assertThat(monitor.check(url)).isEqualTo(new HealthMonitor.Health(HealthMonitor.Status.UP, "UP"));
            reply[0] = "503";
            reply[1] = "{\"status\":\"DOWN\"}";
            assertThat(monitor.check(url)).isEqualTo(new HealthMonitor.Health(HealthMonitor.Status.DEGRADED, "DOWN"));
            reply[0] = "404";
            reply[1] = "<html>not found</html>";
            assertThat(monitor.check(url)).isEqualTo(new HealthMonitor.Health(HealthMonitor.Status.DEGRADED, "HTTP 404"));
            assertThat(monitor.check("http://127.0.0.1:" + closedPort).status())
                    .isEqualTo(HealthMonitor.Status.UNREACHABLE);
        } finally {
            server.stop(0);
        }
    }
}
