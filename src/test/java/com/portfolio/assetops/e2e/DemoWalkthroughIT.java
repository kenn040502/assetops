package com.portfolio.assetops.e2e;

import static com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.microsoft.playwright.APIResponse;
import com.microsoft.playwright.Browser;
import com.microsoft.playwright.BrowserContext;
import com.microsoft.playwright.BrowserType;
import com.microsoft.playwright.Page;
import com.microsoft.playwright.Playwright;
import com.microsoft.playwright.options.AriaRole;
import com.microsoft.playwright.options.RequestOptions;
import com.microsoft.playwright.options.SelectOption;
import com.portfolio.assetops.TestcontainersConfiguration;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Map;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;

/**
 * Records the five-minute portfolio demonstration (specification section 12) as one captioned
 * video, with screenshots, against the fictional demo data. Opt-in, because it is paced for people:
 * <pre>./mvnw verify -Dtest=NONE -Dsurefire.failIfNoSpecifiedTests=false -Dit.test=DemoWalkthroughIT -Ddemo.record=true</pre>
 * Output: {@code target/demo/assetops-demo.webm} and {@code target/demo/*.png}. Captions are drawn
 * by the test, not by the application.
 */
@EnabledIfSystemProperty(named = "demo.record", matches = "true")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "spring.profiles.active=demo",
        "assetops.demo.password=" + DemoWalkthroughIT.PASSWORD,
        "assetops.maintenance.scheduler-enabled=false"})
@Import(TestcontainersConfiguration.class)
class DemoWalkthroughIT {

    static final String PASSWORD = "demo-walkthrough-2026";
    private static final Path OUTPUT = Paths.get("target", "demo");

    @LocalServerPort
    int port;

    private final ObjectMapper json = new ObjectMapper();
    private Page page;

    @Test
    void recordTheDemonstration() throws Exception {
        Files.createDirectories(OUTPUT);
        try (Playwright playwright = Playwright.create(new Playwright.CreateOptions()
                .setEnv(Map.of("PLAYWRIGHT_SKIP_BROWSER_DOWNLOAD", "1")))) {
            Browser browser = playwright.chromium().launch(new BrowserType.LaunchOptions().setSlowMo(250));
            BrowserContext context = browser.newContext(new Browser.NewContextOptions()
                    .setViewportSize(1280, 800).setRecordVideoDir(OUTPUT).setRecordVideoSize(1280, 800));
            page = context.newPage();
            try {
                walkthrough();
            } finally {
                context.close();
                page.video().saveAs(OUTPUT.resolve("assetops-demo.webm"));
                page.video().delete();
            }
        }
    }

