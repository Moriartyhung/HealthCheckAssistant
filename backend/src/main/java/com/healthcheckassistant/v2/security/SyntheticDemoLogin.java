package com.healthcheckassistant.v2.security;

import com.healthcheckassistant.v2.common.V2ApiException;
import com.healthcheckassistant.v2.common.V2ErrorResponse;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.swagger.v3.oas.annotations.Hidden;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.core.env.Environment;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

/** Local synthetic one-click login; like the other demo controllers it is not part of the documented API. */
@Hidden
@RestController
final class SyntheticDemoLogin {
    static final String INTEGRATED = SchedulerDemoSecurityConfiguration.BASE_PATH + "/integrated";
    static final String WEB = INTEGRATED + "/login";
    static final String MOBILE = INTEGRATED + "/mobile/login";
    private static final Duration TTL = Duration.ofHours(8);
    private static final int MAX_LOGINS = 512;
    private static final Set<String> LOOPBACK = Set.of("127.0.0.1", "::1", "0:0:0:0:0:0:0:1");
    private static final Set<String> HOSTS = Set.of("localhost", "127.0.0.1", "::1", "[::1]", "10.0.2.2");
    private static final Set<String> ORIGINS = Set.of("http://127.0.0.1:5173", "http://localhost:5173");
    private static final Pattern STATE = Pattern.compile("/api/v2/(sessions/[0-9]+/plan-state|tasks/[0-9]+/executions)");
    private static final Pattern EXECUTION = Pattern.compile("/api/v2/sessions/[0-9]+/tasks/[0-9]+/(start|complete)");
    private static final Pattern REPLAN = Pattern.compile("/api/v2/sessions/[0-9]+/(replans|plans/[^/]+/activate)");
    private static final Pattern ANALYSIS_STEP = Pattern.compile(SchedulerDemoSecurityConfiguration.BASE_PATH
            + "/scenarios/[^/]+/steps/[^/]+/baseline-next/[^/]+");
    private static final Pattern ANALYSIS_COMMAND = Pattern.compile(SchedulerDemoSecurityConfiguration.BASE_PATH
            + "/scenarios/[^/]+/(runs/[^/]+|comparisons|replans/[^/]+/[^/]+)");
    private static final Pattern STAFF_MOBILE = Pattern.compile(INTEGRATED + "/mobile/(directory|(stations|patients)/[^/]+)");

    enum Role { ADMIN, STAFF, PATIENT }
    record LoginRequest(Role role, String patientId) {}
    record LoginResponse(String tokenType, String accessToken, String expiresAt, Role role, String subject) {}
    private record Login(Role role, String subject, Instant expiresAt) {}

    private final boolean enabled;
    private final DemoPatientAccounts patients;
    private final ObjectProvider<DemoPatientDirectory> directory;
    private final ObjectMapper json;
    private final LinkedHashMap<String, Login> logins = new LinkedHashMap<>();

    SyntheticDemoLogin(Environment env, SchedulerDemoAccess access, DemoPatientAccounts patients,
                       ObjectProvider<DemoPatientDirectory> directory, ObjectMapper json) {
        enabled = access.enabled() && PlanStoreApiMode.demo(env)
                && "true".equals(V2LocalIdentitySource.variable(env, "V2_DEMO_ONE_CLICK_ENABLED", "false"));
        this.patients = patients;
        this.directory = directory;
        this.json = json;
    }

    static boolean loginPath(HttpServletRequest request) {
        return "POST".equals(request.getMethod()) && Set.of(WEB, MOBILE).contains(path(request));
    }

    @PostMapping({WEB, MOBILE})
    ResponseEntity<LoginResponse> login(@RequestBody LoginRequest input, HttpServletRequest request) {
        if (!enabled) throw new V2ApiException(404, "FEATURE_DISABLED", "本機一鍵登入未啟用");
        if (!local(request) || !Collections.list(request.getHeaders("X-HC-Demo-Login")).equals(List.of("synthetic"))) {
            throw new V2ApiException(403, "FORBIDDEN", "僅允許本機展示登入");
        }
        if (input.role() == null) throw V2ApiException.invalid();
        String subject = switch (input.role()) {
            case ADMIN -> "synthetic-admin";
            case STAFF -> "synthetic-staff";
            case PATIENT -> {
                var visits = directory.getIfAvailable();
                if (input.patientId() == null || !DemoPatientAccounts.username(input.patientId())) {
                    throw V2ApiException.invalid();
                }
                if (!patients.enabled() || visits == null || !visits.exists(input.patientId())) {
                    throw new V2ApiException(404, "PATIENT_NOT_FOUND", "找不到展示受檢者");
                }
                yield input.patientId();
            }
        };
        if (input.role() != Role.PATIENT && input.patientId() != null) throw V2ApiException.invalid();
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(issue(input.role(), subject));
    }

