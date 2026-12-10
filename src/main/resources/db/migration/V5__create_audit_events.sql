-- Phase 5: append-only audit trail of significant mutations and sign-in attempts.
-- Written in the same transaction as the change it describes, so a rolled-back change leaves no
-- audit row. The application has no update or delete path for this table.

CREATE TABLE audit_events (
    id          BIGINT        NOT NULL AUTO_INCREMENT,
    actor_id    BIGINT        NULL,          -- null: the nightly scheduler, or a sign-in attempt for an unknown account
    action      VARCHAR(50)   NOT NULL,
    entity_type VARCHAR(30)   NOT NULL,
    entity_id   BIGINT        NULL,
    occurred_at DATETIME(6)   NOT NULL,
    details     VARCHAR(2000) NULL,          -- small JSON object; never credentials (enforced in AuditService)
    CONSTRAINT pk_audit_events PRIMARY KEY (id),
    CONSTRAINT fk_audit_events_actor FOREIGN KEY (actor_id) REFERENCES users (id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

CREATE INDEX ix_audit_events_time ON audit_events (occurred_at);
CREATE INDEX ix_audit_events_entity ON audit_events (entity_type, entity_id, occurred_at);
CREATE INDEX ix_audit_events_actor ON audit_events (actor_id, occurred_at);

-- Reports filter work orders by completion date.
CREATE INDEX ix_work_orders_completed_at ON work_orders (completed_at);
