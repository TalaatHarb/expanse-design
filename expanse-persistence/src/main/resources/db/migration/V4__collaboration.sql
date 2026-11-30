-- Who changed what: one row per stored revision. Unlike project_revisions it is never pruned, so attribution
-- outlives the undo window.
CREATE TABLE project_activity (
    project_id VARCHAR(36) NOT NULL REFERENCES projects (id) ON DELETE CASCADE,
    revision BIGINT NOT NULL,
    author_id VARCHAR(255) NOT NULL,
    author_name VARCHAR(255) NOT NULL,
    summary VARCHAR(1000) NOT NULL,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL,
    PRIMARY KEY (project_id, revision)
);

-- Review comments. Root comments are pinned to a component (or to the whole project when component_id is null);
-- replies reference their root through parent_id. Comments are not part of the design document or its history.
CREATE TABLE project_comments (
    id VARCHAR(36) PRIMARY KEY,
    project_id VARCHAR(36) NOT NULL REFERENCES projects (id) ON DELETE CASCADE,
    parent_id VARCHAR(36) REFERENCES project_comments (id) ON DELETE CASCADE,
    component_id VARCHAR(36),
    author_id VARCHAR(255) NOT NULL,
    author_name VARCHAR(255) NOT NULL,
    body VARCHAR(4000) NOT NULL,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL,
    edited_at TIMESTAMP WITH TIME ZONE,
    resolved BOOLEAN NOT NULL DEFAULT FALSE,
    resolved_by VARCHAR(255)
);

CREATE INDEX project_comments_project ON project_comments (project_id, created_at);
