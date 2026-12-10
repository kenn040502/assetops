package com.portfolio.assetops.workorder;

import static com.portfolio.assetops.common.LenientParams.toEnum;
import static com.portfolio.assetops.common.LenientParams.toLong;
import static com.portfolio.assetops.common.LenientParams.toTrueOrNull;

import com.portfolio.assetops.asset.AssetService;
import com.portfolio.assetops.asset.SiteService;
import com.portfolio.assetops.common.BusinessRuleException;
import com.portfolio.assetops.security.AppUserPrincipal;
import com.portfolio.assetops.user.Role;
import com.portfolio.assetops.user.UserService;
import com.portfolio.assetops.workorder.WorkOrderDtos.AssignRequest;
import com.portfolio.assetops.workorder.WorkOrderDtos.CompleteRequest;
import com.portfolio.assetops.workorder.WorkOrderDtos.CreateWorkOrderRequest;
import com.portfolio.assetops.workorder.WorkOrderDtos.ReasonRequest;
import com.portfolio.assetops.workorder.WorkOrderDtos.VersionRequest;
import com.portfolio.assetops.workorder.WorkOrderDtos.WorkOrderFilter;
import com.portfolio.assetops.workorder.WorkOrderDtos.WorkOrderView;
import jakarta.validation.Valid;
import java.util.function.Supplier;
import org.springframework.data.domain.Page;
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

/** Server-rendered work order pages. Every action is a plain form POST; no JavaScript required. */
@Controller
public class WorkOrderWebController {

    private final WorkOrderService service;
    private final AssetService assetService;
    private final SiteService siteService;
    private final UserService userService;

    public WorkOrderWebController(WorkOrderService service, AssetService assetService, SiteService siteService,
                                  UserService userService) {
        this.service = service;
        this.assetService = assetService;
        this.siteService = siteService;
        this.userService = userService;
    }

    @ModelAttribute
    void referenceData(Model model) {
        model.addAttribute("statuses", WorkOrderStatus.values());
        model.addAttribute("priorities", Priority.values());
        model.addAttribute("types", WorkOrderType.values());
    }

    // ---- lists ----------------------------------------------------------------------------

    @GetMapping("/work-orders")
    String list(@RequestParam(required = false) String status,
                @RequestParam(required = false) String active,
                @RequestParam(required = false) String assetId,
                @RequestParam(required = false) String siteId,
                @RequestParam(required = false) String assigneeId,
                @RequestParam(required = false) String priority,
                @RequestParam(required = false) String type,
                @RequestParam(required = false) String overdue,
                @RequestParam(required = false) String planId,
                @RequestParam(required = false) Integer page,
                @RequestParam(required = false) Integer size,
                @RequestParam(required = false) String sort,
                @AuthenticationPrincipal AppUserPrincipal actor, Model model) {
        WorkOrderFilter filter = new WorkOrderFilter(toEnum(WorkOrderStatus.class, status), toTrueOrNull(active),
                toLong(assetId), toLong(siteId), toLong(assigneeId), toEnum(WorkOrderType.class, type),
                toEnum(Priority.class, priority), toTrueOrNull(overdue), null, null, toLong(planId));
        Page<WorkOrderView> results = service.search(filter, WorkOrderService.pageable(page, size, sort), actor);

        model.addAttribute("filter", filter);
        model.addAttribute("results", results);
        model.addAttribute("pageBase", pageBase(filter, size, sort));
        model.addAttribute("sites", siteService.listAll());
        model.addAttribute("canManage", isManager(actor));
        if (isManager(actor)) {
            model.addAttribute("technicians", userService.activeTechnicians());
        }
        return "work-orders/list";
    }

    /** Technician's queue: outstanding assignments by due date, plus work awaiting verification. */
    @GetMapping("/my-work")
    String myWork(@AuthenticationPrincipal AppUserPrincipal actor, Model model) {
        if (!actor.hasRole(Role.TECHNICIAN)) {
            return "redirect:/work-orders?active=true";
        }
        model.addAttribute("queue", service.search(WorkOrderFilter.activeFor(actor.getId()),
                WorkOrderService.pageable(0, 100, "dueDate,asc"), actor));
        WorkOrderFilter awaiting = new WorkOrderFilter(WorkOrderStatus.COMPLETED, null, null, null, actor.getId(),
                null, null, null, null, null, null);
        model.addAttribute("awaiting", service.search(awaiting,
                WorkOrderService.pageable(0, 10, "updatedAt,desc"), actor));
        return "work-orders/my-work";
    }

    // ---- create ---------------------------------------------------------------------------

    @GetMapping("/work-orders/new")
    String createForm(@RequestParam(required = false) Long assetId, Model model) {
        CreateWorkOrderRequest form = new CreateWorkOrderRequest();
        form.setAssetId(assetId);
        model.addAttribute("form", form);
        return createPage(model);
    }

    @PostMapping("/work-orders")
    String create(@Valid @ModelAttribute("form") CreateWorkOrderRequest form, BindingResult binding,
                  @AuthenticationPrincipal AppUserPrincipal actor, Model model, RedirectAttributes redirect) {
        if (!binding.hasErrors()) {
            try {
                WorkOrderView created = service.create(form, actor);
                redirect.addFlashAttribute("success", "Work order #" + created.id() + " created"
                        + (created.assigneeName() == null ? "." : " and assigned to " + created.assigneeName() + "."));
                return "redirect:/work-orders/" + created.id();
            } catch (BusinessRuleException e) {
                binding.rejectValue(e.getField(), "rule", e.getMessage());
            }
        }
        return createPage(model);
    }

