package com.portfolio.assetops.audit;

/** Everything that is audited, each with the type of entity its {@code entity_id} refers to. */
public enum AuditAction {
    LOGIN_SUCCEEDED(EntityType.USER),
    LOGIN_FAILED(EntityType.USER),
    USER_CREATED(EntityType.USER),
    USER_UPDATED(EntityType.USER),
    USER_PASSWORD_RESET(EntityType.USER),
    SITE_CREATED(EntityType.SITE),
    ASSET_CREATED(EntityType.ASSET),
    ASSET_UPDATED(EntityType.ASSET),
    ASSET_RETIRED(EntityType.ASSET),
    WORK_ORDER_CREATED(EntityType.WORK_ORDER),
    WORK_ORDER_GENERATED(EntityType.WORK_ORDER),
    WORK_ORDER_ASSIGNED(EntityType.WORK_ORDER),
    WORK_ORDER_STARTED(EntityType.WORK_ORDER),
    WORK_ORDER_COMPLETED(EntityType.WORK_ORDER),
    WORK_ORDER_VERIFIED(EntityType.WORK_ORDER),
    WORK_ORDER_REOPENED(EntityType.WORK_ORDER),
    WORK_ORDER_CANCELLED(EntityType.WORK_ORDER),
    PLAN_CREATED(EntityType.MAINTENANCE_PLAN),
    PLAN_UPDATED(EntityType.MAINTENANCE_PLAN),
    INSPECTION_RECORDED(EntityType.INSPECTION),
    CORRECTIVE_ORDER_RAISED(EntityType.INSPECTION),
    API_TOKEN_CREATED(EntityType.API_TOKEN),
    API_TOKEN_REVOKED(EntityType.API_TOKEN);

    public enum EntityType {
        USER, SITE, ASSET, WORK_ORDER, MAINTENANCE_PLAN, INSPECTION, API_TOKEN
    }

    private final EntityType entityType;

    AuditAction(EntityType entityType) {
        this.entityType = entityType;
    }

    public EntityType entityType() {
        return entityType;
    }

    /** Human-readable form for the audit page, e.g. "Work order verified". */
    public String label() {
        String words = name().replace('_', ' ').toLowerCase();
        return Character.toUpperCase(words.charAt(0)) + words.substring(1);
    }
}
