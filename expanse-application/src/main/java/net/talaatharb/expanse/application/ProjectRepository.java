package net.talaatharb.expanse.application;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import net.talaatharb.expanse.domain.Design.Project;

public interface ProjectRepository {
    /** Number of recent revisions kept per project for undo/redo. */
    int HISTORY_LIMIT = 200;

    /** Undo/redo links of a stored revision; a null link means there is nothing to step to. */
    record History(Long undoTo, Long redoTo) {
        public static final History NONE = new History(null, null);
    }

    record StoredRevision(Project project, History history) {
    }

    /** Who made a revision and a one-line description of it. */
    record Change(String authorId, String authorName, String summary) {
        public static final int MAX_SUMMARY = 1000;

        public Change {
            java.util.Objects.requireNonNull(authorId, "Author ID");
            authorName = authorName == null || authorName.isBlank() ? authorId : authorName;
            summary = summary == null ? "" : summary.length() > MAX_SUMMARY
                    ? summary.substring(0, MAX_SUMMARY - 1) + "\u2026" : summary;
        }
    }

    /** A recorded {@link Change} of a stored revision. */
    record Activity(long revision, String authorId, String authorName, String summary, java.time.Instant at) {
    }

    Project get(UUID id);

    List<Project> list(int offset, int limit);

    /** Projects the principal is a member of; a null {@code memberId} lists every project. */
    default List<Project> list(int offset, int limit, String memberId) {
        if (memberId != null) {
            throw new UnsupportedOperationException("This repository does not store project memberships");
        }
        return list(offset, limit);
    }

    /** Stores a new project; its first revision starts a fresh history. */
    void insert(Project project);

    /** Stores a new project and, in the same transaction, makes {@code ownerId} its owner (null: no membership). */
    default void insert(Project project, String ownerId) {
        if (ownerId != null) {
            throw new UnsupportedOperationException("This repository does not store project memberships");
        }
        insert(project);
    }

    /** Like {@link #insert(Project, String)}, attributing the first revision; null {@code change} records nothing. */
    default void insert(Project project, String ownerId, Change change) {
        insert(project, ownerId);
    }

    /** Like {@link #replace(Project, long, History)}, attributing the new revision in the same transaction. */
    default void replace(Project project, long expectedRevision, History history, Change change) {
        replace(project, expectedRevision, history);
    }

    /** Most recent attributed revisions first; empty when the repository does not record activity. */
    default List<Activity> activity(java.util.UUID id, int limit) {
        return List.of();
    }

    /** Current revision without loading the document. */
    default long currentRevision(java.util.UUID id) {
        return get(id).revision();
    }

    /** Stores an ordinary edit: it can be undone to {@code expectedRevision} and clears the redo path. */
    default void replace(Project project, long expectedRevision) {
        replace(project, expectedRevision, new History(expectedRevision, null));
    }

    void replace(Project project, long expectedRevision, History history);

    /** A retained revision with its history links, if it has not been pruned. */
    Optional<StoredRevision> revision(UUID id, long revision);

    void delete(UUID id, long expectedRevision);
}
