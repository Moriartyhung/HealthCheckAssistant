package com.healthcheckassistant.v2.security;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.healthcheckassistant.v2.common.V2ErrorResponse;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.core.env.Environment;
import org.springframework.http.HttpMethod;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.ProviderManager;
import org.springframework.security.authorization.AuthorityAuthorizationManager;
import org.springframework.security.authorization.AuthorizationManagers;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.www.BasicAuthenticationFilter;
import org.springframework.security.web.access.intercept.RequestAuthorizationContext;
import org.springframework.security.web.csrf.CookieCsrfTokenRepository;
import org.springframework.security.web.csrf.CsrfFilter;
import org.springframework.security.web.savedrequest.NullRequestCache;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.UUID;

@Configuration(proxyBeanMethods = false)
public class SchedulerDemoSecurityConfiguration {
    static final String BASE_PATH = "/api/v2/scheduler-demo";
    private static final String CSRF_HEADER = "X-HC-SCHEDULER-CSRF";
    private static final Set<String> LOOPBACK = Set.of("127.0.0.1", "::1", "0:0:0:0:0:0:0:1");
    private static final Set<String> ALLOWED_ORIGINS = Set.of("http://127.0.0.1:5173", "http://localhost:5173");
    /** Android synthetic client paths. Same Basic login, roles, loopback rule and CSRF token as the Web demo. */
    static final String MOBILE_PATH = BASE_PATH + "/integrated/mobile/";
    static final String MOBILE_HEADER = "X-HC-Demo-Client";
    static final String MOBILE_CLIENT = "android-synthetic";

    @Bean
    SchedulerDemoAccess schedulerDemoAccess(Environment environment, V2LocalIdentitySource.Identity identity) {
        return SchedulerDemoAccess.load(environment, identity);
    }

    /** V2.1 U1: the patient's own read models; only a synthetic patient account may call them. */
    static final String[] PATIENT_SELF = {BASE_PATH + "/integrated/me", MOBILE_PATH + "me"};

    @Bean
    DemoPatientAccounts demoPatientAccounts(Environment environment, V2LocalIdentitySource.Identity identity) {
        return DemoPatientAccounts.load(environment, identity);
    }

