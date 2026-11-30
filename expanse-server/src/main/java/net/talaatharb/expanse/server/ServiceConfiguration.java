package net.talaatharb.expanse.server;

import java.util.Locale;
import java.time.Clock;
import net.talaatharb.expanse.application.CommentService;
import net.talaatharb.expanse.application.CurrentCaller;
import net.talaatharb.expanse.application.PresenceService;
import net.talaatharb.expanse.application.LiveSimulationService;
import net.talaatharb.expanse.application.ProjectAccess;
import net.talaatharb.expanse.application.ProjectJson;
import net.talaatharb.expanse.application.ProjectRepository;
import net.talaatharb.expanse.application.ProjectService;
import net.talaatharb.expanse.library.ComponentLibrary;
import net.talaatharb.expanse.persistence.JdbcAccessStore;
import net.talaatharb.expanse.persistence.JdbcCommentStore;
import net.talaatharb.expanse.persistence.JdbcProjectRepository;
import net.talaatharb.expanse.schematic.SchematicEditor;
import net.talaatharb.expanse.validation.DesignValidator;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;

@Configuration(proxyBeanMethods = false)
public class ServiceConfiguration {
    @Bean
    ProjectJson projectJson() {
        return new ProjectJson();
    }

    @Bean
    ProjectRepository projectRepository(JdbcTemplate jdbc, ProjectJson json) {
        return new JdbcProjectRepository(jdbc, json);
    }

    /** Projects are private to their members in OAuth2 mode; token mode keeps a single trusted owner. */
    @Bean
    ProjectAccess projectAccess(@Value("${expanse.security.mode:${EXPANSE_SECURITY_MODE:token}}") String mode,
                                CurrentCaller callers, JdbcTemplate jdbc) {
        return "oauth2".equals(mode.trim().toLowerCase(Locale.ROOT))
                ? ProjectAccess.perProject(callers, new JdbcAccessStore(jdbc))
                : ProjectAccess.unrestricted(callers);
    }

    @Bean
    ProjectService projectService(ProjectRepository repository, ProjectJson json, ProjectAccess access) {
        return new ProjectService(repository, json, new ComponentLibrary(), new SchematicEditor(),
                new DesignValidator(), access);
    }

    @Bean
    CommentService commentService(ProjectRepository repository, ProjectAccess access, JdbcTemplate jdbc) {
        return new CommentService(repository, access, new JdbcCommentStore(jdbc), Clock.systemUTC());
    }

    @Bean
    PresenceService presenceService(ProjectRepository repository, ProjectAccess access) {
        return new PresenceService(repository, access, Clock.systemUTC());
    }

    /** Live simulation sessions advanced by a ~30 Hz server loop; clients poll for frames. */
    @Bean(destroyMethod = "close")
    LiveSimulationService liveSimulationService(ProjectRepository repository, ProjectAccess access,
                                                @Value("${expanse.live.tick-millis:33}") long tickMillis) {
        return new LiveSimulationService(repository, access, tickMillis);
    }

    /** Fills an empty project store with the built-in samples on first start (disable with expanse.samples.seed). */
    @Bean
    @ConditionalOnProperty(name = "expanse.samples.seed", havingValue = "true", matchIfMissing = true)
    ApplicationRunner sampleSeeder(ProjectService service) {
        return args -> service.seedSamples();
    }
}
