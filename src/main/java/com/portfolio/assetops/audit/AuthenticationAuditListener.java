package com.portfolio.assetops.audit;

import com.portfolio.assetops.security.AppUserPrincipal;
import com.portfolio.assetops.user.User;
import com.portfolio.assetops.user.UserRepository;
import java.util.Map;
import org.springframework.context.event.EventListener;
import org.springframework.security.authentication.event.AbstractAuthenticationFailureEvent;
import org.springframework.security.authentication.event.AuthenticationSuccessEvent;
import org.springframework.stereotype.Component;

/**
 * Audits sign-in attempts. For a failure, the typed user name is <em>not</em> stored: people
 * sometimes type their password into the user name field. If it matches an existing account, the
 * event refers to that account; otherwise only "unknown account" is recorded.
 */
@Component
public class AuthenticationAuditListener {

    private final AuditService audit;
    private final UserRepository users;

    public AuthenticationAuditListener(AuditService audit, UserRepository users) {
        this.audit = audit;
        this.users = users;
    }

    @EventListener
    public void onSuccess(AuthenticationSuccessEvent event) {
        if (event.getAuthentication().getPrincipal() instanceof AppUserPrincipal principal) {
            audit.recordStandalone(principal.getId(), AuditAction.LOGIN_SUCCEEDED, principal.getId(), Map.of());
        }
    }

    @EventListener
    public void onFailure(AbstractAuthenticationFailureEvent event) {
        String reason = event.getException().getClass().getSimpleName();
        String typed = event.getAuthentication().getName();
        Long accountId = typed == null ? null
                : users.findByEmail(User.normalizeEmail(typed)).map(User::getId).orElse(null);
        audit.recordStandalone(accountId, AuditAction.LOGIN_FAILED, accountId,
                accountId == null ? Map.of("reason", reason, "account", "unknown") : Map.of("reason", reason));
    }
}
