package com.portfolio.assetops.apitoken;

import com.portfolio.assetops.security.AppUserPrincipal;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Set;
import org.springframework.security.authentication.AbstractAuthenticationToken;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;

/**
 * A request authenticated with an API token. The principal is the token's owner, loaded fresh
 * for this request, so services, ownership checks and the audit trail treat it like that user.
 * Authorities are the owner's role plus one {@code SCOPE_*} authority per granted scope.
 */
public final class ApiTokenAuthentication extends AbstractAuthenticationToken {

    private final AppUserPrincipal owner;
    private final long tokenId;
    private final Set<ApiScope> scopes;

    ApiTokenAuthentication(AppUserPrincipal owner, long tokenId, Set<ApiScope> scopes) {
        super(authorities(owner, scopes));
        this.owner = owner;
        this.tokenId = tokenId;
        this.scopes = Set.copyOf(scopes);
        setAuthenticated(true);
    }

    private static Collection<GrantedAuthority> authorities(AppUserPrincipal owner, Set<ApiScope> scopes) {
        List<GrantedAuthority> authorities = new ArrayList<>(owner.getAuthorities());
        scopes.stream().sorted().forEach(scope -> authorities.add(new SimpleGrantedAuthority(scope.authority())));
        return authorities;
    }

    public long getTokenId() {
        return tokenId;
    }

    public Set<ApiScope> getScopes() {
        return scopes;
    }

    @Override
    public AppUserPrincipal getPrincipal() {
        return owner;
    }

    /** The token itself is never kept after authentication. */
    @Override
    public Object getCredentials() {
        return null;
    }

    @Override
    public boolean equals(Object o) {
        return o instanceof ApiTokenAuthentication other && other.tokenId == tokenId && super.equals(o);
    }

    @Override
    public int hashCode() {
        return Long.hashCode(tokenId) * 31 + super.hashCode();
    }
}