    private String createPage(Model model) {
        model.addAttribute("assets", assetService.listServiceable());
        model.addAttribute("technicians", userService.activeTechnicians());
        return "work-orders/create";
    }

    // ---- detail and actions ---------------------------------------------------------------

    @GetMapping("/work-orders/{id}")
    String detail(@PathVariable long id, @AuthenticationPrincipal AppUserPrincipal actor, Model model) {
        WorkOrderView order = service.get(id, actor);
        model.addAttribute("order", order);
        model.addAttribute("canManage", isManager(actor));
        model.addAttribute("isAssignee", actor.hasRole(Role.TECHNICIAN) && order.assigneeId() != null
                && order.assigneeId() == actor.getId());
        if (isManager(actor)) {
            model.addAttribute("technicians", userService.activeTechnicians());
        }
        return "work-orders/detail";
    }

    @PostMapping("/work-orders/{id}/assign")
    String assign(@PathVariable long id, @RequestParam(required = false) Long assigneeId, @RequestParam long version,
                  @AuthenticationPrincipal AppUserPrincipal actor, RedirectAttributes redirect) {
        if (assigneeId == null) {
            redirect.addFlashAttribute("failure", "Choose a technician to assign.");
            return "redirect:/work-orders/" + id;
        }
        return act(id, redirect, () -> service.assign(id, new AssignRequest(assigneeId, version), actor),
                "Work order assigned.");
    }

    @PostMapping("/work-orders/{id}/start")
    String start(@PathVariable long id, @RequestParam long version,
                 @AuthenticationPrincipal AppUserPrincipal actor, RedirectAttributes redirect) {
        return act(id, redirect, () -> service.start(id, new VersionRequest(version), actor), "Work started.");
    }

    @PostMapping("/work-orders/{id}/complete")
    String complete(@PathVariable long id, @RequestParam(required = false) String completionNotes,
                    @RequestParam long version, @AuthenticationPrincipal AppUserPrincipal actor,
                    RedirectAttributes redirect) {
        return act(id, redirect, () -> service.complete(id, new CompleteRequest(completionNotes, version), actor),
                "Work completed and sent for verification.");
    }

    @PostMapping("/work-orders/{id}/verify")
    String verify(@PathVariable long id, @RequestParam long version,
                  @AuthenticationPrincipal AppUserPrincipal actor, RedirectAttributes redirect) {
        return act(id, redirect, () -> service.verify(id, new VersionRequest(version), actor), "Work verified.");
    }

    /** Confirmation page with a mandatory reason for cancel or reopen. */
    @GetMapping({"/work-orders/{id}/cancel", "/work-orders/{id}/reopen"})
    String reasonForm(@PathVariable long id, @AuthenticationPrincipal AppUserPrincipal actor,
                      jakarta.servlet.http.HttpServletRequest request, Model model) {
        model.addAttribute("order", service.get(id, actor));
        model.addAttribute("action", request.getRequestURI().endsWith("/cancel") ? "cancel" : "reopen");
        return "work-orders/reason";
    }

    @PostMapping("/work-orders/{id}/cancel")
    String cancel(@PathVariable long id, @RequestParam(required = false) String reason, @RequestParam long version,
                  @AuthenticationPrincipal AppUserPrincipal actor, RedirectAttributes redirect) {
        return act(id, redirect, () -> service.cancel(id, new ReasonRequest(reason, version), actor),
                "Work order cancelled.");
    }

    @PostMapping("/work-orders/{id}/reopen")
    String reopen(@PathVariable long id, @RequestParam(required = false) String reason, @RequestParam long version,
                  @AuthenticationPrincipal AppUserPrincipal actor, RedirectAttributes redirect) {
        return act(id, redirect, () -> service.reopen(id, new ReasonRequest(reason, version), actor),
                "Work order reopened and returned to the technician.");
    }

    /**
     * Runs an action and redirects back to the order (post/redirect/get). Missing input becomes a
     * flash message; invalid transitions and stale versions propagate to the 409 error page.
     */
    private static String act(long id, RedirectAttributes redirect, Supplier<WorkOrderView> action, String done) {
        try {
            action.get();
            redirect.addFlashAttribute("success", done);
        } catch (BusinessRuleException e) {
            redirect.addFlashAttribute("failure", label(e.getField()) + " " + e.getMessage() + ".");
        }
        return "redirect:/work-orders/" + id;
    }

    private static String label(String field) {
        return switch (field == null ? "" : field) {
            case "completionNotes" -> "Completion notes";
            case "reason" -> "A reason";
            case "assigneeId" -> "The assignee";
            default -> "Input";
        };
    }

    private static boolean isManager(AppUserPrincipal actor) {
        return actor.hasRole(Role.ADMIN) || actor.hasRole(Role.SUPERVISOR);
    }

    static String pageBase(WorkOrderFilter f, Integer size, String sort) {
        UriComponentsBuilder b = UriComponentsBuilder.fromPath("/work-orders");
        if (f.status() != null) {
            b.queryParam("status", f.status());
        }
        if (Boolean.TRUE.equals(f.active())) {
            b.queryParam("active", true);
        }
        if (f.assetId() != null) {
            b.queryParam("assetId", f.assetId());
        }
        if (f.siteId() != null) {
            b.queryParam("siteId", f.siteId());
        }
        if (f.assigneeId() != null) {
            b.queryParam("assigneeId", f.assigneeId());
        }
        if (f.type() != null) {
            b.queryParam("type", f.type());
        }
        if (f.priority() != null) {
            b.queryParam("priority", f.priority());
        }
        if (Boolean.TRUE.equals(f.overdue())) {
            b.queryParam("overdue", true);
        }
        if (f.planId() != null) {
            b.queryParam("planId", f.planId());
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
