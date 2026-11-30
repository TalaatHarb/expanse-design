package net.talaatharb.expanse.application;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import lombok.extern.slf4j.Slf4j;
import net.talaatharb.expanse.domain.Design;
import net.talaatharb.expanse.domain.DesignException;
import net.talaatharb.expanse.dto.ApiModels.CommentUpdate;
import net.talaatharb.expanse.dto.ApiModels.CommentView;
import net.talaatharb.expanse.dto.ApiModels.NewComment;

/**
 * Review comments on projects, pinned to components. Comments live beside the design (not in its document or undo
 * history), so reviewers can discuss a revision without changing it.
 *
 * <p>Rules: viewers read and write comments; authors edit their own text; authors and editors resolve or reopen
 * threads; authors and owners delete. Deleting a root deletes its replies.
 */
@Slf4j
public final class CommentService {
    public static final int MAX_PER_PROJECT = 5000;

    /** Persistence port. */
    public interface Store {
        List<CommentView> list(UUID projectId);

        Optional<CommentView> get(UUID projectId, UUID commentId);

        int count(UUID projectId);

        void insert(CommentView comment);

        void update(CommentView comment);

        void delete(UUID projectId, UUID commentId);
    }

    private final ProjectRepository projects;
    private final ProjectAccess access;
    private final Store store;
    private final Clock clock;

    public CommentService(ProjectRepository projects, ProjectAccess access, Store store, Clock clock) {
        this.projects = projects;
        this.access = access;
        this.store = store;
        this.clock = clock;
    }

    public List<CommentView> list(UUID projectId) {
        access.require(projectId, ProjectAccess.Role.VIEWER);
        projects.currentRevision(projectId);
        return store.list(projectId);
    }

    public CommentView add(UUID projectId, NewComment request) {
        access.require(projectId, ProjectAccess.Role.VIEWER);
        Caller caller = access.current();
        String body = body(request.body());
        UUID componentId = request.componentId();
        if (request.parentId() != null) {
            CommentView parent = find(projectId, request.parentId());
            Design.require(parent.parentId() == null, "Reply to the first comment of a thread");
            Design.require(componentId == null, "Replies belong to their thread; leave componentId empty");
        } else if (componentId != null) {
            var project = projects.get(projectId);
            if (project.components().stream().noneMatch(c -> c.id().equals(componentId))) {
                throw new DesignException("COMPONENT_NOT_FOUND", "Component not found: " + componentId,
                        project.revision());
            }
        } else {
            projects.currentRevision(projectId);
        }
        if (store.count(projectId) >= MAX_PER_PROJECT) {
            throw new DesignException("TOO_MANY_COMMENTS", "This project already has " + MAX_PER_PROJECT
                    + " comments; delete resolved threads first");
        }
        var comment = new CommentView(UUID.randomUUID(), projectId, request.parentId(), componentId, caller.id(),
                caller.name(), body, clock.instant(), null, false, null);
        store.insert(comment);
        LOG.info("action=comment.add project={} comment={} component={} by={} outcome=success", projectId,
                comment.id(), componentId, caller.id());
        return comment;
    }

    public CommentView update(UUID projectId, UUID commentId, CommentUpdate request) {
        access.require(projectId, ProjectAccess.Role.VIEWER);
        Caller caller = access.current();
        CommentView comment = find(projectId, commentId);
        boolean author = caller.id().equals(comment.authorId());
        String body = comment.body();
        Instant edited = comment.editedAt();
        if (request.body() != null && !request.body().equals(comment.body())) {
            if (!author) {
                throw new DesignException("COMMENT_FORBIDDEN", "Only the author can edit a comment");
            }
            body = body(request.body());
            edited = clock.instant();
        }
        boolean resolved = comment.resolved();
        String resolvedBy = comment.resolvedBy();
        if (request.resolved() != null && request.resolved() != comment.resolved()) {
            Design.require(comment.parentId() == null, "Resolve the thread through its first comment");
            if (!author) {
                requireRole(projectId, caller, ProjectAccess.Role.EDITOR,
                        "Only the author or a project editor can resolve or reopen a thread");
            }
            resolved = request.resolved();
            resolvedBy = resolved ? caller.id() : null;
        }
        var updated = new CommentView(comment.id(), projectId, comment.parentId(), comment.componentId(),
                comment.authorId(), comment.authorName(), body, comment.createdAt(), edited, resolved, resolvedBy);
        store.update(updated);
        LOG.info("action=comment.update project={} comment={} resolved={} by={} outcome=success", projectId, commentId,
                resolved, caller.id());
        return updated;
    }

    public void delete(UUID projectId, UUID commentId) {
        access.require(projectId, ProjectAccess.Role.VIEWER);
        Caller caller = access.current();
        CommentView comment = find(projectId, commentId);
        if (!caller.id().equals(comment.authorId())) {
            requireRole(projectId, caller, ProjectAccess.Role.OWNER,
                    "Only the author or a project owner can delete a comment");
        }
        store.delete(projectId, commentId);
        LOG.info("action=comment.delete project={} comment={} by={} outcome=success", projectId, commentId,
                caller.id());
    }

    /** Project role in OAuth2 mode; in token mode the WRITE permission (owner token) stands in for editor/owner. */
    private void requireRole(UUID projectId, Caller caller, ProjectAccess.Role role, String message) {
        try {
            access.require(projectId, role);
        } catch (DesignException e) {
            throw "PROJECT_FORBIDDEN".equals(e.code()) ? new DesignException("COMMENT_FORBIDDEN", message) : e;
        }
        if (!access.enabled() && !caller.canWrite()) {
            throw new DesignException("COMMENT_FORBIDDEN", message);
        }
    }

    private CommentView find(UUID projectId, UUID commentId) {
        return store.get(projectId, commentId).orElseThrow(() ->
                new DesignException("COMMENT_NOT_FOUND", "Comment not found: " + commentId));
    }

    private static String body(String text) {
        String body = text == null ? "" : text.strip();
        Design.require(!body.isEmpty() && body.length() <= 4000, "A comment needs 1 to 4000 characters");
        return body;
    }
}
