-- Phase 3: work orders and their lifecycle history.
-- Lifecycle: OPEN -> ASSIGNED -> IN_PROGRESS -> COMPLETED -> VERIFIED, plus CANCELLED (from OPEN or
-- ASSIGNED) and reopen (COMPLETED -> ASSIGNED). "Overdue" is derived, never stored.
-- CHECK constraints back up the service rules so an invalid state cannot be written by any path.

CREATE TABLE work_orders (
    id               BIGINT        NOT NULL AUTO_INCREMENT,
    asset_id         BIGINT        NOT NULL,
    assignee_id      BIGINT        NULL,
    created_by       BIGINT        NOT NULL,
    type             VARCHAR(20)   NOT NULL,
    priority         VARCHAR(10)   NOT NULL,
    status           VARCHAR(20)   NOT NULL,
    description      VARCHAR(2000) NOT NULL,
    due_date         DATE          NOT NULL,
    started_at       DATETIME(6)   NULL,
    completion_notes VARCHAR(4000) NULL,
    completed_at     DATETIME(6)   NULL,
    verified_by      BIGINT        NULL,
    verified_at      DATETIME(6)   NULL,
    status_reason    VARCHAR(500)  NULL,
    created_at       DATETIME(6)   NOT NULL,
    updated_at       DATETIME(6)   NOT NULL,
    version          BIGINT        NOT NULL DEFAULT 0,
    CONSTRAINT pk_work_orders PRIMARY KEY (id),
    CONSTRAINT fk_work_orders_asset FOREIGN KEY (asset_id) REFERENCES assets (id),
    CONSTRAINT fk_work_orders_assignee FOREIGN KEY (assignee_id) REFERENCES users (id),
    CONSTRAINT fk_work_orders_created_by FOREIGN KEY (created_by) REFERENCES users (id),
    CONSTRAINT fk_work_orders_verified_by FOREIGN KEY (verified_by) REFERENCES users (id),
    CONSTRAINT ck_work_orders_type CHECK (type IN ('CORRECTIVE', 'PREVENTIVE')),
    CONSTRAINT ck_work_orders_priority CHECK (priority IN ('LOW', 'MEDIUM', 'HIGH', 'URGENT')),
    CONSTRAINT ck_work_orders_status CHECK (status IN
        ('OPEN', 'ASSIGNED', 'IN_PROGRESS', 'COMPLETED', 'VERIFIED', 'CANCELLED')),
    -- Work past OPEN always has someone responsible.
    CONSTRAINT ck_work_orders_assignee CHECK (status IN ('OPEN', 'CANCELLED') OR assignee_id IS NOT NULL),
    -- Completion requires notes and a timestamp; verification requires a verifier and a timestamp.
    CONSTRAINT ck_work_orders_completion CHECK (status NOT IN ('COMPLETED', 'VERIFIED')
        OR (completion_notes IS NOT NULL AND completed_at IS NOT NULL)),
    CONSTRAINT ck_work_orders_verification CHECK (status <> 'VERIFIED'
        OR (verified_by IS NOT NULL AND verified_at IS NOT NULL)),
    CONSTRAINT ck_work_orders_cancel_reason CHECK (status <> 'CANCELLED' OR status_reason IS NOT NULL)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

-- "Open/overdue work by due date" (dashboard, lists) and "a technician's queue".
CREATE INDEX ix_work_orders_status_due ON work_orders (status, due_date);
CREATE INDEX ix_work_orders_assignee_status ON work_orders (assignee_id, status);

-- Append-only lifecycle history shown on the work order page. Keeps reopen reasons and the
-- completion notes of earlier attempts, which the work order row itself overwrites.
CREATE TABLE work_order_events (
    id            BIGINT        NOT NULL AUTO_INCREMENT,
    work_order_id BIGINT        NOT NULL,
    actor_id      BIGINT        NOT NULL,
    action        VARCHAR(20)   NOT NULL,
    from_status   VARCHAR(20)   NULL,
    to_status     VARCHAR(20)   NOT NULL,
    note          VARCHAR(4000) NULL,
    occurred_at   DATETIME(6)   NOT NULL,
    CONSTRAINT pk_work_order_events PRIMARY KEY (id),
    CONSTRAINT fk_work_order_events_order FOREIGN KEY (work_order_id) REFERENCES work_orders (id),
    CONSTRAINT fk_work_order_events_actor FOREIGN KEY (actor_id) REFERENCES users (id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

CREATE INDEX ix_work_order_events_order ON work_order_events (work_order_id, occurred_at);
