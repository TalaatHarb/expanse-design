package net.talaatharb.expanse.application;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import lombok.extern.slf4j.Slf4j;
import net.talaatharb.expanse.domain.DesignException;

/**
 * Per-project authorization. When enabled (OAuth2 mode) nobody can see a project without a membership: creating or
 * importing a project makes the caller its {@link Role#OWNER}, and owners share it with users from the directory.
 * When disabled (token mode) every authenticated caller reaches every project and the membership tables are unused.
 *
 * <p>Callers without any membership get {@code PROJECT_NOT_FOUND}, so the existence of other users' projects does
 * not leak; members whose role is too low get {@code PROJECT_FORBIDDEN}. Callers with the {@link Caller#ADMIN}
 * permission act as owner of every project. The server-wide {@link Caller#WRITE} permission still caps every
 * project role: without it, transport rules reject state-changing requests before they arrive here.
 */
@Slf4j
public final class ProjectAccess {
    private static final Duration DIRECTORY_REFRESH = Duration.ofMinutes(10);
    private static final int USER_SEARCH_LIMIT = 20;

    public enum Role {
        VIEWER, EDITOR, OWNER;

        public boolean covers(Role minimum) {
            return compareTo(minimum) >= 0;
        }

        public static Role parse(String value) {
            try {
                return valueOf(value.trim().toUpperCase(Locale.ROOT));
            } catch (RuntimeException e) {
                throw new DesignException("INVALID_ROLE", "Role must be OWNER, EDITOR or VIEWER");
            }
        }
    }

    public record User(String id, String name, String email) {
        public User {
            Objects.requireNonNull(id, "User ID");
            name = name == null || name.isBlank() ? id : name;
            email = email == null || email.isBlank() ? null : email;
        }
    }

    public record Member(User user, Role role, String grantedBy, Instant grantedAt) {
    }

    /** Persistence port for memberships and the user directory. */
    public interface Store {
        Optional<Role> role(UUID projectId, String principalId);

        List<Member> members(UUID projectId);

        /**
         * Adds or changes a membership. Implementations lock the project and reject leaving it without an owner
         * ({@code LAST_OWNER}).
         */
        void grant(UUID projectId, String principalId, Role role, String grantedBy, Instant at);

        /** Removes a membership; same last-owner rule as {@link #grant}. Returns false if there was none. */
        boolean revoke(UUID projectId, String principalId);

        /** Inserts or refreshes a directory entry. */
        void remember(User user, String issuer, Instant at);

        Optional<User> user(String id);

        /** Case-insensitive match on ID, name or email. */
        List<User> searchUsers(String query, int limit);
    }

    private record Seen(User user, Instant at) {
    }

    private final boolean enabled;
    private final CurrentCaller callers;
    private final Store store;
    private final Map<String, Seen> seen = new ConcurrentHashMap<>();

    private ProjectAccess(boolean enabled, CurrentCaller callers, Store store) {
        this.enabled = enabled;
        this.callers = callers;
        this.store = store;
    }

    /** Token mode, tests and tools: no per-project restrictions. */
    public static ProjectAccess unrestricted() {
        return unrestricted(Optional::empty);
    }

    /** Token mode with a caller source for {@link #current()}. */
    public static ProjectAccess unrestricted(CurrentCaller callers) {
        return new ProjectAccess(false, Objects.requireNonNull(callers), null);
    }

    /** OAuth2 mode: projects are visible to members only. */
    public static ProjectAccess perProject(CurrentCaller callers, Store store) {
        return new ProjectAccess(true, Objects.requireNonNull(callers), Objects.requireNonNull(store));
    }

    public boolean enabled() {
        return enabled;
    }

    /** The authenticated caller; in enabled mode also records it in the user directory. */
    public Caller current() {
        Caller caller = callers.require();
        if (enabled) {
            remember(caller);
        }
        return caller;
    }

    /** The caller when there is one (for attribution); never fails and never touches the directory. */
    public Optional<Caller> caller() {
        return callers.get();
    }

