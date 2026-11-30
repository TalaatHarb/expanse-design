package net.talaatharb.expanse.persistence;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import net.talaatharb.expanse.application.ProjectJson;
import net.talaatharb.expanse.application.ProjectRepository;
import net.talaatharb.expanse.domain.Design.Project;
import net.talaatharb.expanse.domain.DesignException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.JdbcTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Stores the latest document of each project in {@code projects} and a bounded revision history in
 * {@code project_revisions}. Writes to both tables happen in one transaction.
 */
public final class JdbcProjectRepository implements ProjectRepository {
    private final JdbcTemplate jdbc;
    private final ProjectJson json;
    private final TransactionTemplate transaction;

    public JdbcProjectRepository(JdbcTemplate jdbc, ProjectJson json) {
        this.jdbc = jdbc;
        this.json = json;
        this.transaction = new TransactionTemplate(new JdbcTransactionManager(jdbc.getDataSource()));
    }

    @Override
    public Project get(UUID id) {
        var projects = jdbc.query("SELECT document FROM projects WHERE id = ?",
                (rs, row) -> json.read(rs.getString(1)), id.toString());
        if (projects.isEmpty()) {
            throw new DesignException("PROJECT_NOT_FOUND", "Project not found: " + id);
        }
        return projects.getFirst();
    }

    @Override
    public List<Project> list(int offset, int limit, String memberId) {
        if (memberId == null) {
            return list(offset, limit);
        }
        return jdbc.query("SELECT p.document FROM projects p JOIN project_members m ON m.project_id = p.id "
                        + "WHERE m.principal_id = ? ORDER BY p.id LIMIT ? OFFSET ?",
                (rs, row) -> json.read(rs.getString(1)), memberId, limit, offset);
    }

    @Override
    public List<Project> list(int offset, int limit) {
        return jdbc.query("SELECT document FROM projects ORDER BY id LIMIT ? OFFSET ?",
                (rs, row) -> json.read(rs.getString(1)), limit, offset);
    }

    @Override
    public void insert(Project project) {
        insert(project, null);
    }

    @Override
    public void insert(Project project, String ownerId) {
        insert(project, ownerId, null);
    }

    @Override
    public void insert(Project project, String ownerId, Change change) {
        String document = json.write(project);
        try {
            transaction.executeWithoutResult(status -> {
                jdbc.update("INSERT INTO projects (id, revision, name, document) VALUES (?, ?, ?, ?)",
                        project.id().toString(), project.revision(), project.name(), document);
                record(project.id(), project.revision(), document, History.NONE);
                if (ownerId != null) {
                    jdbc.update("INSERT INTO project_members (project_id, principal_id, role, granted_by, granted_at) "
                                    + "VALUES (?, ?, 'OWNER', ?, ?)", project.id().toString(), ownerId, ownerId,
                            JdbcAccessStore.time(java.time.Instant.now()));
                }
                attribute(project.id(), project.revision(), change);
            });
        } catch (DuplicateKeyException e) {
            throw new DesignException("PROJECT_EXISTS", "Import cannot overwrite an existing project: " + project.id());
        }
    }

    @Override
    public void replace(Project project, long expectedRevision, History history) {
        replace(project, expectedRevision, history, null);
    }

    @Override
    public void replace(Project project, long expectedRevision, History history, Change change) {
        String document = json.write(project);
        String id = project.id().toString();
        boolean updated = Boolean.TRUE.equals(transaction.execute(status -> {
            // Projects stored before history existed get their current revision recorded so it can be undone to.
            jdbc.update("INSERT INTO project_revisions (project_id, revision, document, undo_to, redo_to) "
                            + "SELECT id, revision, document, NULL, NULL FROM projects p WHERE id = ? AND revision = ? "
                            + "AND NOT EXISTS (SELECT 1 FROM project_revisions r WHERE r.project_id = p.id "
                            + "AND r.revision = p.revision)", id, expectedRevision);
            int rows = jdbc.update("UPDATE projects SET revision = ?, name = ?, document = ? WHERE id = ? AND revision = ?",
                    project.revision(), project.name(), document, id, expectedRevision);
            if (rows != 1) {
                status.setRollbackOnly();
                return false;
            }
            jdbc.update("DELETE FROM project_revisions WHERE project_id = ? AND revision >= ?", id, project.revision());
            record(project.id(), project.revision(), document, history);
            jdbc.update("DELETE FROM project_revisions WHERE project_id = ? AND revision <= ?", id,
                    project.revision() - HISTORY_LIMIT);
            attribute(project.id(), project.revision(), change);
            return true;
        }));
        if (!updated) {
            throw new DesignException("REVISION_CONFLICT", "The project changed; refresh before editing",
                    get(project.id()).revision());
        }
    }

    @Override
    public Optional<StoredRevision> revision(UUID id, long revision) {
        return jdbc.query("SELECT document, undo_to, redo_to FROM project_revisions WHERE project_id = ? AND revision = ?",
                (rs, row) -> new StoredRevision(json.read(rs.getString(1)),
                        new History(rs.getObject(2, Long.class), rs.getObject(3, Long.class))),
                id.toString(), revision).stream().findFirst();
    }

    @Override
    public List<Activity> activity(UUID id, int limit) {
        return jdbc.query("SELECT revision, author_id, author_name, summary, created_at FROM project_activity "
                        + "WHERE project_id = ? ORDER BY revision DESC LIMIT ?",
                (rs, row) -> new Activity(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getString(4),
                        rs.getObject(5, java.time.OffsetDateTime.class).toInstant()), id.toString(), limit);
    }

    @Override
    public long currentRevision(UUID id) {
        var revisions = jdbc.queryForList("SELECT revision FROM projects WHERE id = ?", Long.class, id.toString());
        if (revisions.isEmpty()) {
            throw new DesignException("PROJECT_NOT_FOUND", "Project not found: " + id);
        }
        return revisions.getFirst();
    }

    @Override
    public void delete(UUID id, long expectedRevision) {
        int deleted = jdbc.update("DELETE FROM projects WHERE id = ? AND revision = ?", id.toString(), expectedRevision);
        if (deleted != 1) {
            throw new DesignException("REVISION_CONFLICT", "The project changed; refresh before deleting",
                    get(id).revision());
        }
    }

    private void attribute(UUID id, long revision, Change change) {
        if (change != null) {
            jdbc.update("INSERT INTO project_activity (project_id, revision, author_id, author_name, summary, created_at) "
                            + "VALUES (?, ?, ?, ?, ?, ?)", id.toString(), revision, truncate(change.authorId(), 255),
                    truncate(change.authorName(), 255), change.summary(), JdbcAccessStore.time(java.time.Instant.now()));
        }
    }

    static String truncate(String value, int max) {
        return value == null || value.length() <= max ? value : value.substring(0, max);
    }

    private void record(UUID id, long revision, String document, History history) {
        jdbc.update("INSERT INTO project_revisions (project_id, revision, document, undo_to, redo_to) "
                + "VALUES (?, ?, ?, ?, ?)", id.toString(), revision, document, history.undoTo(), history.redoTo());
    }
}
