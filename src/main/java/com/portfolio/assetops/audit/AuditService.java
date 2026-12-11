package com.portfolio.assetops.audit;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.portfolio.assetops.apitoken.ApiTokenAuthentication;
import com.portfolio.assetops.audit.AuditAction.EntityType;
import com.portfolio.assetops.common.BusinessCalendar;
import com.portfolio.assetops.common.PageRequests;
import com.portfolio.assetops.security.AppUserPrincipal;
import com.portfolio.assetops.user.UserRepository;
import java.time.Instant;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Writes and reads the audit trail.
 *
 * <ul>
 *   <li>{@link #record} joins the caller's transaction ({@code MANDATORY}): the audit row commits or
 *       rolls back together with the change, so only successful mutations are audited.</li>
 *   <li>The actor is taken from the security context, never from request data; with no signed-in user
 *       (the nightly scheduler) it is null.</li>
 *   <li>Details are a small JSON object. Keys that look like credentials are refused outright, so a
 *       careless call cannot write a password into the trail.</li>
 * </ul>
 */
@Service
public class AuditService {

    public static final int MAX_DETAILS = 2000;
    public static final Sort DEFAULT_SORT = Sort.by(Sort.Direction.DESC, "occurredAt").and(Sort.by(Sort.Direction.DESC, "id"));
    private static final Set<String> FORBIDDEN_KEY_PARTS = Set.of("password", "secret", "token", "hash", "credential");

    private final AuditEventRepository events;
    private final UserRepository users;
    private final BusinessCalendar calendar;
    private final ObjectMapper json;

    public AuditService(AuditEventRepository events, UserRepository users, BusinessCalendar calendar,
                        ObjectMapper json) {
        this.events = events;
        this.users = users;
        this.calendar = calendar;
        this.json = json;
    }

    /** Records a change made by the current user (or the scheduler) inside the change's transaction. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void record(AuditAction action, Long entityId, Map<String, ?> details) {
        write(currentActorId(), action, entityId, withChannel(details));
    }

    /**
     * A change made through an API token is attributed to the token's owner, with the token's id
     * added as {@code "via"} so it can be told apart from the same user's browser activity.
     */
    private static Map<String, ?> withChannel(Map<String, ?> details) {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (!(auth instanceof ApiTokenAuthentication token)) {
            return details;
        }
        Map<String, Object> copy = new LinkedHashMap<>(details == null ? Map.of() : details);
        copy.put("via", "API token #" + token.getTokenId());
        return copy;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void record(AuditAction action, Long entityId) {
        record(action, entityId, Map.of());
    }

    /** For events outside any business transaction (sign-in attempts): commits on its own. */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void recordStandalone(Long actorId, AuditAction action, Long entityId, Map<String, ?> details) {
        write(actorId, action, entityId, details);
    }

    @Transactional(readOnly = true)
    @PreAuthorize("hasRole('ADMIN')")
    public Page<AuditEventView> search(AuditFilter filter, Pageable pageable) {
        return events.search(filter.action(), filter.entityType(), filter.entityId(), filter.actorId(),
                        startOf(filter.from()), startOf(filter.to() == null ? null : filter.to().plusDays(1)), pageable)
                .map(AuditEventView::from);
    }

    public static Pageable pageable(Integer page, Integer size) {
        return PageRequests.of(page, size, null, Set.of(), DEFAULT_SORT);
    }

    /** Business dates are converted to UTC instants at local midnight. */
    private Instant startOf(LocalDate date) {
        return date == null ? null : date.atStartOfDay(calendar.zone()).toInstant();
    }

    private void write(Long actorId, AuditAction action, Long entityId, Map<String, ?> details) {
        events.save(new AuditEvent(actorId == null ? null : users.getReferenceById(actorId), action, entityId,
                calendar.now(), serialize(details)));
    }

    String serialize(Map<String, ?> details) {
        if (details == null || details.isEmpty()) {
            return null;
        }
        Map<String, Object> copy = new LinkedHashMap<>();
        details.forEach((key, value) -> {
            String lower = key.toLowerCase(Locale.ROOT);
            if (FORBIDDEN_KEY_PARTS.stream().anyMatch(lower::contains)) {
                throw new IllegalArgumentException("Audit details must not contain credentials: " + key);
            }
            copy.put(key, value);
        });
        try {
            String text = json.writeValueAsString(copy);
            return text.length() <= MAX_DETAILS ? text : text.substring(0, MAX_DETAILS - 1) + "…";
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Cannot serialise audit details", e);
        }
    }

    private static Long currentActorId() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        return auth != null && auth.getPrincipal() instanceof AppUserPrincipal principal ? principal.getId() : null;
    }

    /** Search criteria for the admin audit page and API; all optional; dates are inclusive business dates. */
    public record AuditFilter(AuditAction action, EntityType entityType, Long entityId, Long actorId,
                              @org.springframework.format.annotation.DateTimeFormat(
                                      iso = org.springframework.format.annotation.DateTimeFormat.ISO.DATE) LocalDate from,
                              @org.springframework.format.annotation.DateTimeFormat(
                                      iso = org.springframework.format.annotation.DateTimeFormat.ISO.DATE) LocalDate to) {
    }

    public record AuditEventView(Long id, Instant occurredAt, Long actorId, String actorName, String actorEmail,
                                 AuditAction action, EntityType entityType, Long entityId, String details) {

        static AuditEventView from(AuditEvent e) {
            var actor = e.getActor();
            return new AuditEventView(e.getId(), e.getOccurredAt(),
                    actor == null ? null : actor.getId(), actor == null ? null : actor.getDisplayName(),
                    actor == null ? null : actor.getEmail(), e.getAction(), e.getEntityType(), e.getEntityId(),
                    e.getDetails());
        }
    }
}
