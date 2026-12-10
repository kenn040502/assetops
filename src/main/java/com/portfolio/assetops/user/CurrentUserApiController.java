package com.portfolio.assetops.user;

import com.portfolio.assetops.security.AppUserPrincipal;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1")
public class CurrentUserApiController {

    public record CurrentUser(long id, String email, String displayName, Role role) {
    }

    /** Identity of the caller; useful for clients and as an authentication smoke test. */
    @GetMapping("/me")
    CurrentUser me(@AuthenticationPrincipal AppUserPrincipal principal) {
        return new CurrentUser(principal.getId(), principal.getUsername(), principal.getDisplayName(),
                principal.getRole());
    }
}
