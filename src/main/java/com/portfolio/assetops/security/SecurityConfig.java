package com.portfolio.assetops.security;

import com.portfolio.assetops.apitoken.ApiScope;
import com.portfolio.assetops.apitoken.ApiTokenAuthenticationFilter;
import com.portfolio.assetops.apitoken.ApiTokenService;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.security.authorization.AuthorityAuthorizationManager;
import org.springframework.security.authorization.AuthorizationManager;
import org.springframework.security.authorization.AuthorizationManagers;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.session.SessionRegistry;
import org.springframework.security.core.session.SessionRegistryImpl;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.AccessDeniedHandler;
import org.springframework.security.web.access.intercept.AuthorizationFilter;
import org.springframework.security.web.access.intercept.RequestAuthorizationContext;
import org.springframework.security.web.access.AccessDeniedHandlerImpl;
import org.springframework.security.web.authentication.LoginUrlAuthenticationEntryPoint;
import org.springframework.security.web.context.RequestAttributeSecurityContextRepository;
import org.springframework.security.web.util.matcher.AnyRequestMatcher;
import org.springframework.security.web.header.writers.ReferrerPolicyHeaderWriter.ReferrerPolicy;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.security.web.session.HttpSessionEventPublisher;
import org.springframework.security.web.session.SessionInformationExpiredStrategy;
import org.springframework.security.web.util.matcher.RequestMatcher;

/**
 * Two filter chains.
 *
 * <p><b>API tokens</b> (Phase 7, checked first): {@code /api/**} requests that carry
 * {@code Authorization: Bearer}. Stateless, no session, no CSRF (browsers never attach this header
 * on their own, so it cannot be forged cross-site). Each scope opens a short list of endpoints and
 * everything else is refused, so a token can never reach the audit log, user data or work-order
 * actions. Where the endpoint needs a role, the token's owner must still hold it.
 *
 * <p><b>Browser sessions and session API calls</b>, as before:
 * <ul>
 *   <li>Session authentication with BCrypt-hashed passwords; no public registration.</li>
 *   <li>CSRF protection stays enabled for every state-changing request, including
 *       {@code /api/**}, because browser sessions can call the API. External clients use the
 *       separate token chain rather than a CSRF exemption.</li>
 *   <li>API requests receive RFC 9457 problem JSON (401/403) instead of login redirects.</li>
 *   <li>URL rules are coarse guards; fine-grained and object-level rules are enforced in
 *       services with {@code @PreAuthorize} and explicit ownership checks.</li>
 * </ul>
 */
@Configuration
@EnableWebSecurity
@EnableMethodSecurity
public class SecurityConfig {

    /** Roles allowed to manage assets, plans and work orders (spec section 3). */
    private static final String[] MANAGER_ROLES = {"ADMIN", "SUPERVISOR"};

    private static final String CONTENT_SECURITY_POLICY = String.join("; ",
            "default-src 'self'",
            "script-src 'self'",
            "style-src 'self'",
            "img-src 'self' data:",
            "object-src 'none'",
            "base-uri 'self'",
            "form-action 'self'",
            "frame-ancestors 'none'");

