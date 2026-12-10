package com.portfolio.assetops.maintenance;

import static com.portfolio.assetops.common.LenientParams.toLong;

import com.portfolio.assetops.asset.AssetService;
import com.portfolio.assetops.asset.SiteService;
import com.portfolio.assetops.common.BusinessRuleException;
import com.portfolio.assetops.maintenance.MaintenanceDtos.GenerationResult;
import com.portfolio.assetops.maintenance.MaintenanceDtos.PlanFilter;
import com.portfolio.assetops.maintenance.MaintenanceDtos.PlanForm;
import com.portfolio.assetops.maintenance.MaintenanceDtos.PlanView;
import com.portfolio.assetops.security.AppUserPrincipal;
import com.portfolio.assetops.user.Role;
import com.portfolio.assetops.workorder.Priority;
import com.portfolio.assetops.workorder.WorkOrderDtos.WorkOrderFilter;
import com.portfolio.assetops.workorder.WorkOrderService;
import jakarta.validation.Valid;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.validation.BindingResult;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;
import org.springframework.web.util.UriComponentsBuilder;

/** Server-rendered maintenance plan pages. */
@Controller
public class MaintenancePlanWebController {

    private final MaintenancePlanService service;
    private final AssetService assetService;
    private final SiteService siteService;
    private final WorkOrderService workOrderService;

    public MaintenancePlanWebController(MaintenancePlanService service, AssetService assetService,
                                        SiteService siteService, WorkOrderService workOrderService) {
        this.service = service;
        this.assetService = assetService;
        this.siteService = siteService;
        this.workOrderService = workOrderService;
    }

    @ModelAttribute
    void referenceData(Model model) {
        model.addAttribute("priorities", Priority.values());
    }

    @GetMapping("/maintenance-plans")
    String list(@RequestParam(required = false) String assetId,
                @RequestParam(required = false) String siteId,
                @RequestParam(required = false) String status,
                @RequestParam(required = false) String dueSoon,
                @RequestParam(required = false) Integer page,
                @RequestParam(required = false) Integer size,
                @RequestParam(required = false) String sort,
                @AuthenticationPrincipal AppUserPrincipal actor, Model model) {
        Boolean active = "active".equals(status) ? Boolean.TRUE : "inactive".equals(status) ? Boolean.FALSE : null;
        boolean soon = "true".equals(dueSoon);
        PlanFilter filter = new PlanFilter(toLong(assetId), toLong(siteId), active,
                soon ? service.horizonEnd() : null);
        model.addAttribute("filter", filter);
        model.addAttribute("status", active == null ? "" : status);
        model.addAttribute("dueSoon", soon);
        model.addAttribute("results", service.search(filter, MaintenancePlanService.pageable(page, size, sort)));
        model.addAttribute("pageBase", pageBase(filter, active == null ? null : status, soon, size, sort));
        model.addAttribute("sites", siteService.listAll());
        model.addAttribute("canManage", isManager(actor));
        return "maintenance-plans/list";
    }

    @GetMapping("/maintenance-plans/new")
    String createForm(@RequestParam(required = false) Long assetId, Model model) {
        PlanForm form = new PlanForm();
        form.setAssetId(assetId);
        model.addAttribute("form", form);
        return formPage(model, null);
    }

    @PostMapping("/maintenance-plans")
    String create(@Valid @ModelAttribute("form") PlanForm form, BindingResult binding,
                  @AuthenticationPrincipal AppUserPrincipal actor, Model model, RedirectAttributes redirect) {
        if (!binding.hasErrors()) {
            try {
                PlanView created = service.create(form, actor);
                redirect.addFlashAttribute("success", "Maintenance plan created.");
                return "redirect:/maintenance-plans/" + created.id();
            } catch (BusinessRuleException e) {
                binding.rejectValue(e.getField(), "rule", e.getMessage());
            }
        }
        return formPage(model, null);
    }

    @GetMapping("/maintenance-plans/{id}")
    String detail(@PathVariable long id, @AuthenticationPrincipal AppUserPrincipal actor, Model model) {
        model.addAttribute("plan", service.get(id));
        model.addAttribute("orders", workOrderService.search(WorkOrderFilter.forPlan(id),
                WorkOrderService.pageable(0, 10, "dueDate,desc"), actor));
        model.addAttribute("horizonEnd", service.horizonEnd());
        model.addAttribute("canManage", isManager(actor));
        return "maintenance-plans/detail";
    }

    @GetMapping("/maintenance-plans/{id}/edit")
    String editForm(@PathVariable long id, Model model) {
        PlanView plan = service.get(id);
        model.addAttribute("form", PlanForm.from(plan));
        return formPage(model, plan);
    }

    @PostMapping("/maintenance-plans/{id}")
    String update(@PathVariable long id, @Valid @ModelAttribute("form") PlanForm form, BindingResult binding,
                  Model model, RedirectAttributes redirect) {
        if (form.getVersion() == null) {
            binding.reject("version", "The form is missing its version; reload the page.");
        }
        if (!binding.hasErrors()) {
            try {
                service.update(id, form.toPatch());
                redirect.addFlashAttribute("success", "Maintenance plan updated.");
                return "redirect:/maintenance-plans/" + id;
            } catch (BusinessRuleException e) {
                binding.rejectValue(e.getField(), "rule", e.getMessage());
            }
        }
        return formPage(model, service.get(id));
    }

    @PostMapping("/maintenance-plans/{id}/generate")
    String generate(@PathVariable long id, @AuthenticationPrincipal AppUserPrincipal actor,
                    RedirectAttributes redirect) {
        GenerationResult result = service.generate(id, actor);
        long created = result.createdCount();
        String message = created == 0 ? "Nothing to generate: no occurrence is due before the horizon."
                : created + " work order(s) generated.";
        if (result.limitReached()) {
            message += " The catch-up limit was reached; generate again to continue.";
        }
        redirect.addFlashAttribute("success", message);
        return "redirect:/maintenance-plans/" + id;
    }

    private String formPage(Model model, PlanView plan) {
        model.addAttribute("plan", plan);
        if (plan == null) {
            model.addAttribute("assets", assetService.listServiceable());
        }
        return plan == null ? "maintenance-plans/create" : "maintenance-plans/edit";
    }

    private static boolean isManager(AppUserPrincipal actor) {
        return actor.hasRole(Role.ADMIN) || actor.hasRole(Role.SUPERVISOR);
    }

    private static String pageBase(PlanFilter f, String status, boolean dueSoon, Integer size, String sort) {
        UriComponentsBuilder b = UriComponentsBuilder.fromPath("/maintenance-plans");
        if (f.assetId() != null) {
            b.queryParam("assetId", f.assetId());
        }
        if (f.siteId() != null) {
            b.queryParam("siteId", f.siteId());
        }
        if (status != null) {
            b.queryParam("status", status);
        }
        if (dueSoon) {
            b.queryParam("dueSoon", true);
        }
        if (size != null) {
            b.queryParam("size", size);
        }
        if (sort != null && !sort.isBlank()) {
            b.queryParam("sort", sort);
        }
        return b.build().encode().toUriString();
    }
}
