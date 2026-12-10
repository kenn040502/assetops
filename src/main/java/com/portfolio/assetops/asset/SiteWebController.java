package com.portfolio.assetops.asset;

import com.portfolio.assetops.asset.AssetDtos.SiteForm;
import com.portfolio.assetops.asset.AssetDtos.SiteView;
import com.portfolio.assetops.common.ConflictException;
import jakarta.validation.Valid;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.validation.BindingResult;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

/** Site list and creation for administrators and supervisors. */
@Controller
@RequestMapping("/sites")
public class SiteWebController {

    private final SiteService siteService;

    public SiteWebController(SiteService siteService) {
        this.siteService = siteService;
    }

    @GetMapping
    String list(Model model) {
        model.addAttribute("sites", siteService.listAll());
        model.addAttribute("form", new SiteForm());
        return "sites/list";
    }

    @PostMapping
    String create(@Valid @ModelAttribute("form") SiteForm form, BindingResult binding, Model model,
                  RedirectAttributes redirect) {
        if (!binding.hasErrors()) {
            try {
                SiteView created = siteService.create(form);
                redirect.addFlashAttribute("success", "Site " + created.code() + " created.");
                return "redirect:/sites";
            } catch (ConflictException e) {
                binding.rejectValue("code", "duplicate", e.getMessage());
            }
        }
        model.addAttribute("sites", siteService.listAll());
        return "sites/list";
    }
}
