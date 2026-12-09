package com.healthcheckassistant.v2.security;

import org.springframework.beans.factory.ObjectProvider;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.healthcheckassistant.v2.common.V2ErrorResponse;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Conditional;
import org.springframework.core.annotation.Order;
import org.springframework.core.env.Environment;
import org.springframework.security.authentication.ProviderManager;
import org.springframework.security.authentication.dao.DaoAuthenticationProvider;
import org.springframework.security.authorization.AuthorizationDecision;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.provisioning.InMemoryUserDetailsManager;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.www.BasicAuthenticationFilter;
import org.springframework.security.web.csrf.CookieCsrfTokenRepository;
import org.springframework.security.web.savedrequest.NullRequestCache;
import org.springframework.security.web.util.matcher.RequestMatcher;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Stage 07B W2: the only way into the plan-store write commands ({@code POST .../tasks/{taskId}/start|complete}).
 * Exists only in a {@link PlanStoreApiMode} mode: profile {@value PlanStoreWriteIdentity#PROFILE} and
 * {@code HC_PLANSTORE_ORACLE_ENABLED=true}, or (V2.1 A2) the synthetic demo mode; otherwise
 * those POSTs fall to the existing read-only V2 chain, which denies them.
 *
 * <ul>
 *   <li>HTTP Basic, stateless; credentials are checked against the dedicated write account (and the general local
 *       account, so that a read-only caller is authenticated and then refused with 403, never written for).</li>
 *   <li>Authorization: {@code ROLE_V2_READ} and {@code ROLE_V2_EXECUTION_WRITE} together.</li>
 *   <li>Loopback only (second layer; the account is the first): any other remote address is refused before
 *       authentication. The account itself cannot exist unless the server binds to a literal loopback address.</li>
 *   <li>CSRF stays on, with the same cookie-plus-header method as the draft-session chain, in its own cookie
 *       ({@value #CSRF_COOKIE}); token from {@code GET /api/v2/plan-store/csrf} (write account only). No other chain
 *       is changed.</li>
 *   <li>Nothing here logs credentials, the Authorization header or tokens.</li>
 * </ul>
 */
@Configuration(proxyBeanMethods = false)
@Conditional(PlanStoreApiMode.Enabled.class)
public class PlanStoreWriteSecurityConfiguration {
    static final String CSRF_PATH = "/api/v2/plan-store/csrf";
    static final String CSRF_COOKIE = "HC_V2_PLANSTORE_CSRF";
    static final String CSRF_HEADER = "X-HC-V2-CSRF";
    private static final Pattern COMMAND = Pattern.compile("/api/v2/sessions/[^/]+/tasks/[^/]+/(start|complete)");
    /** V2.1 A3, synthetic demo mode only: P5 replan candidate and P6 activation. */
    private static final Pattern DEMO_REPLAN = Pattern.compile("/api/v2/sessions/[^/]+/(replans|plans/[^/]+/activate)");

    @Bean
    PlanStoreWriteIdentity planStoreWriteIdentity(Environment env, PasswordEncoder v2PasswordEncoder,
                                                  V2LocalIdentitySource.Identity v2LocalIdentity) {
        return PlanStoreWriteIdentity.load(env, v2PasswordEncoder, v2LocalIdentity);
    }

    /** POST commands and the token endpoint; nothing else. */
    static boolean matches(HttpServletRequest request) {
        return matches(request, false);
    }

    /** As {@link #matches(HttpServletRequest)}, plus P5/P6 when {@code demo} (synthetic demo mode only). */
    static boolean matches(HttpServletRequest request, boolean demo) {
        String path = request.getRequestURI().substring(request.getContextPath().length());
        boolean post = "POST".equals(request.getMethod());
        return (post && COMMAND.matcher(path).matches())
                || (post && demo && DEMO_REPLAN.matcher(path).matches())
                || ("GET".equals(request.getMethod()) && CSRF_PATH.equals(path));
    }

    @Bean @Order(1)
    SecurityFilterChain planStoreWriteChain(HttpSecurity http, PlanStoreWriteIdentity writer, PasswordEncoder v2PasswordEncoder,
                                            V2LocalIdentitySource.Identity v2LocalIdentity, ObjectMapper json,
                                            Environment env, ObjectProvider<SyntheticDemoLogin> login) throws Exception {
        var users = new ArrayList<UserDetails>(List.of(writer.user()));
        if (v2LocalIdentity.enabled()) users.add(v2LocalIdentity.user());
        var provider = new DaoAuthenticationProvider(new InMemoryUserDetailsManager(users));
        provider.setPasswordEncoder(v2PasswordEncoder);
        var csrf = new CookieCsrfTokenRepository();
        csrf.setCookieName(CSRF_COOKIE);
        csrf.setHeaderName(CSRF_HEADER);
        csrf.setCookieCustomizer(c -> c.httpOnly(true).path("/api/v2").sameSite("Strict"));
        boolean demo = PlanStoreApiMode.demo(env);
        RequestMatcher scope = request -> matches(request, demo);
        http.securityMatcher(scope)
                .authenticationManager(new ProviderManager(provider))
                .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .requestCache(c -> c.requestCache(new NullRequestCache()))
                .csrf(c -> c.csrfTokenRepository(csrf))
                .authorizeHttpRequests(a -> a.anyRequest().access((authentication, context) -> {
                    var roles = new java.util.HashSet<String>();
                    authentication.get().getAuthorities().forEach(granted -> roles.add(granted.getAuthority()));
                    return new AuthorizationDecision(roles.containsAll(Set.of("ROLE_V2_READ", "ROLE_V2_EXECUTION_WRITE")));
                }))
                .httpBasic(b -> b.authenticationEntryPoint((req, res, e) -> unauthenticated(res, json)))
                .exceptionHandling(e -> e.authenticationEntryPoint((req, res, x) -> unauthenticated(res, json))
                        .accessDeniedHandler((req, res, x) -> error(res, json, 403, "FORBIDDEN", "無權執行此操作")));
        // Instance scoped to this chain; never a servlet Filter bean.
        http.addFilterBefore(new OncePerRequestFilter() {
            @Override protected void doFilterInternal(HttpServletRequest req, HttpServletResponse res, FilterChain chain)
                    throws ServletException, IOException {
                if (!Set.of("127.0.0.1", "::1", "0:0:0:0:0:0:0:1").contains(req.getRemoteAddr())) {
                    error(res, json, 403, "FORBIDDEN", "僅允許本機測試");
                    return;
                }
                chain.doFilter(req, res);
            }
        }, BasicAuthenticationFilter.class);
        // The one-click controller is absent from @WebMvcTest slices; without it no token exists, so no filter.
        login.ifAvailable(bearer -> http.addFilterBefore(bearer.bearerFilter(), BasicAuthenticationFilter.class));
        return http.build();
    }

    private static void unauthenticated(HttpServletResponse res, ObjectMapper json) throws IOException {
        res.setHeader("WWW-Authenticate", "Basic realm=\"V2 plan-store test\"");
        error(res, json, 401, "UNAUTHENTICATED", "請先登入");
    }

    private static void error(HttpServletResponse res, ObjectMapper json, int status, String code, String message) throws IOException {
        res.setStatus(status);
        res.setHeader("Cache-Control", "no-store");
        res.setContentType("application/json");
        res.setCharacterEncoding("UTF-8");
        json.writeValue(res.getWriter(), new V2ErrorResponse(code, message, UUID.randomUUID().toString(), List.of()));
    }
}
