package com.portfolio.assetops.apitoken;

import com.portfolio.assetops.apitoken.ApiTokenDtos.CreateTokenForm;
import com.portfolio.assetops.apitoken.ApiTokenDtos.CreatedToken;
import com.portfolio.assetops.apitoken.ApiTokenDtos.TokenView;
import com.portfolio.assetops.common.BusinessRuleException;
import com.portfolio.assetops.security.AppUserPrincipal;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import java.util.List;
import org.springframework.http.HttpHeaders;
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

/**
 * {@code /api-tokens}: managers create tokens for their own account and revoke them; admins also see
 * and revoke everyone else's. The new token is rendered directly in the response to the create request
 * (not stored in the session for a redirect) with {@code Cache-Control: no-store}, so the only copy
 * is the one on the user's screen.
 */
@Controller
@RequestMapping("/api-tokens")
public class ApiTokenWebController {

    private final ApiTokenService tokens;

    public ApiTokenWebController(ApiTokenService tokens) {
        this.tokens = tokens;
    }

    @ModelAttribute("allScopes")
    ApiScope[] allScopes() {
        return ApiScope.values();
    }

    @ModelAttribute("expiryChoices")
    List<Integer> expiryChoices() {
        return ApiTokenDtos.EXPIRY_CHOICES;
    }

    @GetMapping
    String list(@AuthenticationPrincipal AppUserPrincipal principal, Model model) {
        model.addAttribute("form", new CreateTokenForm());
        return listPage(principal, model);
    }

    @PostMapping
    String create(@Valid @ModelAttribute("form") CreateTokenForm form, BindingResult binding,
                  @AuthenticationPrincipal AppUserPrincipal principal, Model model, HttpServletResponse response) {
        if (!binding.hasErrors()) {
            try {
                CreatedToken created = tokens.create(form, principal);
                response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
                model.addAttribute("created", created);
                return "api-tokens/created";
            } catch (BusinessRuleException e) {
                binding.rejectValue(e.getField(), "rule", e.getMessage());
            }
        }
        return listPage(principal, model);
    }

    @PostMapping("/{id}/revoke")
    String revoke(@PathVariable long id, @AuthenticationPrincipal AppUserPrincipal principal,
                  RedirectAttributes redirect) {
        TokenView token = tokens.revoke(id, principal);
        redirect.addFlashAttribute("success", "Token “" + token.name() + "” is revoked.");
        return "redirect:/api-tokens";
    }

    private String listPage(AppUserPrincipal principal, Model model) {
        model.addAttribute("tokens", tokens.listVisible(principal));
        return "api-tokens/list";
    }
}
