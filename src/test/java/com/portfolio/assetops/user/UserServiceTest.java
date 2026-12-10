package com.portfolio.assetops.user;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.portfolio.assetops.common.BusinessRuleException;
import com.portfolio.assetops.common.ConflictException;
import com.portfolio.assetops.user.UserDtos.CreateUserForm;
import com.portfolio.assetops.user.UserDtos.UpdateUserForm;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import com.portfolio.assetops.audit.AuditService;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.util.ReflectionTestUtils;

@ExtendWith(MockitoExtension.class)
class UserServiceTest {

    @Mock
    UserRepository users;
    @Mock
    PasswordEncoder passwordEncoder;
    @Mock
    ApplicationEventPublisher events;
    @Mock
    AuditService audit;

    @InjectMocks
    UserService service;

    @Test
    void createRejectsDuplicateEmailWithoutSaving() {
        when(users.existsByEmail("dup@assetops.test")).thenReturn(true);
        CreateUserForm form = createForm(" DUP@assetops.test ");

        assertThatThrownBy(() -> service.create(form)).isInstanceOf(ConflictException.class);
        verify(users, never()).saveAndFlush(any());
    }

    @Test
    void createStoresNormalisedEmailAndEncodedPassword() {
        when(passwordEncoder.encode("a-strong-password")).thenReturn("$2a$hash");
        when(users.saveAndFlush(any(User.class))).thenAnswer(inv -> inv.getArgument(0));

        var view = service.create(createForm("New.Tech@AssetOps.test"));

        assertThat(view.email()).isEqualTo("new.tech@assetops.test");
        verify(users).saveAndFlush(org.mockito.ArgumentMatchers.argThat(u -> "$2a$hash".equals(u.getPasswordHash())));
    }

    @Test
    void adminCannotDemoteThemselves() {
        User admin = user(1L, Role.ADMIN);
        when(users.findById(1L)).thenReturn(Optional.of(admin));

        assertThatThrownBy(() -> service.update(1L, updateForm(Role.TECHNICIAN, true, 0), 1L))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("own administrator access");
        assertThat(admin.getRole()).isEqualTo(Role.ADMIN);
    }

    @Test
    void lastEnabledAdminCannotBeDisabled() {
        User admin = user(2L, Role.ADMIN);
        when(users.findById(2L)).thenReturn(Optional.of(admin));
        when(users.countByRoleAndEnabledTrue(Role.ADMIN)).thenReturn(1L);

        assertThatThrownBy(() -> service.update(2L, updateForm(Role.ADMIN, false, 0), 99L))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("At least one enabled administrator");
    }

    @Test
    void staleVersionIsRejected() {
        when(users.findById(3L)).thenReturn(Optional.of(user(3L, Role.TECHNICIAN)));

        assertThatThrownBy(() -> service.update(3L, updateForm(Role.TECHNICIAN, true, 7), 99L))
                .isInstanceOf(ObjectOptimisticLockingFailureException.class);
    }

    @Test
    void shortNewPasswordIsRejected() {
        when(users.findById(4L)).thenReturn(Optional.of(user(4L, Role.TECHNICIAN)));
        UpdateUserForm form = updateForm(Role.TECHNICIAN, true, 0);
        form.setNewPassword("short");

        assertThatThrownBy(() -> service.update(4L, form, 99L))
                .isInstanceOf(BusinessRuleException.class)
                .extracting("field").isEqualTo("newPassword");
    }

    @Test
    void roleChangePublishesAccessChangedEvent() {
        when(users.findById(5L)).thenReturn(Optional.of(user(5L, Role.TECHNICIAN)));

        service.update(5L, updateForm(Role.SUPERVISOR, true, 0), 99L);

        verify(events).publishEvent(new UserAccessChangedEvent(5L));
    }

    @Test
    void displayNameOnlyChangeDoesNotRevokeSessions() {
        when(users.findById(6L)).thenReturn(Optional.of(user(6L, Role.TECHNICIAN)));

        service.update(6L, updateForm(Role.TECHNICIAN, true, 0), 99L);

        verifyNoInteractions(events);
    }

    private static User user(long id, Role role) {
        User user = new User("u" + id + "@assetops.test", "$2a$hash", "User " + id, role);
        ReflectionTestUtils.setField(user, "id", id);
        return user;
    }

    private static CreateUserForm createForm(String email) {
        CreateUserForm form = new CreateUserForm();
        form.setEmail(email);
        form.setDisplayName("New Tech");
        form.setRole(Role.TECHNICIAN);
        form.setPassword("a-strong-password");
        return form;
    }

    private static UpdateUserForm updateForm(Role role, boolean enabled, long version) {
        UpdateUserForm form = new UpdateUserForm();
        form.setDisplayName("Renamed");
        form.setRole(role);
        form.setEnabled(enabled);
        form.setVersion(version);
        return form;
    }
}
