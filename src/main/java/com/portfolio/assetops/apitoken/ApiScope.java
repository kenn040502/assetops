package com.portfolio.assetops.apitoken;

import java.util.Arrays;
import java.util.Collection;
import java.util.EnumSet;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * What an API token may be used for. A scope only narrows access: the token's owner must still
 * hold a role that allows the request, so a scope never grants more than the owner could do.
 * The endpoint rules for each scope are in {@code SecurityConfig}; anything not listed there is
 * refused for every token.
 */
public enum ApiScope {
    REPORTS_READ("reports:read", "Read dashboard figures and export the work order CSV"),
    ASSETS_READ("assets:read", "Read sites and assets"),
    ASSETS_WRITE("assets:write", "Create assets (no updates or retirement)");

    private final String value;
    private final String description;

    ApiScope(String value, String description) {
        this.value = value;
        this.description = description;
    }

    /** The wire form, e.g. {@code reports:read}. */
    public String value() {
        return value;
    }

    public String description() {
        return description;
    }

    /** The Spring Security authority, following the OAuth convention {@code SCOPE_<value>}. */
    public String authority() {
        return "SCOPE_" + value;
    }

    public static ApiScope fromValue(String value) {
        return Arrays.stream(values()).filter(s -> s.value.equals(value)).findFirst()
                .orElseThrow(() -> new IllegalArgumentException("Unknown API scope: " + value));
    }

    static String join(Collection<ApiScope> scopes) {
        return scopes.stream().sorted().map(ApiScope::value).collect(Collectors.joining(" "));
    }

    static Set<ApiScope> parse(String stored) {
        Set<ApiScope> scopes = EnumSet.noneOf(ApiScope.class);
        for (String part : stored.trim().split("\\s+")) {
            if (!part.isEmpty()) {
                scopes.add(fromValue(part));
            }
        }
        return scopes;
    }
}
