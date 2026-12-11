package com.portfolio.assetops.apitoken;

import com.portfolio.assetops.apitoken.ApiTokenDtos.CreateTokenForm;
import com.portfolio.assetops.apitoken.ApiTokenDtos.CreatedToken;
import com.portfolio.assetops.apitoken.ApiTokenDtos.TokenView;
import com.portfolio.assetops.audit.AuditAction;
import com.portfolio.assetops.audit.AuditService;
import com.portfolio.assetops.common.BusinessCalendar;
import com.portfolio.assetops.common.BusinessRuleException;
import com.portfolio.assetops.common.NotFoundException;
import com.portfolio.assetops.security.AppUserPrincipal;
import com.portfolio.assetops.user.Role;
import com.portfolio.assetops.user.User;
import com.portfolio.assetops.user.UserRepository;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Issues, lists, revokes and authenticates personal API tokens.
 *
 * <ul>
 *   <li>A token is {@code aop_} followed by 32 random bytes (base64url). Only its SHA-256 digest is
 *       stored. A fast digest is appropriate here, unlike for passwords, because the input has 256 bits
 *       of entropy and cannot be guessed.</li>
 *   <li>Every authentication reloads the owner, so disabling the account or changing its role takes
 *       effect on the next request (ADR-06), exactly as it does for browser sessions.</li>
 *   <li>Managers create tokens for themselves only; an admin can see and revoke anyone's token. Other
 *       users' tokens are invisible to supervisors (404, as in ADR-19).</li>
 * </ul>
 */
@Service
@Transactional(readOnly = true)
public class ApiTokenService {

    static final String PREFIX = "aop_";
    static final int MAX_ACTIVE_PER_USER = 10;
    private static final int SECRET_BYTES = 32;
    private static final Pattern FORMAT = Pattern.compile("^aop_[A-Za-z0-9_-]{43}$");
    private static final Duration TOUCH_INTERVAL = Duration.ofMinutes(1);

    private final ApiTokenRepository tokens;
    private final UserRepository users;
    private final AuditService audit;
    private final BusinessCalendar calendar;
    private final SecureRandom random = new SecureRandom();

    public ApiTokenService(ApiTokenRepository tokens, UserRepository users, AuditService audit,
                           BusinessCalendar calendar) {
        this.tokens = tokens;
        this.users = users;
        this.audit = audit;
        this.calendar = calendar;
    }

    /**
     * Resolves a presented token to an authentication, or empty if it is malformed, unknown, revoked,
     * expired, or belongs to a disabled account. The reason is deliberately not returned to the caller.
     */
    @Transactional
    public Optional<ApiTokenAuthentication> authenticate(String presented) {
        if (presented == null || !FORMAT.matcher(presented).matches()) {
            return Optional.empty();
        }
        Instant now = calendar.now();
        Optional<ApiToken> found = tokens.findByTokenHash(digest(presented));
        if (found.isEmpty()) {
            return Optional.empty();
        }
        ApiToken token = found.get();
        User owner = token.getUser();
        if (!token.isUsableAt(now) || !owner.isEnabled()) {
            return Optional.empty();
        }
        tokens.touch(token.getId(), now, now.minus(TOUCH_INTERVAL));
        AppUserPrincipal principal = AppUserPrincipal.from(owner);
        principal.eraseCredentials(); // the password hash has no business in a token request
        return Optional.of(new ApiTokenAuthentication(principal, token.getId(), token.getScopes()));
    }

    @Transactional
    @PreAuthorize("hasAnyRole('ADMIN', 'SUPERVISOR')")
    public CreatedToken create(CreateTokenForm form, AppUserPrincipal actor) {
        Instant now = calendar.now();
        if (form.getExpiresInDays() < 1 || form.getExpiresInDays() > ApiTokenDtos.MAX_DAYS) {
            throw new BusinessRuleException("expiresInDays", "must be between 1 and " + ApiTokenDtos.MAX_DAYS + " days");
        }
        if (form.getScopes() == null || form.getScopes().isEmpty()) {
            throw new BusinessRuleException("scopes", "choose at least one scope");
        }
        if (tokens.countActive(actor.getId(), now) >= MAX_ACTIVE_PER_USER) {
            throw new BusinessRuleException("name",
                    "You already have " + MAX_ACTIVE_PER_USER + " active tokens; revoke one you no longer use");
        }
        User owner = users.findById(actor.getId()).orElseThrow(() -> new NotFoundException("User", actor.getId()));
        String secret = PREFIX + Base64.getUrlEncoder().withoutPadding().encodeToString(randomBytes());
        ApiToken token = tokens.saveAndFlush(new ApiToken(owner, form.getName(), digest(secret),
                secret.substring(secret.length() - 4), form.getScopes(),
                now.plus(Duration.ofDays(form.getExpiresInDays()))));

        Map<String, Object> details = new LinkedHashMap<>();
        details.put("name", token.getName());
        details.put("scopes", token.getScopes().stream().sorted().map(ApiScope::value).toList());
        details.put("expiresAt", token.getExpiresAt().toString());
        audit.record(AuditAction.API_TOKEN_CREATED, token.getId(), details);
        return new CreatedToken(TokenView.from(token, now), secret);
    }

    /** Admins see every token; supervisors see their own. */
    @PreAuthorize("hasAnyRole('ADMIN', 'SUPERVISOR')")
    public List<TokenView> listVisible(AppUserPrincipal viewer) {
        Instant now = calendar.now();
        List<ApiToken> visible = viewer.hasRole(Role.ADMIN) ? tokens.findAllWithOwners()
                : tokens.findByOwner(viewer.getId());
        return visible.stream().map(t -> TokenView.from(t, now)).toList();
    }

    /** Idempotent: revoking a revoked token changes nothing and writes no second audit event. */
    @Transactional
    @PreAuthorize("hasAnyRole('ADMIN', 'SUPERVISOR')")
    public TokenView revoke(long id, AppUserPrincipal actor) {
        ApiToken token = tokens.findById(id)
                .filter(t -> actor.hasRole(Role.ADMIN) || t.getUser().getId() == actor.getId())
                .orElseThrow(() -> new NotFoundException("API token", id));
        Instant now = calendar.now();
        if (token.getRevokedAt() == null) {
            token.revoke(users.getReferenceById(actor.getId()), now);
            tokens.flush();
            audit.record(AuditAction.API_TOKEN_REVOKED, token.getId(),
                    Map.of("name", token.getName(), "ownerId", token.getUser().getId()));
        }
        return TokenView.from(token, now);
    }

    private byte[] randomBytes() {
        byte[] bytes = new byte[SECRET_BYTES];
        random.nextBytes(bytes);
        return bytes;
    }

    static String digest(String token) {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.US_ASCII));
            return HexFormat.of().formatHex(hash);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is required by every Java platform", e);
        }
    }
}
