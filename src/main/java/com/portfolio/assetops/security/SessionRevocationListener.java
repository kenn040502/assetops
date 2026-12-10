package com.portfolio.assetops.security;

import com.portfolio.assetops.user.UserAccessChangedEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.core.session.SessionInformation;
import org.springframework.security.core.session.SessionRegistry;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

/**
 * Expires every session of a user whose role, enabled flag or password changed, after the
 * change commits. The next request from such a session is sent back to the login page,
 * so a disabled account cannot keep working on an old session.
 */
@Component
public class SessionRevocationListener {

    private static final Logger log = LoggerFactory.getLogger(SessionRevocationListener.class);

    private final SessionRegistry sessionRegistry;

    public SessionRevocationListener(SessionRegistry sessionRegistry) {
        this.sessionRegistry = sessionRegistry;
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onAccessChanged(UserAccessChangedEvent event) {
        int expired = 0;
        for (Object principal : sessionRegistry.getAllPrincipals()) {
            if (principal instanceof AppUserPrincipal user && user.getId() == event.userId()) {
                for (SessionInformation session : sessionRegistry.getAllSessions(principal, false)) {
                    session.expireNow();
                    expired++;
                }
            }
        }
        log.info("Expired {} session(s) for user id {} after access change", expired, event.userId());
    }
}