    /** Fails unless the caller holds at least {@code minimum} on the project. */
    public void require(UUID projectId, Role minimum) {
        if (!enabled) {
            return;
        }
        Caller caller = current();
        if (caller.isAdmin()) {
            return;
        }
        Role role = store.role(projectId, caller.id()).orElseThrow(() ->
                new DesignException("PROJECT_NOT_FOUND", "Project not found: " + projectId));
        if (!role.covers(minimum)) {
            throw new DesignException("PROJECT_FORBIDDEN", "This project is shared with you as "
                    + role.name().toLowerCase(Locale.ROOT) + "; " + minimum.name().toLowerCase(Locale.ROOT)
                    + " access is required");
        }
    }

    public boolean canRead(UUID projectId) {
        try {
            require(projectId, Role.VIEWER);
            return true;
        } catch (DesignException e) {
            return false;
        }
    }

    /** Principal whose memberships limit project listings; empty when every project is visible. */
    public Optional<String> listScope() {
        if (!enabled) {
            return Optional.empty();
        }
        Caller caller = current();
        return caller.isAdmin() ? Optional.empty() : Optional.of(caller.id());
    }

    /** Owner to record for a newly created project, or null when authorization is disabled. */
    public String newOwner() {
        return enabled ? current().id() : null;
    }

    public List<Member> members(UUID projectId) {
        if (!enabled) {
            return List.of();
        }
        require(projectId, Role.VIEWER);
        return store.members(projectId);
    }

    /** Adds a directory user to the project or changes their role; owners only. */
    public List<Member> grant(UUID projectId, String principalId, Role role) {
        requireEnabled();
        require(projectId, Role.OWNER);
        Objects.requireNonNull(role, "Role");
        String id = principalId == null ? "" : principalId.trim();
        if (store.user(id).isEmpty()) {
            throw new DesignException("USER_NOT_FOUND",
                    "Unknown user '" + id + "'; they must sign in to this server once before they can be added");
        }
        Caller caller = current();
        store.grant(projectId, id, role, caller.id(), Instant.now());
        LOG.info("action=project.member_grant project={} principal={} role={} by={} outcome=success", projectId, id,
                role, caller.id());
        return store.members(projectId);
    }

    /** Removes a member; owners may remove anyone, every member may remove themselves. */
    public List<Member> revoke(UUID projectId, String principalId) {
        requireEnabled();
        String id = principalId == null ? "" : principalId.trim();
        Caller caller = current();
        require(projectId, id.equals(caller.id()) ? Role.VIEWER : Role.OWNER);
        if (!store.revoke(projectId, id)) {
            throw new DesignException("MEMBER_NOT_FOUND", "'" + id + "' is not a member of this project");
        }
        LOG.info("action=project.member_revoke project={} principal={} by={} outcome=success", projectId, id,
                caller.id());
        return id.equals(caller.id()) && !caller.isAdmin() ? List.of() : store.members(projectId);
    }

    /** Directory search for sharing; needs at least two characters so the directory cannot be dumped at once. */
    public List<User> users(String query) {
        if (!enabled) {
            return List.of();
        }
        current();
        String text = query == null ? "" : query.trim();
        if (text.length() < 2) {
            throw new DesignException("INVALID_QUERY", "Type at least two characters to search users");
        }
        return store.searchUsers(text, USER_SEARCH_LIMIT);
    }

    private void requireEnabled() {
        if (!enabled) {
            throw new DesignException("AUTHORIZATION_DISABLED",
                    "Project sharing is only available in OAuth2 mode; in token mode every caller sees every project");
        }
    }

    private void remember(Caller caller) {
        User user = new User(caller.id(), caller.name(), caller.email());
        Instant now = Instant.now();
        Seen last = seen.get(caller.id());
        if (last != null && last.user().equals(user) && last.at().plus(DIRECTORY_REFRESH).isAfter(now)) {
            return;
        }
        store.remember(user, caller.issuer(), now);
        seen.put(caller.id(), new Seen(user, now));
    }
}
