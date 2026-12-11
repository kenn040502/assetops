-- Phase 7: scoped, revocable API tokens for external clients (PHP reporting, Python import).
-- A token acts for the user who created it and never for more than that user's current role allows.
-- Only a SHA-256 digest of the token is stored; the token itself is shown once and then discarded.

CREATE TABLE api_tokens (
    id           BIGINT       NOT NULL AUTO_INCREMENT,
    user_id      BIGINT       NOT NULL,
    name         VARCHAR(80)  NOT NULL,
    token_hash   CHAR(64)     NOT NULL,      -- hex SHA-256 of the full token
    token_hint   VARCHAR(8)   NOT NULL,      -- last characters, so a person can recognise a token
    scopes       VARCHAR(200) NOT NULL,      -- space-separated, e.g. "reports:read assets:read"
    expires_at   DATETIME(6)  NOT NULL,
    last_used_at DATETIME(6)  NULL,
    revoked_at   DATETIME(6)  NULL,
    revoked_by   BIGINT       NULL,
    created_at   DATETIME(6)  NOT NULL,
    updated_at   DATETIME(6)  NOT NULL,
    version      BIGINT       NOT NULL DEFAULT 0,
    CONSTRAINT pk_api_tokens PRIMARY KEY (id),
    CONSTRAINT uk_api_tokens_hash UNIQUE (token_hash),
    CONSTRAINT fk_api_tokens_user FOREIGN KEY (user_id) REFERENCES users (id),
    CONSTRAINT fk_api_tokens_revoked_by FOREIGN KEY (revoked_by) REFERENCES users (id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

CREATE INDEX ix_api_tokens_user ON api_tokens (user_id, created_at);