    @Bean
    @Order(1)
    SecurityFilterChain schedulerDemoChain(HttpSecurity http, AuthenticationManager manager,
                                           SchedulerDemoAccess access, ObjectMapper json, DemoPatientAccounts patients,
                                           ObjectProvider<DemoPatientDirectory> patientDirectory,
                                           ObjectProvider<SyntheticDemoLogin> login) throws Exception {
        // U1: synthetic patient accounts first; any other username falls through to the local demo identity.
        var directory = patientDirectory.getIfAvailable();
        AuthenticationManager authentication = patients.enabled() && directory != null
                ? new ProviderManager(List.of(new DemoPatientAuthenticationProvider(patients, directory)), manager)
                : manager;
        var csrf = new CookieCsrfTokenRepository();
        csrf.setCookieName("HC_V2_SCHEDULER_CSRF");
        csrf.setHeaderName(CSRF_HEADER);
        csrf.setCookieCustomizer(cookie -> cookie.httpOnly(true).path(BASE_PATH).sameSite("Strict"));
        var demoRoles = AuthorizationManagers.<RequestAuthorizationContext>allOf(
                AuthorityAuthorizationManager.hasRole("V2_READ"), AuthorityAuthorizationManager.hasRole("V2_PREVIEW"));

        http.securityMatcher(BASE_PATH, BASE_PATH + "/**")
                .authenticationManager(authentication)
                .sessionManagement(sessions -> sessions.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .requestCache(cache -> cache.requestCache(new NullRequestCache()))
                .csrf(config -> config.csrfTokenRepository(csrf).ignoringRequestMatchers(SyntheticDemoLogin::loginPath))
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers(HttpMethod.POST, SyntheticDemoLogin.WEB, SyntheticDemoLogin.MOBILE).permitAll()
                        .requestMatchers(HttpMethod.GET, PATIENT_SELF).hasRole(DemoPatientAccounts.ROLE)
                        .requestMatchers(HttpMethod.GET, BASE_PATH + "/**").access(demoRoles)
                        .requestMatchers(HttpMethod.POST, BASE_PATH + "/**").access(demoRoles)
                        .anyRequest().denyAll())
                .httpBasic(basic -> basic.authenticationEntryPoint((req, res, ex) -> unauthenticated(res, json)))
                .exceptionHandling(errors -> errors
                        .authenticationEntryPoint((req, res, ex) -> unauthenticated(res, json))
                        .accessDeniedHandler((req, res, ex) -> forbidden(res, json)));

        http.addFilterBefore(new OncePerRequestFilter() {
            @Override protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                                       FilterChain chain) throws ServletException, IOException {
                response.setHeader("Cache-Control", "no-store");
                if (!access.enabled()) {
                    error(response, json, 503, "FEATURE_DISABLED", "本機排程示範尚未啟用");
                    return;
                }
                if (!LOOPBACK.contains(request.getRemoteAddr())
                        || !(mobile(request) ? allowsMobileClient(request) : allowsOrigin(request))) {
                    forbidden(response, json);
                    return;
                }
                // CsrfFilter also accepts form parameters by default. Demo commands require the dedicated header.
                if ("POST".equals(request.getMethod()) && !SyntheticDemoLogin.loginPath(request)
                        && Collections.list(request.getHeaders(CSRF_HEADER)).size() != 1) {
                    forbidden(response, json);
                    return;
                }
                chain.doFilter(request, response);
            }
        }, CsrfFilter.class);
        // The one-click controller is absent from @WebMvcTest slices; without it no token exists, so no filter.
        login.ifAvailable(bearer -> http.addFilterBefore(bearer.bearerFilter(), BasicAuthenticationFilter.class));
        return http.build();
    }

    private static boolean mobile(HttpServletRequest request) {
        String path = request.getRequestURI().substring(request.getContextPath().length());
        return path.startsWith(MOBILE_PATH);
    }

    /**
     * A native client sends the fixed client header and no Origin. Browsers always send Origin on POST and need a
     * CORS preflight (never granted here) for the custom header, so a page cannot use these paths. CSRF tokens are
     * still required for every POST by the shared CsrfFilter.
     */
    private static boolean allowsMobileClient(HttpServletRequest request) {
        var clients = Collections.list(request.getHeaders(MOBILE_HEADER));
        return clients.size() == 1 && MOBILE_CLIENT.equals(clients.get(0))
                && Collections.list(request.getHeaders("Origin")).isEmpty();
    }

    private static boolean allowsOrigin(HttpServletRequest request) {
        var origins = Collections.list(request.getHeaders("Origin"));
        if (origins.isEmpty()) return "GET".equals(request.getMethod());
        return origins.size() == 1 && ALLOWED_ORIGINS.contains(origins.get(0));
    }

    private static void unauthenticated(HttpServletResponse response, ObjectMapper json) throws IOException {
        response.setHeader("WWW-Authenticate", "Basic realm=\"V2 local scheduler demo\"");
        error(response, json, 401, "UNAUTHENTICATED", "請先登入");
    }

    private static void forbidden(HttpServletResponse response, ObjectMapper json) throws IOException {
        error(response, json, 403, "FORBIDDEN", "無權執行此操作");
    }

    private static void error(HttpServletResponse response, ObjectMapper json, int status, String code,
                              String message) throws IOException {
        response.setStatus(status);
        response.setContentType("application/json");
        response.setCharacterEncoding("UTF-8");
        json.writeValue(response.getWriter(), new V2ErrorResponse(code, message, UUID.randomUUID().toString(), List.of()));
    }
}