    @Bean
    @Order(1)
    SecurityFilterChain apiTokenFilterChain(HttpSecurity http, ProblemResponseWriter problems,
                                            ApiTokenService tokens) throws Exception {
        RequestMatcher api = PathPatternRequestMatcher.withDefaults().matcher("/api/**");
        RequestMatcher bearerApi = request -> api.matches(request) && ApiTokenAuthenticationFilter.hasBearer(request);
        AuthorizationManager<RequestAuthorizationContext> managers =
                AuthorityAuthorizationManager.hasAnyRole(MANAGER_ROLES);

        // RFC 6750 error codes in WWW-Authenticate tell a client whether to fix its token or its request.
        AuthenticationEntryPoint invalidToken = (request, response, e) -> {
            response.setHeader(HttpHeaders.WWW_AUTHENTICATE, "Bearer error=\"invalid_token\"");
            problems.write(request, response, HttpStatus.UNAUTHORIZED,
                    "The API token is missing, malformed, expired or revoked, or its owner is disabled.");
        };
        AccessDeniedHandler insufficientScope = (request, response, e) -> {
            response.setHeader(HttpHeaders.WWW_AUTHENTICATE, "Bearer error=\"insufficient_scope\"");
            problems.write(request, response, HttpStatus.FORBIDDEN,
                    "This API token does not allow this request.");
        };

        http
            .securityMatcher(bearerApi)
            .authorizeHttpRequests(auth -> auth
                .requestMatchers(HttpMethod.GET, "/api/v1/me").authenticated()
                .requestMatchers(HttpMethod.GET, "/api/v1/reports/**")
                    .access(AuthorizationManagers.allOf(scope(ApiScope.REPORTS_READ), managers))
                .requestMatchers(HttpMethod.GET, "/api/v1/sites", "/api/v1/assets", "/api/v1/assets/*")
                    .access(scope(ApiScope.ASSETS_READ))
                .requestMatchers(HttpMethod.POST, "/api/v1/assets")
                    .access(AuthorizationManagers.allOf(scope(ApiScope.ASSETS_WRITE), managers))
                .anyRequest().denyAll())
            .addFilterBefore(new ApiTokenAuthenticationFilter(tokens, invalidToken), AuthorizationFilter.class)
            .csrf(AbstractHttpConfigurer::disable)
            .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
            .securityContext(context -> context.securityContextRepository(new RequestAttributeSecurityContextRepository()))
            .requestCache(AbstractHttpConfigurer::disable)
            .anonymous(AbstractHttpConfigurer::disable)
            .formLogin(AbstractHttpConfigurer::disable)
            .httpBasic(AbstractHttpConfigurer::disable)
            .logout(AbstractHttpConfigurer::disable)
            .exceptionHandling(ex -> ex
                .authenticationEntryPoint(invalidToken)
                .accessDeniedHandler(insufficientScope));

        return http.build();
    }

    private static AuthorizationManager<RequestAuthorizationContext> scope(ApiScope scope) {
        return AuthorityAuthorizationManager.hasAuthority(scope.authority());
    }

