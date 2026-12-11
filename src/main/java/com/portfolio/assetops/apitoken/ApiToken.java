package com.portfolio.assetops.apitoken;

import com.portfolio.assetops.common.AuditableEntity;
import com.portfolio.assetops.user.User;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.Collection;
import java.util.Set;

/** A personal API token. The secret is never stored: only its SHA-256 digest and a short hint. */
@Entity
@Table(name = "api_tokens")
public class ApiToken extends AuditableEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "user_id", nullable = false, updatable = false)
    private User user;

    @Column(nullable = false, length = 80)
    private String name;

    @Column(name = "token_hash", nullable = false, updatable = false, length = 64, columnDefinition = "CHAR(64)")
    private String tokenHash;

    @Column(name = "token_hint", nullable = false, updatable = false, length = 8)
    private String tokenHint;

    @Column(nullable = false, updatable = false, length = 200)
    private String scopes;

    @Column(name = "expires_at", nullable = false, updatable = false)
    private Instant expiresAt;

    @Column(name = "last_used_at")
    private Instant lastUsedAt;

    @Column(name = "revoked_at")
    private Instant revokedAt;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "revoked_by")
    private User revokedBy;

    protected ApiToken() {
        // for JPA
    }

    ApiToken(User user, String name, String tokenHash, String tokenHint, Collection<ApiScope> scopes,
             Instant expiresAt) {
        this.user = user;
        this.name = name.strip();
        this.tokenHash = tokenHash;
        this.tokenHint = tokenHint;
        this.scopes = ApiScope.join(scopes);
        this.expiresAt = expiresAt;
    }

    /** Usable now: not revoked and not expired. The owner's account is checked separately. */
    boolean isUsableAt(Instant now) {
        return revokedAt == null && now.isBefore(expiresAt);
    }

    void revoke(User by, Instant at) {
        if (revokedAt == null) {
            revokedAt = at;
            revokedBy = by;
        }
    }

    public Long getId() {
        return id;
    }

    public User getUser() {
        return user;
    }

    public String getName() {
        return name;
    }

    public String getTokenHint() {
        return tokenHint;
    }

    public Set<ApiScope> getScopes() {
        return ApiScope.parse(scopes);
    }

    public Instant getExpiresAt() {
        return expiresAt;
    }

    public Instant getLastUsedAt() {
        return lastUsedAt;
    }

    public Instant getRevokedAt() {
        return revokedAt;
    }

    public User getRevokedBy() {
        return revokedBy;
    }
}
