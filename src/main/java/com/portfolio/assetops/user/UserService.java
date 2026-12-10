package com.portfolio.assetops.user;

import com.portfolio.assetops.common.BusinessRuleException;
import com.portfolio.assetops.common.ConflictException;
import com.portfolio.assetops.common.NotFoundException;
import com.portfolio.assetops.user.UserDtos.CreateUserForm;
import com.portfolio.assetops.user.UserDtos.UpdateUserForm;
import com.portfolio.assetops.user.UserDtos.UserView;
import java.util.List;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * User administration. Every mutating method is admin-only at the service layer as well as
 * at the URL layer, so authorization does not depend on which controller is used.
 */
@Service
@Transactional(readOnly = true)
public class UserService {

    static final int MIN_PASSWORD_LENGTH = 12;

    private final UserRepository users;
    private final PasswordEncoder passwordEncoder;
    private final ApplicationEventPublisher events;

    public UserService(UserRepository users, PasswordEncoder passwordEncoder, ApplicationEventPublisher events) {
        this.users = users;
        this.passwordEncoder = passwordEncoder;
        this.events = events;
    }

    @PreAuthorize("hasRole('ADMIN')")
    public List<UserView> listAll() {
        return users.findAllByOrderByDisplayNameAsc().stream().map(UserView::from).toList();
    }

    @PreAuthorize("hasRole('ADMIN')")
    public User get(long id) {
        return users.findById(id).orElseThrow(() -> new NotFoundException("User", id));
    }

    /** Enabled technicians, used to populate assignment drop-downs. */
    public List<UserView> activeTechnicians() {
        return users.findByRoleAndEnabledTrueOrderByDisplayNameAsc(Role.TECHNICIAN).stream()
                .map(UserView::from).toList();
    }

    @Transactional
    @PreAuthorize("hasRole('ADMIN')")
    public UserView create(CreateUserForm form) {
        String email = User.normalizeEmail(form.getEmail());
        if (users.existsByEmail(email)) {
            throw new ConflictException("A user with this email already exists");
        }
        User user = new User(email, passwordEncoder.encode(form.getPassword()), form.getDisplayName(), form.getRole());
        try {
            return UserView.from(users.saveAndFlush(user));
        } catch (DataIntegrityViolationException e) {
            // Lost a race with a concurrent insert of the same email: the unique key is the source of truth.
            throw new ConflictException("A user with this email already exists");
        }
    }

    @Transactional
    @PreAuthorize("hasRole('ADMIN')")
    public UserView update(long id, UpdateUserForm form, long actingUserId) {
        User user = get(id);
        if (user.getVersion() != form.getVersion()) {
            throw new ObjectOptimisticLockingFailureException(User.class, id);
        }
        boolean demotesOrDisables = user.getRole() == Role.ADMIN
                && (form.getRole() != Role.ADMIN || !form.isEnabled());
        if (demotesOrDisables && id == actingUserId) {
            throw new BusinessRuleException("role", "You cannot remove your own administrator access");
        }
        if (demotesOrDisables && user.isEnabled() && users.countByRoleAndEnabledTrue(Role.ADMIN) <= 1) {
            throw new BusinessRuleException("role", "At least one enabled administrator is required");
        }

        boolean accessChanged = user.getRole() != form.getRole() || user.isEnabled() != form.isEnabled();
        user.updateProfile(form.getDisplayName(), form.getRole(), form.isEnabled());

        String newPassword = form.getNewPassword();
        if (newPassword != null && !newPassword.isBlank()) {
            if (newPassword.length() < MIN_PASSWORD_LENGTH) {
                throw new BusinessRuleException("newPassword",
                        "must be at least " + MIN_PASSWORD_LENGTH + " characters");
            }
            user.changePasswordHash(passwordEncoder.encode(newPassword));
            accessChanged = true;
        }
        users.flush();

        if (accessChanged) {
            // Signed-in sessions of this user are expired so the change applies immediately,
            // not only at their next login.
            events.publishEvent(new UserAccessChangedEvent(user.getId()));
        }
        return UserView.from(user);
    }
}
