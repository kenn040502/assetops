package com.portfolio.assetops.inspection;

import static com.portfolio.assetops.common.LenientParams.toEnum;
import static com.portfolio.assetops.common.LenientParams.toLong;
import static com.portfolio.assetops.common.LenientParams.toTrueOrNull;

import com.portfolio.assetops.asset.AssetService;
import com.portfolio.assetops.asset.SiteService;
import com.portfolio.assetops.common.BusinessCalendar;
import com.portfolio.assetops.common.BusinessRuleException;
import com.portfolio.assetops.inspection.InspectionDtos.CorrectiveOrderRequest;
import com.portfolio.assetops.inspection.InspectionDtos.InspectionFilter;
import com.portfolio.assetops.inspection.InspectionDtos.InspectionView;
import com.portfolio.assetops.inspection.InspectionDtos.RecordInspectionRequest;
import com.portfolio.assetops.security.AppUserPrincipal;
import com.portfolio.assetops.user.Role;
import com.portfolio.assetops.user.UserService;
import com.portfolio.assetops.workorder.Priority;
import com.portfolio.assetops.workorder.WorkOrderDtos.WorkOrderView;
import jakarta.validation.Valid;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;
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

/** Server-rendered inspection pages: history with filters, record form, detail with corrective action. */
@Controller
public class InspectionWebController {

    private final InspectionService service;
    private final AssetService assetService;
    private final SiteService siteService;
    private final UserService userService;
    private final BusinessCalendar calendar;

    public InspectionWebController(InspectionService service, AssetService assetService, SiteService siteService,
                                   UserService userService, BusinessCalendar calendar) {
        this.service = service;
        this.assetService = assetService;
        this.siteService = siteService;
        this.userService = userService;
        this.calendar = calendar;
    }

    @ModelAttribute
    void referenceData(Model model) {
        model.addAttribute("outcomes", InspectionOutcome.values());
        model.addAttribute("priorities", Priority.values());
    }

    @GetMapping("/inspections")
    String list(@RequestParam(required = false) String assetId,
                @RequestParam(required = false) String siteId,
                @RequestParam(required = false) String outcome,
                @RequestParam(required = false) String awaitingCorrection,
                @RequestParam(required = false) String from,
                @RequestParam(required = false) String to,
                @RequestParam(required = false) Integer page,
                @RequestParam(required = false) Integer size,
                @RequestParam(required = false) String sort,
                Model model) {
        InspectionFilter filter = new InspectionFilter(toLong(assetId), toLong(siteId),
                toEnum(InspectionOutcome.class, outcome), toTrueOrNull(awaitingCorrection), toDate(from), toDate(to));
        model.addAttribute("filter", filter);
        model.addAttribute("results", service.search(filter, InspectionService.pageable(page, size, sort)));
        model.addAttribute("pageBase", pageBase(filter, size, sort));
        model.addAttribute("sites", siteService.listAll());
        return "inspections/list";
    }

    @GetMapping("/inspections/new")
    String recordForm(@RequestParam(required = false) Long assetId, Model model) {
        RecordInspectionRequest form = new RecordInspectionRequest();
        form.setAssetId(assetId);
        form.setInspectedAt(calendar.toBusinessTime(calendar.now()).toLocalDateTime().truncatedTo(ChronoUnit.MINUTES));
        model.addAttribute("form", form);
        return recordPage(model);
    }

    @PostMapping("/inspections")
    String record(@Valid @ModelAttribute("form") RecordInspectionRequest form, BindingResult binding,
                  @AuthenticationPrincipal AppUserPrincipal actor, Model model, RedirectAttributes redirect) {
        if (!binding.hasErrors()) {
            try {
                InspectionView created = service.record(form, actor);
                redirect.addFlashAttribute("success", "Inspection recorded.");
                return "redirect:/inspections/" + created.id();
            } catch (BusinessRuleException e) {
                binding.rejectValue(e.getField(), "rule", e.getMessage());
            }
        }
        return recordPage(model);
    }

    @GetMapping("/inspections/{id}")
    String detail(@PathVariable long id, @AuthenticationPrincipal AppUserPrincipal actor, Model model) {
        InspectionView inspection = service.get(id);
        model.addAttribute("inspection", inspection);
        boolean canManage = actor.hasRole(Role.ADMIN) || actor.hasRole(Role.SUPERVISOR);
        model.addAttribute("canManage", canManage);
        if (canManage && inspection.awaitingCorrection()) {
            CorrectiveOrderRequest form = new CorrectiveOrderRequest();
            form.setDueDate(calendar.today().plusDays(7));
            form.setVersion(inspection.version());
            model.addAttribute("form", form);
            model.addAttribute("technicians", userService.activeTechnicians());
        }
        return "inspections/detail";
    }

    @PostMapping("/inspections/{id}/corrective-order")
    String correctiveOrder(@PathVariable long id, @Valid @ModelAttribute("form") CorrectiveOrderRequest form,
                           BindingResult binding, @AuthenticationPrincipal AppUserPrincipal actor,
                           Model model, RedirectAttributes redirect) {
        if (!binding.hasErrors()) {
            try {
                WorkOrderView created = service.createCorrectiveOrder(id, form, actor);
                redirect.addFlashAttribute("success", "Corrective work order #" + created.id() + " created.");
                return "redirect:/work-orders/" + created.id();
            } catch (BusinessRuleException e) {
                binding.rejectValue(e.getField() == null || "assetId".equals(e.getField()) ? null : e.getField(),
                        "rule", e.getMessage());
            }
        }
        model.addAttribute("inspection", service.get(id));
        model.addAttribute("canManage", true);
        model.addAttribute("technicians", userService.activeTechnicians());
        return "inspections/detail";
    }

    private String recordPage(Model model) {
        model.addAttribute("assets", assetService.listServiceable());
        return "inspections/create";
    }

    private static LocalDate toDate(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return LocalDate.parse(value.strip());
        } catch (DateTimeParseException e) {
            return null;
        }
    }

    private static String pageBase(InspectionFilter f, Integer size, String sort) {
        UriComponentsBuilder b = UriComponentsBuilder.fromPath("/inspections");
        if (f.assetId() != null) {
            b.queryParam("assetId", f.assetId());
        }
        if (f.siteId() != null) {
            b.queryParam("siteId", f.siteId());
        }
        if (f.outcome() != null) {
            b.queryParam("outcome", f.outcome());
        }
        if (Boolean.TRUE.equals(f.awaitingCorrection())) {
            b.queryParam("awaitingCorrection", true);
        }
        if (f.from() != null) {
            b.queryParam("from", f.from());
        }
        if (f.to() != null) {
            b.queryParam("to", f.to());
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
