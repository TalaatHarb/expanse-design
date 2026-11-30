package net.talaatharb.expanse.persistence;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import net.talaatharb.expanse.application.CommentService;
import net.talaatharb.expanse.dto.ApiModels.CommentView;
import org.springframework.jdbc.core.JdbcTemplate;

/** Stores review comments in {@code project_comments}; replies cascade with their root and the project. */
public final class JdbcCommentStore implements CommentService.Store {
    private static final String COLUMNS = "id, project_id, parent_id, component_id, author_id, author_name, body, "
            + "created_at, edited_at, resolved, resolved_by";

    private final JdbcTemplate jdbc;

    public JdbcCommentStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public List<CommentView> list(UUID projectId) {
        return jdbc.query("SELECT " + COLUMNS + " FROM project_comments WHERE project_id = ? ORDER BY created_at, id",
                (rs, row) -> map(rs), projectId.toString());
    }

    @Override
    public Optional<CommentView> get(UUID projectId, UUID commentId) {
        return jdbc.query("SELECT " + COLUMNS + " FROM project_comments WHERE project_id = ? AND id = ?",
                (rs, row) -> map(rs), projectId.toString(), commentId.toString()).stream().findFirst();
    }

    @Override
    public int count(UUID projectId) {
        Integer count = jdbc.queryForObject("SELECT COUNT(*) FROM project_comments WHERE project_id = ?",
                Integer.class, projectId.toString());
        return count == null ? 0 : count;
    }

    @Override
    public void insert(CommentView c) {
        jdbc.update("INSERT INTO project_comments (" + COLUMNS + ") VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                c.id().toString(), c.projectId().toString(), text(c.parentId()), text(c.componentId()),
                JdbcProjectRepository.truncate(c.authorId(), 255), JdbcProjectRepository.truncate(c.authorName(), 255),
                c.body(), time(c.createdAt()), time(c.editedAt()), c.resolved(), c.resolvedBy());
    }

    @Override
    public void update(CommentView c) {
        jdbc.update("UPDATE project_comments SET body = ?, edited_at = ?, resolved = ?, resolved_by = ? "
                        + "WHERE project_id = ? AND id = ?", c.body(), time(c.editedAt()), c.resolved(),
                JdbcProjectRepository.truncate(c.resolvedBy(), 255), c.projectId().toString(), c.id().toString());
    }

    @Override
    public void delete(UUID projectId, UUID commentId) {
        jdbc.update("DELETE FROM project_comments WHERE project_id = ? AND id = ?", projectId.toString(),
                commentId.toString());
    }

    private static CommentView map(ResultSet rs) throws SQLException {
        return new CommentView(UUID.fromString(rs.getString(1)), UUID.fromString(rs.getString(2)), uuid(rs.getString(3)),
                uuid(rs.getString(4)), rs.getString(5), rs.getString(6), rs.getString(7), instant(rs, 8),
                instant(rs, 9), rs.getBoolean(10), rs.getString(11));
    }

    private static Instant instant(ResultSet rs, int column) throws SQLException {
        OffsetDateTime value = rs.getObject(column, OffsetDateTime.class);
        return value == null ? null : value.toInstant();
    }

    private static OffsetDateTime time(Instant at) {
        return at == null ? null : JdbcAccessStore.time(at);
    }

    private static UUID uuid(String value) {
        return value == null ? null : UUID.fromString(value);
    }

    private static String text(UUID value) {
        return value == null ? null : value.toString();
    }
}
