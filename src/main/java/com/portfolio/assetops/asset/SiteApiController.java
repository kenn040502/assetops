package com.portfolio.assetops.asset;

import com.portfolio.assetops.asset.AssetDtos.SiteView;
import java.util.List;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * {@code /api/v1/sites}: the site list, read-only. Any signed-in user, or a token with
 * {@code assets:read}; clients use it to turn site codes into the ids that asset requests take.
 */
@RestController
@RequestMapping("/api/v1/sites")
public class SiteApiController {

    private final SiteService siteService;

    public SiteApiController(SiteService siteService) {
        this.siteService = siteService;
    }

    @GetMapping
    List<SiteView> list() {
        return siteService.listAll();
    }
}
