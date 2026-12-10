package com.portfolio.assetops.user;

import com.portfolio.assetops.common.BusinessRuleException;
import com.portfolio.assetops.common.ConflictException;
import com.portfolio.assetops.security.AppUserPrincipal;
import com.portfolio.assetops.user.UserDtos.CreateUserForm;
import com.portfolio.assetops.user.UserDtos.UpdateUserForm;
import com.portfolio.assetops.user.UserDtos.UserView;
import jakarta.validation.Valid;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.validation.BindingResult;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

/** Admin-only user management pages (URL rule in SecurityConfig and {@code @PreAuthorize} in the service). */
@Controller
@RequestMapping("/admin/users")
public class UserAdminController {

    private final UserService userService;

    public UserAdminController(UserService userService) {
        this.userService = userService;
    }

    @ModelAttribute("roles")
    Role[] roles() {
        return Role.values();
    }

    @GetMapping
    String list(Model model) {
        model.addAttribute("users", userService.listAll());
        return "admin/users/list";
    }

    @GetMapping("/new")
    String createForm(Model model) {
        model.addAttribute("form", new CreateUserForm());
        return "admin/users/create";
    }

    @PostMapping
    String create(@Valid @ModelAttribute("form") CreateUserForm form, BindingResult binding,
                  RedirectAttributes redirect) {
        if (binding.hasErrors()) {
            return "admin/users/create";
        }
        try {
            UserView created = userService.create(form);
            redirect.addFlashAttribute("success", "User " + created.email() + " created.");
            return "redirect:/admin/users";
        } catch (ConflictException e) {
            binding.rejectValue("email", "duplicate", e.getMessage());
            return "admin/users/create";
        }
    }

    @GetMapping("/{id}/edit")
    String editForm(@PathVariable long id, Model model) {
        User user = userService.get(id);
        model.addAttribute("user", UserView.from(user));
        model.addAttribute("form", UpdateUserForm.from(user));
        return "admin/users/edit";
    }

    @PostMapping("/{id}")
    String update(@PathVariable long id, @Valid @ModelAttribute("form") UpdateUserForm form, BindingResult binding,
                  @AuthenticationPrincipal AppUserPrincipal principal, Model model,
                  RedirectAttributes redirect) {
        if (!binding.hasErrors()) {
            try {
                UserView updated = userService.update(id, form, principal.getId());
                redirect.addFlashAttribute("success", "User " + updated.email() + " updated.");
                return "redirect:/admin/users";
            } catch (BusinessRuleException e) {
                binding.rejectValue(e.getField(), "rule", e.getMessage());
            }
        }
        model.addAttribute("user", UserView.from(userService.get(id)));
        return "admin/users/edit";
    }
}
