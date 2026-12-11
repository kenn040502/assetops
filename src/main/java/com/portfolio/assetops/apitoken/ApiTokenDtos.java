package com.portfolio.assetops.apitoken;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;

/** Shapes for the API token pages. */
public final class ApiTokenDtos {

    /** Expiry choices offered on the form; the service accepts any value from 1 to {@link #MAX_DAYS}. */
    public static final List<Integer> EXPIRY_CHOICES = List.of(7, 30, 90, 365);
    public static final int MAX_DAYS = 365;

    private ApiTokenDtos() {
    }

    public static class CreateTokenForm {

        @NotBlank
        @Size(max = 80)
        private String name;

        @NotEmpty(message = "choose at least one scope")
        private Set<ApiScope> scopes = EnumSet.noneOf(ApiScope.class);

        @Min(1)
        @Max(MAX_DAYS)
        private int expiresInDays = 90;

        public String getName() {
            return name;
        }

        public void setName(String name) {
            this.name = name;
        }

        public Set<ApiScope> getScopes() {
            return scopes;
        }

        public void setScopes(Set<ApiScope> scopes) {
            this.scopes = scopes == null ? EnumSet.noneOf(ApiScope.class) : scopes;
        }

        public int getExpiresInDays() {
            return expiresInDays;
        }

        public void setExpiresInDays(int expiresInDays) {
            this.expiresInDays = expiresInDays;
        }
    }

    public enum TokenStatus {
        ACTIVE, EXPIRED, REVOKED
    }

    public record TokenView(long id, String name, long ownerId, String ownerName, String hint, Set<ApiScope> scopes,
                            Instant createdAt, Instant expiresAt, Instant lastUsedAt, Instant revokedAt,
                            String revokedByName, TokenStatus status) {

        static TokenView from(ApiToken token, Instant now) {
            TokenStatus status = token.getRevokedAt() != null ? TokenStatus.REVOKED
                    : now.isBefore(token.getExpiresAt()) ? TokenStatus.ACTIVE : TokenStatus.EXPIRED;
            return new TokenView(token.getId(), token.getName(), token.getUser().getId(),
                    token.getUser().getDisplayName(), token.getTokenHint(), token.getScopes(), token.getCreatedAt(),
                    token.getExpiresAt(), token.getLastUsedAt(), token.getRevokedAt(),
                    token.getRevokedBy() == null ? null : token.getRevokedBy().getDisplayName(), status);
        }

        public boolean active() {
            return status == TokenStatus.ACTIVE;
        }
    }

    /** Returned once, straight after creation. {@code secret} is the only copy of the token there will ever be. */
    public record CreatedToken(TokenView token, String secret) {
    }
}
