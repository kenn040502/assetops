package com.portfolio.assetops.user;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/** Request and response shapes for the user module. JPA entities are never exposed directly. */
public final class UserDtos {

    private UserDtos() {
    }

    /** Read model: deliberately excludes the password hash. */
    public record UserView(Long id, String email, String displayName, Role role, boolean enabled, long version) {

        public static UserView from(User user) {
            return new UserView(user.getId(), user.getEmail(), user.getDisplayName(), user.getRole(),
                    user.isEnabled(), user.getVersion());
        }
    }

    /** Admin form for creating an account. Mutable so Thymeleaf can bind form fields. */
    public static class CreateUserForm {

        @NotBlank
        @Email
        @Size(max = 254)
        private String email;

        @NotBlank
        @Size(max = 100)
        private String displayName;

        @NotNull
        private Role role = Role.TECHNICIAN;

        @NotBlank
        @Size(min = 12, max = 72, message = "must be between 12 and 72 characters")
        private String password;

        public String getEmail() {
            return email;
        }

        public void setEmail(String email) {
            this.email = email;
        }

        public String getDisplayName() {
            return displayName;
        }

        public void setDisplayName(String displayName) {
            this.displayName = displayName;
        }

        public Role getRole() {
            return role;
        }

        public void setRole(Role role) {
            this.role = role;
        }

        public String getPassword() {
            return password;
        }

        public void setPassword(String password) {
            this.password = password;
        }
    }

    /**
     * Admin form for editing an account. {@code newPassword} is optional: blank keeps the
     * current password. {@code version} carries the optimistic-lock value the admin saw.
     */
    public static class UpdateUserForm {

        @NotBlank
        @Size(max = 100)
        private String displayName;

        @NotNull
        private Role role;

        private boolean enabled;

        @Size(max = 72)
        private String newPassword;

        private long version;

        public static UpdateUserForm from(User user) {
            UpdateUserForm form = new UpdateUserForm();
            form.displayName = user.getDisplayName();
            form.role = user.getRole();
            form.enabled = user.isEnabled();
            form.version = user.getVersion();
            return form;
        }

        public String getDisplayName() {
            return displayName;
        }

        public void setDisplayName(String displayName) {
            this.displayName = displayName;
        }

        public Role getRole() {
            return role;
        }

        public void setRole(Role role) {
            this.role = role;
        }

        public boolean isEnabled() {
            return enabled;
        }

        public void setEnabled(boolean enabled) {
            this.enabled = enabled;
        }

        public String getNewPassword() {
            return newPassword;
        }

        public void setNewPassword(String newPassword) {
            this.newPassword = newPassword;
        }

        public long getVersion() {
            return version;
        }

        public void setVersion(long version) {
            this.version = version;
        }
    }
}