    private synchronized LoginResponse issue(Role role, String subject) {
        var now = Instant.now();
        logins.values().removeIf(login -> !login.expiresAt().isAfter(now));
        if (logins.size() == MAX_LOGINS) logins.remove(logins.keySet().iterator().next());
        var expires = now.plus(TTL);
        String token = UUID.randomUUID().toString();
        logins.put(token, new Login(role, subject, expires));
        return new LoginResponse("Bearer", token, expires.toString(), role, subject);
    }

    private synchronized Login find(String token) {
        var login = logins.get(token);
        return login != null && login.expiresAt().isAfter(Instant.now()) ? login : null;
    }

    OncePerRequestFilter bearerFilter() {
        return new OncePerRequestFilter() {
            @Override protected void doFilterInternal(HttpServletRequest req, HttpServletResponse res, FilterChain chain)
                    throws ServletException, IOException {
                String authorization = req.getHeader("Authorization");
                if (!enabled || authorization == null || !authorization.startsWith("Bearer ")) {
                    chain.doFilter(req, res);
                    return;
                }
                var login = find(authorization.substring("Bearer ".length()));
                if (!local(req) || login == null || !allowed(login.role(), req)) {
                    int status = login == null ? 401 : 403;
                    res.setStatus(status);
                    res.setHeader("Cache-Control", "no-store");
                    res.setContentType("application/json");
                    res.setCharacterEncoding("UTF-8");
                    json.writeValue(res.getWriter(), new V2ErrorResponse(status == 401 ? "UNAUTHENTICATED" : "FORBIDDEN",
                            status == 401 ? "請先登入" : "無權執行此操作", UUID.randomUUID().toString(), List.of()));
                    return;
                }
                var roles = login.role() == Role.PATIENT ? List.of("ROLE_DEMO_PATIENT")
                        : List.of("ROLE_V2_READ", "ROLE_V2_PREVIEW", "ROLE_V2_EXECUTION_WRITE");
                var context = SecurityContextHolder.createEmptyContext();
                context.setAuthentication(UsernamePasswordAuthenticationToken.authenticated(login.subject(), null,
                        roles.stream().map(SimpleGrantedAuthority::new).toList()));
                SecurityContextHolder.setContext(context);
                chain.doFilter(req, res);
            }
        };
    }

    private static boolean allowed(Role role, HttpServletRequest request) {
        String path = path(request);
        boolean get = "GET".equals(request.getMethod());
        boolean post = "POST".equals(request.getMethod());
        if (role == Role.PATIENT) return get && Set.of(INTEGRATED + "/me", INTEGRATED + "/mobile/me").contains(path);
        if (get && (STATE.matcher(path).matches() || PlanStoreWriteSecurityConfiguration.CSRF_PATH.equals(path))) {
            return true;
        }
        // V2.2 product integration: the Staff Web reads the same session view as before (station queues and every
        // visit's next task); it still cannot submit, apply or retry plans, which stay ADMIN-only below.
        if (role == Role.STAFF) return (post && EXECUTION.matcher(path).matches())
                || (get && (STAFF_MOBILE.matcher(path).matches() || INTEGRATED.equals(path)));
        if (post && REPLAN.matcher(path).matches()) return true;
        if (get && Set.of(INTEGRATED, INTEGRATED + "/initial-comparison").contains(path)) return true;
        if (post && Set.of(INTEGRATED + "/initial-comparison", INTEGRATED + "/apply", INTEGRATED + "/retry").contains(path)) {
            return true;
        }
        String demo = SchedulerDemoSecurityConfiguration.BASE_PATH;
        if ((get || post) && (path.equals(demo + "/csrf") || path.startsWith(demo + "/analytics/"))) return true;
        // V2.2 product integration: the admin's advanced analysis page (fixed research scenarios, never the live session)
        // uses the same one-click login instead of a separate test account.
        return (get && (Set.of(demo + "/strategies", demo + "/scenarios", demo + "/dynamic/scenarios").contains(path)
                || path.startsWith(demo + "/jobs/") || path.startsWith(demo + "/dynamic/jobs/")
                || ANALYSIS_STEP.matcher(path).matches()))
                || (post && ANALYSIS_COMMAND.matcher(path).matches());
    }

    private static boolean local(HttpServletRequest req) {
        var origins = Collections.list(req.getHeaders("Origin"));
        return LOOPBACK.contains(req.getRemoteAddr()) && HOSTS.contains(req.getServerName())
                && (origins.isEmpty() || (origins.size() == 1 && ORIGINS.contains(origins.get(0))));
    }

    private static String path(HttpServletRequest req) {
        return req.getRequestURI().substring(req.getContextPath().length());
    }
}
