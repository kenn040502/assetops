package com.portfolio.assetops.reporting;

import com.portfolio.assetops.common.BusinessCalendar;
import com.portfolio.assetops.security.AppUserPrincipal;
import com.portfolio.assetops.user.Role;
import java.util.List;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;

/**
 * Landing page after login. Phase 1 shows the signed-in identity, business date and the
 * caller's permissions; operational metrics are added with the reporting module.
 */
@Controller
public class DashboardController {

    record Permission(String action, boolean allowed) {
    }

    private final BusinessCalendar calendar;

    public DashboardController(BusinessCalendar calendar) {
        this.calendar = calendar;
    }

    @GetMapping("/")
    String dashboard(@AuthenticationPrincipal AppUserPrincipal user, Model model) {
        model.addAttribute("businessDate", calendar.today());
        model.addAttribute("businessZone", calendar.zone());
        model.addAttribute("permissions", permissionsFor(user.getRole()));
        return "dashboard";
    }

    /** Mirrors the permission matrix in the specification (section 3). Enforcement lives in the services. */
    static List<Permission> permissionsFor(Role role) {
        boolean manager = role == Role.ADMIN || role == Role.SUPERVISOR;
        return List.of(
                new Permission("Manage users and roles", role == Role.ADMIN),
                new Permission("Create and edit assets and maintenance plans", manager),
                new Permission("View assets", true),
                new Permission("Create and assign work orders", manager),
                new Permission("Start and complete own assigned work", role == Role.TECHNICIAN),
                new Permission("Verify or reopen completed work", manager),
                new Permission("View reports", manager));
    }
}
