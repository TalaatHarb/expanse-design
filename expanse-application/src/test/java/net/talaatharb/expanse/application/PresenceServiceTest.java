package net.talaatharb.expanse.application;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import net.talaatharb.expanse.domain.DesignException;
import net.talaatharb.expanse.dto.ApiModels.PresentUser;
import org.junit.jupiter.api.Test;

class PresenceServiceTest {
    private final AtomicReference<Instant> now = new AtomicReference<>(Instant.parse("2026-01-01T00:00:00Z"));
    private final AtomicReference<Caller> caller = new AtomicReference<>();
    private final UUID project = UUID.randomUUID();
    private final PresenceService presence;

    PresenceServiceTest() {
        var projects = mock(ProjectRepository.class);
        when(projects.currentRevision(project)).thenReturn(4L);
        var clock = new Clock() {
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
                return now.get();
            }
        };
        presence = new PresenceService(projects, ProjectAccess.unrestricted(() -> Optional.ofNullable(caller.get())),
                clock);
    }

    @Test
    void clientsAreGroupedPerUserAndExpireWithoutHeartbeats() {
        as("alice");
        presence.heartbeat(project, "desktop-1");
        now.set(now.get().plusSeconds(5));
        presence.heartbeat(project, "mcp-1");
        as("bob");
        var view = presence.heartbeat(project, "desktop-2");
        assertThat(view.revision()).isEqualTo(4);
        assertThat(view.users()).extracting(PresentUser::principalId, PresentUser::clients)
                .containsExactly(tuple("alice", 2), tuple("bob", 1));

        now.set(now.get().plus(PresenceService.TIMEOUT).plus(Duration.ofSeconds(1)));
        as("alice");
        presence.heartbeat(project, "mcp-1");
        assertThat(presence.get(project).users()).extracting(PresentUser::principalId, PresentUser::clients)
                .containsExactly(tuple("alice", 1));

        presence.leave(project, "mcp-1");
        assertThat(presence.get(project).users()).isEmpty();
        assertThatThrownBy(() -> presence.heartbeat(project, "no spaces"))
                .isInstanceOf(DesignException.class);
    }

    private void as(String id) {
        caller.set(new Caller(id, id, null, "token", null, Set.of(Caller.READ)));
    }
}