    private void walkthrough() throws Exception {
        String due = LocalDate.now(ZoneId.of("Asia/Kuching")).plusDays(2).toString();

        // 1. Supervisor: dashboard, new asset, new work order assigned to a technician.
        signIn("supervisor", "1 · Supervisor signs in: live figures from MySQL, each tile links to its list");
        shot("01-dashboard-supervisor");
        go("/assets/new", "2 · Register a new asset (validated server-side; codes are unique)");
        page.locator("#assetCode").fill("NBK-P-130");
        page.locator("#name").fill("Firewater jockey pump");
        page.locator("#siteId").selectOption(new SelectOption().setLabel("NBK · Northbank Processing Plant"));
        page.locator("#category").selectOption("PUMP");
        page.locator("#criticality").selectOption("HIGH");
        click("Create asset");
        page.getByRole(AriaRole.LINK, new Page.GetByRoleOptions().setName("New work order")).click();
        caption("3 · Raise a corrective work order and assign it to a technician");
        page.locator("#priority").selectOption("HIGH");
        page.locator("#description").fill("Pump fails to hold pressure; check non-return valve and seals.");
        page.locator("#dueDate").fill(due);
        page.locator("#assigneeId").selectOption(new SelectOption().setLabel("Tariq Technician"));
        pause();
        click("Create work order");
        page.waitForURL(Pattern.compile(".*/work-orders/\\d+$"));
        String orderPath = page.url().substring(page.url().indexOf("/work-orders/"));
        long orderId = Long.parseLong(orderPath.substring("/work-orders/".length()));
        caption("Work order #" + orderId + " is ASSIGNED; the history records who did what");
        shot("02-work-order-assigned");
        signOut();

        // 2. Technician: own queue, start, complete; forbidden action.
        signIn("tech1", "4 · Technician signs in: sees only their own work");
        go("/my-work", "My work: the technician's queue");
        shot("03-my-work");
        go(orderPath, "Start the job…");
        click("Start work");
        caption("…then complete it with notes (only the assignee can)");
        page.locator("#completionNotes").fill("Replaced non-return valve seat; pressure held for 30 min.");
        pause();
        click("Complete work");
        assertThat(page.locator(".page-header .badge").first()).hasText("Completed");
        pause();
        go("/reports", "5 · Forbidden: a technician opening Reports gets 403, enforced on the server");
        shot("04-forbidden-for-technician");
        signOut();

        // 3. Supervisor verifies; dashboard changes; invalid transition refused.
        signIn("supervisor", "6 · Supervisor verifies the completed work");
        go(orderPath, null);
        click("Verify completion");
        assertThat(page.locator(".page-header .badge").first()).hasText("Verified");
        caption("Verified. Lifecycle: OPEN → ASSIGNED → IN PROGRESS → COMPLETED → VERIFIED");
        shot("05-work-order-verified");
        go("/", "The dashboard has changed: one more order completed in the period");
        String csrf = page.locator("input[name=_csrf]").first().inputValue();
        JsonNode order = json.readTree(page.request().get(url("/api/v1/work-orders/" + orderId)).text());
        APIResponse refused = page.request().post(url("/api/v1/work-orders/" + orderId + "/cancel"),
                RequestOptions.create().setHeader("X-CSRF-TOKEN", csrf).setHeader("Content-Type", "application/json")
                        .setData(Map.of("reason", "Demo", "version", order.get("version").asInt())));
        caption("7 · Invalid transition via the REST API → HTTP " + refused.status() + ": \""
                + json.readTree(refused.text()).get("detail").asText() + "\"");
        pause();
        go("/reports", "8 · Reports: filter by status, site and dates; CSV export neutralises formulas");
        shot("06-reports");
        signOut();

        // 4. Administrator: audit trail and API documentation.
        signIn("admin", "9 · Administrator: the audit trail (read-only, no credentials)");
        go("/admin/audit?entityType=WORK_ORDER&entityId=" + orderId, null);
        shot("07-audit-trail");
        go("/admin/users", "User administration: roles, disabling, password resets (audited)");
        go("/swagger-ui.html", "10 · REST API: versioned, documented with OpenAPI");
        page.waitForSelector(".opblock-tag", new Page.WaitForSelectorOptions().setTimeout(15000));
        pause();
        shot("08-api-docs");
        page.navigate(url("/"));
        caption("Tests, CI and the Tomcat deployment are in the repository: see README");
        pause();
    }

    // ---- helpers -------------------------------------------------------------------------------

    private String url(String path) {
        return "http://localhost:" + port + path;
    }

    private void signIn(String user, String text) {
        page.navigate(url("/login"));
        caption(text);
        page.locator("#username").fill(user + "@assetops.test");
        page.locator("#password").fill(PASSWORD);
        click("Sign in");
        page.waitForURL(Pattern.compile("^http://localhost:" + port + "/(\\?continue)?$"));
        caption(text);
        pause();
    }

    private void signOut() {
        if (page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName("Sign out")).count() == 0) {
            page.navigate(url("/")); // the error page has no navigation
        }
        click("Sign out");
        page.waitForURL(Pattern.compile(".*/login\\?logout$"));
    }

    private void go(String path, String text) {
        page.navigate(url(path));
        if (text != null) {
            caption(text);
        }
        pause();
    }

    private void click(String button) {
        page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName(button)).click();
    }

    private void pause() {
        page.waitForTimeout(1800);
    }

    /** Draws a caption bar over the page; CSSOM styling, so the app's CSP is untouched. */
    private void caption(String text) {
        page.evaluate("""
                text => {
                  let bar = document.getElementById('demo-caption');
                  if (!bar) {
                    bar = document.createElement('div');
                    bar.id = 'demo-caption';
                    Object.assign(bar.style, {position: 'fixed', left: '0', right: '0', bottom: '0',
                      padding: '14px 24px', background: 'rgba(15,23,42,.92)', color: '#fff',
                      font: '600 18px system-ui, sans-serif', zIndex: '99999', pointerEvents: 'none'});
                    document.body.appendChild(bar);
                  }
                  bar.textContent = text;
                }""", text);
    }

    /** Screenshot without the caption bar, for the README. */
    private void shot(String name) {
        page.evaluate("() => { const b = document.getElementById('demo-caption'); if (b) b.style.display = 'none'; }");
        page.screenshot(new Page.ScreenshotOptions().setPath(OUTPUT.resolve(name + ".png")));
        page.evaluate("() => { const b = document.getElementById('demo-caption'); if (b) b.style.display = ''; }");
    }
}
