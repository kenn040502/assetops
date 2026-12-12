package com.portfolio.assetops.e2e;

import static com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat;
import static org.assertj.core.api.Assertions.assertThat;

import com.microsoft.playwright.Browser;
import com.microsoft.playwright.BrowserContext;
import com.microsoft.playwright.BrowserType;
import com.microsoft.playwright.Locator;
import com.microsoft.playwright.Page;
import com.microsoft.playwright.Playwright;
import com.microsoft.playwright.options.AriaRole;
import com.portfolio.assetops.TestcontainersConfiguration;
import com.portfolio.assetops.asset.Asset;
import com.portfolio.assetops.asset.AssetCategory;
import com.portfolio.assetops.asset.AssetRepository;
import com.portfolio.assetops.asset.Criticality;
import com.portfolio.assetops.asset.Site;
import com.portfolio.assetops.asset.SiteRepository;
import com.portfolio.assetops.user.Role;
import com.portfolio.assetops.user.TestUsers;
import com.portfolio.assetops.user.User;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * End-to-end smoke test of the full work-order workflow through a real browser (headless
 * Chromium via Playwright) against the application on a real port, with the real security
 * filter chain, CSRF tokens, Content-Security-Policy and a MySQL Testcontainer.
 *
 * <p>A supervisor creates and assigns an order, the technician starts and completes it from
 * "My work", and the supervisor verifies it, each in a separate browser session. Every session is
 * recorded to {@code target/e2e/*.webm} with screenshots of the key steps: this is also the demo
 * recording. Any browser console error or page error (a CSP violation, a broken script) fails the
 * test. Run headed and slowed down for a live demo with
 * {@code -De2e.headed=true -De2e.slowMo=600}.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "assetops.maintenance.scheduler-enabled=false")
@Import({TestcontainersConfiguration.class, TestUsers.class})
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class WorkOrderWorkflowE2EIT {

    private static final String PASSWORD = "e2e-test-password-2026";
    private static final Path OUTPUT = Paths.get("target", "e2e");

    @LocalServerPort
    int port;

    @Autowired
    TestUsers testUsers;

    @Autowired
    SiteRepository sites;

    @Autowired
    AssetRepository assets;

    @Autowired
    JdbcTemplate jdbc;

    Playwright playwright;
    Browser browser;
    final List<String> browserErrors = new ArrayList<>();

    @BeforeAll
    void launchBrowser() throws Exception {
        Files.createDirectories(OUTPUT);
        // Chromium is installed by the build (exec-maven-plugin, pre-integration-test); never download others here.
        playwright = Playwright.create(new Playwright.CreateOptions()
                .setEnv(Map.of("PLAYWRIGHT_SKIP_BROWSER_DOWNLOAD", "1")));
        browser = playwright.chromium().launch(new BrowserType.LaunchOptions()
                .setHeadless(!Boolean.getBoolean("e2e.headed"))
                .setSlowMo(Double.parseDouble(System.getProperty("e2e.slowMo", "0"))));
    }

    @AfterAll
    void closeBrowser() {
        if (playwright != null) {
            playwright.close();
        }
    }

    @Test
    void supervisorAssignsTechnicianCompletesSupervisorVerifies() throws Exception {
        String unique = UUID.randomUUID().toString().substring(0, 6).toUpperCase();
        User supervisor = testUsers.create("e2e-sup-" + unique.toLowerCase() + "@it.assetops.test", Role.SUPERVISOR,
                PASSWORD, true);
        User technician = testUsers.create("e2e-tech-" + unique.toLowerCase() + "@it.assetops.test", Role.TECHNICIAN,
                PASSWORD, true);
        Site site = sites.saveAndFlush(new Site("E2E" + unique, "E2E site " + unique));
        Asset asset = assets.saveAndFlush(new Asset(site, "E2E-P-" + unique, "Centrifugal feed pump", AssetCategory.PUMP,
                Criticality.HIGH, null));
        String due = LocalDate.now(ZoneId.of("Asia/Kuching")).plusDays(3).toString();
        String description = "E2E " + unique + ": abnormal vibration on drive-end bearing";

        // 1. Supervisor signs in, creates the order and assigns it in the same form.
        long orderId;
        try (Session sup = new Session("1-supervisor-creates")) {
            sup.signIn(supervisor.getEmail());
            assertThat(sup.page.getByRole(AriaRole.HEADING, new Page.GetByRoleOptions().setName("Dashboard")))
                    .isVisible();
            sup.page.navigate(url("/work-orders/new"));
            sup.page.locator("#assetId").selectOption(asset.getId().toString());
            sup.page.locator("#type").selectOption("CORRECTIVE");
            sup.page.locator("#priority").selectOption("HIGH");
            sup.page.locator("#description").fill(description);
            sup.page.locator("#dueDate").fill(due);
            sup.page.locator("#assigneeId").selectOption(technician.getId().toString());
            sup.shot("form-filled");
            sup.page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName("Create work order")).click();

            sup.page.waitForURL(Pattern.compile(".*/work-orders/\\d+$"));
            Matcher m = Pattern.compile("/work-orders/(\\d+)$").matcher(sup.page.url());
            assertThat(m.find()).isTrue();
            orderId = Long.parseLong(m.group(1));
            assertThat(sup.statusBadge()).hasText("Assigned");
            assertThat(sup.page.getByText(description)).isVisible();
            sup.shot("created");
            sup.signOut();
        }

        // 2. Technician finds it in "My work", starts and completes it.
        try (Session tech = new Session("2-technician-completes")) {
            tech.signIn(technician.getEmail());
            tech.page.getByRole(AriaRole.LINK, new Page.GetByRoleOptions().setName("My work")).first().click();
            tech.page.getByRole(AriaRole.LINK, new Page.GetByRoleOptions().setName("#" + orderId)).click();
            assertThat(tech.statusBadge()).hasText("Assigned");
            // A technician is never offered the supervisor's actions.
            assertThat(tech.button("Verify completion")).hasCount(0);

            tech.button("Start work").click();
            assertThat(tech.statusBadge()).hasText("In progress");
            tech.page.locator("#completionNotes").fill("Realigned coupling; vibration down to 2.1 mm/s.");
            tech.shot("completing");
            tech.button("Complete work").click();
            assertThat(tech.statusBadge()).hasText("Completed");
            tech.shot("completed");
            tech.signOut();
        }

        // 3. Supervisor verifies; the history shows every step.
        try (Session sup = new Session("3-supervisor-verifies")) {
            sup.signIn(supervisor.getEmail());
            sup.page.navigate(url("/work-orders/" + orderId));
            sup.button("Verify completion").click();
            assertThat(sup.statusBadge()).hasText("Verified");
            Locator history = sup.page.locator(".timeline li");
            assertThat(history).hasCount(jdbc.queryForObject(
                    "SELECT COUNT(*) FROM work_order_events WHERE work_order_id = ?", Integer.class, orderId));
            sup.shot("verified");

            // The dashboard's D3 chart is drawn from the server-rendered table, under the strict CSP
            // (a blocked or failing script would also show up in browserErrors below).
            sup.page.navigate(url("/"));
            Locator chart = sup.page.locator("#trend-chart svg");
            assertThat(chart).isVisible();
            assertThat(chart).hasAttribute("aria-label", Pattern.compile("^Line chart of work orders per day .*"));
            assertThat(sup.page.locator("#trend-chart path.trend-line")).hasCount(2);
            assertThat(sup.page.locator("#trend-data")).isHidden(); // folded away once the chart exists
            sup.page.getByText("Daily figures").click();
            assertThat(sup.page.locator("#trend-data")).isVisible();
            sup.shot("dashboard-trend");
            sup.signOut();
        }

        Map<String, Object> row = jdbc.queryForMap(
                "SELECT status, assignee_id, verified_by, completion_notes FROM work_orders WHERE id = ?", orderId);
        assertThat(row.get("status")).isEqualTo("VERIFIED");
        assertThat(row.get("assignee_id")).isEqualTo(technician.getId());
        assertThat(row.get("verified_by")).isEqualTo(supervisor.getId());
        assertThat(jdbc.queryForList("""
                SELECT action FROM audit_events WHERE entity_type = 'WORK_ORDER' AND entity_id = ? ORDER BY id""",
                String.class, orderId))
                .containsExactly("WORK_ORDER_CREATED", "WORK_ORDER_STARTED", "WORK_ORDER_COMPLETED",
                        "WORK_ORDER_VERIFIED");
        assertThat(browserErrors).as("browser console errors and page errors").isEmpty();
    }

    private String url(String path) {
        return "http://localhost:" + port + path;
    }

    /** One user's browser session: its own cookies, recorded to its own video. */
    private final class Session implements AutoCloseable {

        final String name;
        final BrowserContext context;
        final Page page;
        int shots;

        Session(String name) {
            this.name = name;
            this.context = browser.newContext(new Browser.NewContextOptions()
                    .setViewportSize(1280, 800)
                    .setRecordVideoDir(OUTPUT)
                    .setRecordVideoSize(1280, 800));
            this.page = context.newPage();
            page.onConsoleMessage(msg -> {
                if ("error".equals(msg.type())) {
                    browserErrors.add(name + ": " + msg.text());
                }
            });
            page.onPageError(error -> browserErrors.add(name + ": " + error));
        }

        void signIn(String email) {
            page.navigate(url("/"));
            page.waitForURL(Pattern.compile(".*/login$"));
            page.locator("#username").fill(email);
            page.locator("#password").fill(PASSWORD);
            page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName("Sign in")).click();
            // Spring Security returns to the saved request, marked with "?continue".
            page.waitForURL(Pattern.compile("^http://localhost:" + port + "/(\\?continue)?$"));
        }

        void signOut() {
            button("Sign out").click();
            page.waitForURL(Pattern.compile(".*/login\\?logout$"));
        }

        Locator button(String label) {
            return page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName(label));
        }

        Locator statusBadge() {
            return page.locator(".page-header .badge").first();
        }

        void shot(String step) {
            page.screenshot(new Page.ScreenshotOptions().setFullPage(true)
                    .setPath(OUTPUT.resolve(name + "-" + (++shots) + "-" + step + ".png")));
        }

        @Override
        public void close() {
            shot("final"); // last state of every session, including after a failure
            context.close(); // finalises the video
            page.video().saveAs(OUTPUT.resolve(name + ".webm"));
            page.video().delete();
        }
    }
}
