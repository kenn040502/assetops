package com.portfolio.assetops.user;

/** Application roles. Stored as their name; exposed to Spring Security as {@code ROLE_<name>}. */
public enum Role {
    ADMIN("Administrator"),
    SUPERVISOR("Supervisor"),
    TECHNICIAN("Technician");

    private final String label;

    Role(String label) {
        this.label = label;
    }

    public String label() {
        return label;
    }

    public String authority() {
        return "ROLE_" + name();
    }
}
