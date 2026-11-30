package net.talaatharb.expanse.persistence;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import net.talaatharb.expanse.application.ProjectAccess.Member;
import net.talaatharb.expanse.application.ProjectAccess.Role;
import net.talaatharb.expanse.application.ProjectAccess.Store;
import net.talaatharb.expanse.application.ProjectAccess.User;
import net.talaatharb.expanse.domain.DesignException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.JdbcTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Memberships in {@code project_members} and the user directory in {@code app_users}. Membership changes lock the
 * project row so concurrent edits cannot leave a project without an owner.
 */
public final class JdbcAccessStore implements Store {
    private static final String MEMBER_COLUMNS = "m.principal_id, u.name, u.email, m.role, m.granted_by, m.granted_at";

    private final JdbcTemplate jdbc;
    private final TransactionTemplate transaction;

    public JdbcAccessStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
        this.transaction = new TransactionTemplate(new JdbcTransactionManager(jdbc.getDataSource()));
    }

    @Override
    public Optional<Role> role(UUID projectId, String principalId) {
        return jdbc.query("SELECT role FROM project_members WHERE project_id = ? AND principal_id = ?",
                (rs, row) -> Role.valueOf(rs.getString(1)), projectId.toString(), principalId).stream().findFirst();
    }

    @Override
    public List<Member> members(UUID projectId) {
        return jdbc.query("SELECT " + MEMBER_COLUMNS + " FROM project_members m LEFT JOIN app_users u "
                        + "ON u.id = m.principal_id WHERE m.project_id = ? "
                        + "ORDER BY CASE m.role WHEN 'OWNER' THEN 0 WHEN 'EDITOR' THEN 1 ELSE 2 END, m.principal_id",
                (rs, row) -> member(rs), projectId.toString());
    }

    @Override
    public void grant(UUID projectId, String principalId, Role role, String grantedBy, Instant at) {
        String project = projectId.toString();
        transaction.executeWithoutResult(status -> {
            lock(project);
            var current = role(projectId, principalId);
            if (current.isPresent()) {
                if (current.get() == Role.OWNER && role != Role.OWNER) {
                    requireAnotherOwner(project);
                }
                jdbc.update("UPDATE project_members SET role = ?, granted_by = ?, granted_at = ? "
                        + "WHERE project_id = ? AND principal_id = ?", role.name(), grantedBy, time(at), project,
                        principalId);
            } else {
                jdbc.update("INSERT INTO project_members (project_id, principal_id, role, granted_by, granted_at) "
                        + "VALUES (?, ?, ?, ?, ?)", project, principalId, role.name(), grantedBy, time(at));
            }
        });
    }

    @Override
    public boolean revoke(UUID projectId, String principalId) {
        String project = projectId.toString();
        return Boolean.TRUE.equals(transaction.execute(status -> {
            lock(project);
            var current = role(projectId, principalId);
            if (current.isEmpty()) {
                return false;
            }
            if (current.get() == Role.OWNER) {
                requireAnotherOwner(project);
            }
            jdbc.update("DELETE FROM project_members WHERE project_id = ? AND principal_id = ?", project,
                    principalId);
            return true;
        }));
    }

    @Override
    public void remember(User user, String issuer, Instant at) {
        // Autocommit statements: a failed INSERT would abort an enclosing PostgreSQL transaction.
        int updated = jdbc.update("UPDATE app_users SET name = ?, email = ?, issuer = ?, last_seen = ? WHERE id = ?",
                user.name(), user.email(), issuer, time(at), user.id());
        if (updated == 0) {
            try {
                jdbc.update("INSERT INTO app_users (id, name, email, issuer, first_seen, last_seen) "
                        + "VALUES (?, ?, ?, ?, ?, ?)", user.id(), user.name(), user.email(), issuer, time(at), time(at));
            } catch (org.springframework.dao.DuplicateKeyException e) {
                // A concurrent first request of the same user inserted the row; it is fresh enough.
            }
        }
    }

    @Override
    public Optional<User> user(String id) {
        return jdbc.query("SELECT id, name, email FROM app_users WHERE id = ?", (rs, row) -> user(rs), id)
                .stream().findFirst();
    }

    @Override
    public List<User> searchUsers(String query, int limit) {
        String pattern = "%" + query.toLowerCase(Locale.ROOT).replace("\\", "\\\\").replace("%", "\\%")
                .replace("_", "\\_") + "%";
        return jdbc.query("SELECT id, name, email FROM app_users WHERE LOWER(name) LIKE ? ESCAPE '\\' "
                        + "OR LOWER(COALESCE(email, '')) LIKE ? ESCAPE '\\' OR LOWER(id) LIKE ? ESCAPE '\\' "
                        + "ORDER BY name, id LIMIT ?",
                (rs, row) -> user(rs), pattern, pattern, pattern, limit);
    }

    private void lock(String project) {
        if (jdbc.queryForList("SELECT id FROM projects WHERE id = ? FOR UPDATE", String.class, project).isEmpty()) {
            throw new DesignException("PROJECT_NOT_FOUND", "Project not found: " + project);
        }
    }

    private void requireAnotherOwner(String project) {
        Integer owners = jdbc.queryForObject("SELECT COUNT(*) FROM project_members WHERE project_id = ? "
                + "AND role = 'OWNER'", Integer.class, project);
        if (owners == null || owners < 2) {
            throw new DesignException("LAST_OWNER", "A project needs at least one owner; add another owner first");
        }
    }

    private static Member member(ResultSet rs) throws SQLException {
        String id = rs.getString(1);
        return new Member(new User(id, rs.getString(2), rs.getString(3)), Role.valueOf(rs.getString(4)),
                rs.getString(5), rs.getObject(6, OffsetDateTime.class).toInstant());
    }

    private static User user(ResultSet rs) throws SQLException {
        return new User(rs.getString(1), rs.getString(2), rs.getString(3));
    }

    static OffsetDateTime time(Instant at) {
        return at.atOffset(ZoneOffset.UTC);
    }
}
