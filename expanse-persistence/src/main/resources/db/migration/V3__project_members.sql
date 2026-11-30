-- Per-project authorization, used only when the server runs in OAuth2 mode (see docs/architecture/security.md).
-- Principal IDs are the identity provider's subject (or EXPANSE_OAUTH2_PRINCIPAL_CLAIM) and are not foreign keys:
-- a membership outlives directory refreshes, and token-mode servers never write these tables.
CREATE TABLE app_users (
    id VARCHAR(255) PRIMARY KEY,
    name VARCHAR(255) NOT NULL,
    email VARCHAR(320),
    issuer VARCHAR(500),
    first_seen TIMESTAMP WITH TIME ZONE NOT NULL,
    last_seen TIMESTAMP WITH TIME ZONE NOT NULL
);

CREATE TABLE project_members (
    project_id VARCHAR(36) NOT NULL REFERENCES projects (id) ON DELETE CASCADE,
    principal_id VARCHAR(255) NOT NULL,
    role VARCHAR(16) NOT NULL CHECK (role IN ('OWNER', 'EDITOR', 'VIEWER')),
    granted_by VARCHAR(255) NOT NULL,
    granted_at TIMESTAMP WITH TIME ZONE NOT NULL,
    PRIMARY KEY (project_id, principal_id)
);

CREATE INDEX project_members_principal ON project_members (principal_id);
