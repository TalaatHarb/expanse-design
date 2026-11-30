package net.talaatharb.expanse.application;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import net.talaatharb.expanse.domain.Design;
import net.talaatharb.expanse.dto.ApiModels.PresenceView;
import net.talaatharb.expanse.dto.ApiModels.PresentUser;

/**
 * Who has a project open, from client heartbeats kept in memory (lost on restart, which only means clients
 * reappear with their next heartbeat). A client counts as present until {@link #TIMEOUT} after its last heartbeat;
 * the response also carries the project's revision so clients notice edits made elsewhere.
 */
public final class PresenceService {
    public static final Duration TIMEOUT = Duration.ofSeconds(30);
    static final int MAX_CLIENTS_PER_PROJECT = 200;

    private record Entry(String principalId, String name, Instant since, Instant lastSeen) {
    }

    private final ProjectRepository projects;
    private final ProjectAccess access;
    private final Clock clock;
    /** project -> (principal + client) -> entry. */
    private final Map<UUID, Map<String, Entry>> present = new ConcurrentHashMap<>();

    public PresenceService(ProjectRepository projects, ProjectAccess access, Clock clock) {
        this.projects = projects;
        this.access = access;
        this.clock = clock;
    }

    /** Marks the caller's client as present and returns everyone present. */
    public PresenceView heartbeat(UUID projectId, String clientId) {
        access.require(projectId, ProjectAccess.Role.VIEWER);
        long revision = projects.currentRevision(projectId);
        Caller caller = access.current();
        String client = client(clientId);
        Instant now = clock.instant();
        // dropping stale clients of every project keeps memory bounded by the clients seen in the last TIMEOUT
        present.forEach((id, map) -> prune(map, now));
        present.entrySet().removeIf(e -> e.getValue().isEmpty() && !e.getKey().equals(projectId));
        var clients = present.computeIfAbsent(projectId, id -> new ConcurrentHashMap<>());
        String key = caller.id() + "\n" + client;
        Design.require(clients.containsKey(key) || clients.size() < MAX_CLIENTS_PER_PROJECT,
                "Too many clients have this project open");
        clients.compute(key, (k, old) -> new Entry(caller.id(), caller.name(), old == null ? now : old.since(), now));
        return view(projectId, revision, clients);
    }

    /** Who has the project open, without registering the caller. */
    public PresenceView get(UUID projectId) {
        access.require(projectId, ProjectAccess.Role.VIEWER);
        long revision = projects.currentRevision(projectId);
        var clients = present.getOrDefault(projectId, Map.of());
        if (!clients.isEmpty()) {
            prune(clients, clock.instant());
        }
        return view(projectId, revision, clients);
    }

    /** The client closed the project. */
    public void leave(UUID projectId, String clientId) {
        Caller caller = access.current();
        var clients = present.get(projectId);
        if (clients != null) {
            clients.remove(caller.id() + "\n" + client(clientId));
            present.computeIfPresent(projectId, (id, map) -> map.isEmpty() ? null : map);
        }
    }

    private void prune(Map<String, Entry> clients, Instant now) {
        clients.values().removeIf(e -> e.lastSeen().plus(TIMEOUT).isBefore(now));
    }

    private static PresenceView view(UUID projectId, long revision, Map<String, Entry> clients) {
        var users = new LinkedHashMap<String, PresentUser>();
        for (Entry e : new ArrayList<>(clients.values())) {
            users.merge(e.principalId(), new PresentUser(e.principalId(), e.name(), 1, e.since()),
                    (a, b) -> new PresentUser(a.principalId(), a.name(), a.clients() + 1,
                            a.since().isBefore(b.since()) ? a.since() : b.since()));
        }
        List<PresentUser> list = new ArrayList<>(users.values());
        list.sort(Comparator.comparing(PresentUser::since).thenComparing(PresentUser::principalId));
        return new PresenceView(projectId, revision, List.copyOf(list));
    }

    private static String client(String clientId) {
        String client = clientId == null ? "" : clientId.strip();
        Design.require(client.matches("[A-Za-z0-9._-]{1,64}"), "clientId must be 1-64 letters, digits, '.', '_' or '-'");
        return client;
    }
}
