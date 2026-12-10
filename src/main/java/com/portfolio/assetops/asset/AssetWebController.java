package com.portfolio.assetops.asset;

import com.portfolio.assetops.asset.AssetDtos.AssetEditForm;
import com.portfolio.assetops.asset.AssetDtos.AssetFilter;
import com.portfolio.assetops.asset.AssetDtos.AssetForm;
import com.portfolio.assetops.asset.AssetDtos.AssetView;
import com.portfolio.assetops.common.BusinessRuleException;
import com.portfolio.assetops.common.ConflictException;
import jakarta.validation.Valid;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.data.domain.Page;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.validation.BindingResult;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;
import org.springframework.web.util.UriComponentsBuilder;

/** Server-rendered asset register pages. Every form is a plain POST; no JavaScript required. */
@Controller
@RequestMapping("/assets")
public class AssetWebController {

    /** Sort options offered in the list page (value = API sort expression). */
    static final Map<String, String> SORT_OPTIONS = new LinkedHashMap<>();

    static {
        SORT_OPTIONS.put("assetCode,asc", "Code (A–Z)");
        SORT_OPTIONS.put("name,asc", "Name (A–Z)");
        SORT_OPTIONS.put("updatedAt,desc", "Recently updated");
        SORT_OPTIONS.put("commissionedOn,desc", "Newest commissioned");
        SORT_OPTIONS.put("commissionedOn,asc", "Oldest commissioned");
    }

    private final AssetService assetService;
    private final SiteService siteService;

    public AssetWebController(AssetService assetService, SiteService siteService) {
        this.assetService = assetService;
        this.siteService = siteService;
    }

    @ModelAttribute
    void referenceData(Model model) {
        model.addAttribute("categories", AssetCategory.values());
        model.addAttribute("criticalities", Criticality.values());
        model.addAttribute("statuses", AssetStatus.values());
        // Retirement has its own confirmation flow, so the edit form offers only non-terminal statuses.
        model.addAttribute("editableStatuses",
                Arrays.stream(AssetStatus.values()).filter(s -> s != AssetStatus.RETIRED).toList());
    }

    @GetMapping
    String list(@RequestParam(required = false) String q,
                @RequestParam(required = false) String siteId,
                @RequestParam(required = false) String category,
                @RequestParam(required = false) String criticality,
                @RequestParam(required = false) String status,
                @RequestParam(required = false) Integer page,
                @RequestParam(required = false) Integer size,
                @RequestParam(required = false) String sort,
                Model model) {
        // Browser filters are parsed leniently: a stale bookmark such as ?status=BOGUS drops that one
        // filter instead of failing the page. The JSON API stays strict and answers 400.
        AssetFilter filter = new AssetFilter(q, parseLong(siteId), parseEnum(AssetCategory.class, category),
                parseEnum(Criticality.class, criticality), parseEnum(AssetStatus.class, status));
        model.addAttribute("filter", filter);
        Page<AssetView> results = assetService.search(filter, AssetService.pageable(page, size, sort));
        model.addAttribute("results", results);
        model.addAttribute("sites", siteService.listAll());
        model.addAttribute("sortOptions", SORT_OPTIONS);
        model.addAttribute("sort", sort == null ? "assetCode,asc" : sort);
        model.addAttribute("pageBase", pageBase(filter, size, sort));
        model.addAttribute("filtered", filter.q() != null && !filter.q().isBlank() || filter.siteId() != null
                || filter.category() != null || filter.criticality() != null || filter.status() != null);
        return "assets/list";
    }

    @GetMapping("/new")
    String createForm(Model model) {
        model.addAttribute("form", new AssetForm());
        model.addAttribute("sites", siteService.listAll());
        return "assets/create";
    }

    @PostMapping
    String create(@Valid @ModelAttribute("form") AssetForm form, BindingResult binding, Model model,
                  RedirectAttributes redirect) {
        if (!binding.hasErrors()) {
            try {
                AssetView created = assetService.create(form);
                redirect.addFlashAttribute("success", "Asset " + created.assetCode() + " created.");
                return "redirect:/assets/" + created.id();
            } catch (ConflictException e) {
                binding.rejectValue("assetCode", "duplicate", e.getMessage());
            } catch (BusinessRuleException e) {
                binding.rejectValue(e.getField(), "rule", e.getMessage());
            }
        }
        model.addAttribute("sites", siteService.listAll());
        return "assets/create";
    }

    @GetMapping("/{id}")
    String detail(@PathVariable long id, Model model) {
        model.addAttribute("asset", assetService.get(id));
        return "assets/detail";
    }

    @GetMapping("/{id}/edit")
    String editForm(@PathVariable long id, Model model) {
        AssetView asset = assetService.get(id);
        if (asset.status() == AssetStatus.RETIRED) {
            throw new ConflictException("Retired assets cannot be modified");
        }
        model.addAttribute("asset", asset);
        model.addAttribute("form", AssetEditForm.from(asset));
        model.addAttribute("sites", siteService.listAll());
        return "assets/edit";
    }

    @PostMapping("/{id}")
    String update(@PathVariable long id, @Valid @ModelAttribute("form") AssetEditForm form, BindingResult binding,
                  Model model, RedirectAttributes redirect) {
        if (!binding.hasErrors()) {
            try {
                AssetView updated = assetService.update(id, form.toPatch());
                redirect.addFlashAttribute("success", "Asset " + updated.assetCode() + " updated.");
                return "redirect:/assets/" + id;
            } catch (BusinessRuleException e) {
                binding.rejectValue(e.getField(), "rule", e.getMessage());
            }
        }
        model.addAttribute("asset", assetService.get(id));
        model.addAttribute("sites", siteService.listAll());
        return "assets/edit";
    }

    /** Confirmation page for the destructive retire action (works without JavaScript). */
    @GetMapping("/{id}/retire")
    String confirmRetire(@PathVariable long id, Model model) {
        model.addAttribute("asset", assetService.get(id));
        return "assets/retire";
    }

    @PostMapping("/{id}/retire")
    String retire(@PathVariable long id, @RequestParam long version, RedirectAttributes redirect) {
        AssetView retired = assetService.retire(id, version);
        redirect.addFlashAttribute("success", "Asset " + retired.assetCode() + " retired.");
        return "redirect:/assets/" + id;
    }

    private static Long parseLong(String value) {
        try {
            return value == null || value.isBlank() ? null : Long.valueOf(value.strip());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static <E extends Enum<E>> E parseEnum(Class<E> type, String value) {
        try {
            return value == null || value.isBlank() ? null : Enum.valueOf(type, value.strip());
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    /** Current filters as a context-relative URL; templates append page=N via Thymeleaf link syntax. */
    static String pageBase(AssetFilter filter, Integer size, String sort) {
        UriComponentsBuilder builder = UriComponentsBuilder.fromPath("/assets");
        if (filter.q() != null && !filter.q().isBlank()) {
            builder.queryParam("q", filter.q().strip());
        }
        if (filter.siteId() != null) {
            builder.queryParam("siteId", filter.siteId());
        }
        if (filter.category() != null) {
            builder.queryParam("category", filter.category());
        }
        if (filter.criticality() != null) {
            builder.queryParam("criticality", filter.criticality());
        }
        if (filter.status() != null) {
            builder.queryParam("status", filter.status());
        }
        if (size != null) {
            builder.queryParam("size", size);
        }
        if (sort != null && !sort.isBlank()) {
            builder.queryParam("sort", sort);
        }
        // encode(): user search text such as "a&b" or spaces must not break or inject query parameters.
        return builder.build().encode().toUriString();
    }
}
