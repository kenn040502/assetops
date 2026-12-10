package com.portfolio.assetops;

import com.portfolio.assetops.asset.Asset;
import com.portfolio.assetops.asset.AssetCategory;
import com.portfolio.assetops.asset.AssetRepository;
import com.portfolio.assetops.asset.Criticality;
import com.portfolio.assetops.asset.Site;
import com.portfolio.assetops.asset.SiteRepository;
import com.portfolio.assetops.security.AppUserPrincipal;
import com.portfolio.assetops.user.Role;
import com.portfolio.assetops.user.TestUsers;
import com.portfolio.assetops.user.User;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.web.servlet.MockMvc;

/**
 * Base class for integration tests: full application context, MockMvc with the real
 * security filter chain, and a MySQL Testcontainer shared through Spring's context cache.
 */
@SpringBootTest(properties = "assetops.maintenance.scheduler-enabled=false")
@AutoConfigureMockMvc
@Import({TestcontainersConfiguration.class, TestUsers.class})
public abstract class IntegrationTestSupport {

    protected static final String PASSWORD = "integration-test-pass";

    @Autowired
    protected MockMvc mvc;

    @Autowired
    protected TestUsers testUsers;

    @Autowired
    protected SiteRepository siteRepository;

    @Autowired
    protected AssetRepository assetRepository;

    /** Creates a uniquely named user so tests never depend on each other's data. */
    protected User newUser(Role role) {
        return testUsers.create(uniqueEmail(role), role, PASSWORD, true);
    }

    protected User newDisabledUser(Role role) {
        return testUsers.create(uniqueEmail(role), role, PASSWORD, false);
    }

    /** A fresh site with a unique code, so list/filter assertions can be scoped to it. */
    protected Site newSite() {
        String code = "S" + UUID.randomUUID().toString().substring(0, 8).toUpperCase();
        return siteRepository.saveAndFlush(new Site(code, "IT site " + code));
    }

    /** A fresh ACTIVE asset at a fresh site. */
    protected Asset newAsset() {
        return assetRepository.saveAndFlush(new Asset(newSite(), uniqueAssetCode(), "IT pump", AssetCategory.PUMP,
                Criticality.HIGH, null));
    }

    protected static String uniqueAssetCode() {
        return "IT-" + UUID.randomUUID().toString().substring(0, 8).toUpperCase();
    }

    protected static AppUserPrincipal principal(User user) {
        return AppUserPrincipal.from(user);
    }

    protected static String uniqueEmail(Role role) {
        return role.name().toLowerCase() + "-" + UUID.randomUUID().toString().substring(0, 8) + "@it.assetops.test";
    }
}