    @Bean
    @Order(2)
    SecurityFilterChain securityFilterChain(HttpSecurity http, ProblemResponseWriter problems,
                                            SessionRegistry sessionRegistry) throws Exception {
        RequestMatcher api = PathPatternRequestMatcher.withDefaults().matcher("/api/**");

        http
            .authorizeHttpRequests(auth -> auth
                .requestMatchers("/css/**", "/js/**", "/images/**", "/favicon.ico").permitAll()
                .requestMatchers("/login", "/error").permitAll()
                .requestMatchers("/actuator/health", "/actuator/health/**", "/actuator/info").permitAll()
                .requestMatchers("/admin/**", "/api/v1/audit-events/**").hasRole("ADMIN")
                // API token management: managers (their own tokens; admins see all, enforced in the service).
                .requestMatchers("/api-tokens", "/api-tokens/**").hasAnyRole(MANAGER_ROLES)
                // Reports and the CSV export: managers only (specification, section 3).
                .requestMatchers("/reports/**", "/api/v1/reports/**").hasAnyRole(MANAGER_ROLES)
                // Asset register: anyone signed in may read; only managers may open forms or write.
                .requestMatchers("/assets/new", "/assets/*/edit", "/assets/*/retire", "/sites/**")
                    .hasAnyRole(MANAGER_ROLES)
                .requestMatchers(HttpMethod.POST, "/assets", "/assets/*", "/api/v1/assets").hasAnyRole(MANAGER_ROLES)
                .requestMatchers(HttpMethod.PATCH, "/api/v1/assets/*").hasAnyRole(MANAGER_ROLES)
                // Work orders: managers plan and close out work; technicians execute their own.
                // Object-level ownership is enforced in WorkOrderService.
                .requestMatchers("/work-orders/new", "/work-orders/*/cancel", "/work-orders/*/reopen")
                    .hasAnyRole(MANAGER_ROLES)
                .requestMatchers(HttpMethod.POST, "/work-orders", "/work-orders/*/assign", "/work-orders/*/verify",
                        "/api/v1/work-orders", "/api/v1/work-orders/*/assign", "/api/v1/work-orders/*/verify",
                        "/api/v1/work-orders/*/cancel", "/api/v1/work-orders/*/reopen")
                    .hasAnyRole(MANAGER_ROLES)
                .requestMatchers(HttpMethod.POST, "/work-orders/*/start", "/work-orders/*/complete",
                        "/api/v1/work-orders/*/start", "/api/v1/work-orders/*/complete")
                    .hasRole("TECHNICIAN")
                // Maintenance plans: anyone signed in reads; managers create, edit and generate.
                .requestMatchers("/maintenance-plans/new", "/maintenance-plans/*/edit").hasAnyRole(MANAGER_ROLES)
                .requestMatchers(HttpMethod.POST, "/maintenance-plans", "/maintenance-plans/*",
                        "/maintenance-plans/*/generate", "/api/v1/maintenance-plans",
                        "/api/v1/maintenance-plans/*/generate")
                    .hasAnyRole(MANAGER_ROLES)
                .requestMatchers(HttpMethod.PATCH, "/api/v1/maintenance-plans/*").hasAnyRole(MANAGER_ROLES)
                // Inspections: anyone signed in records them; raising a corrective work order is a manager action.
                .requestMatchers(HttpMethod.POST, "/inspections/*/corrective-order",
                        "/api/v1/inspections/*/corrective-order")
                    .hasAnyRole(MANAGER_ROLES)
                .anyRequest().authenticated())
            .formLogin(form -> form
                .loginPage("/login")
                .defaultSuccessUrl("/", false)
                .failureUrl("/login?error"))
            .logout(logout -> logout
                .logoutUrl("/logout")
                .logoutSuccessUrl("/login?logout")
                .deleteCookies("JSESSIONID"))
            // Explicit fallbacks matter: with a single registered mapping Spring Security applies
            // it to every request, which would send JSON problems to browser pages.
            .exceptionHandling(ex -> ex
                .defaultAuthenticationEntryPointFor(problems, api)
                .defaultAuthenticationEntryPointFor(new LoginUrlAuthenticationEntryPoint("/login"),
                        AnyRequestMatcher.INSTANCE)
                .defaultAccessDeniedHandlerFor(problems, api)
                .defaultAccessDeniedHandlerFor(new AccessDeniedHandlerImpl(), AnyRequestMatcher.INSTANCE))
            .sessionManagement(session -> session
                .sessionFixation(fixation -> fixation.migrateSession())
                .maximumSessions(-1)
                .sessionRegistry(sessionRegistry)
                .expiredSessionStrategy(expiredSessionStrategy(problems, api)))
            .headers(headers -> headers
                .contentSecurityPolicy(csp -> csp.policyDirectives(CONTENT_SECURITY_POLICY))
                .referrerPolicy(referrer -> referrer.policy(ReferrerPolicy.SAME_ORIGIN)));

        return http.build();
    }

    /** Expired sessions (e.g. after an admin disabled the account) get 401 on the API, a login redirect otherwise. */
    private static SessionInformationExpiredStrategy expiredSessionStrategy(ProblemResponseWriter problems,
                                                                            RequestMatcher api) {
        return event -> {
            var request = event.getRequest();
            var response = event.getResponse();
            if (api.matches(request)) {
                problems.commence(request, response, null);
            } else {
                response.sendRedirect(request.getContextPath() + "/login?expired");
            }
        };
    }

    @Bean
    PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }

    @Bean
    SessionRegistry sessionRegistry() {
        return new SessionRegistryImpl();
    }

    /** Keeps the session registry in sync with container session destruction. */
    @Bean
    HttpSessionEventPublisher httpSessionEventPublisher() {
        return new HttpSessionEventPublisher();
    }
}
