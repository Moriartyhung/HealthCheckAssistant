package com.healthcheckassistant.v2.security;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.healthcheckassistant.v2.common.V2ApiException;
import com.healthcheckassistant.v2.common.V2ErrorResponse;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.core.env.Environment;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authorization.AuthorizationDecision;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.intercept.AuthorizationFilter;
import org.springframework.security.web.csrf.CookieCsrfTokenRepository;
import org.springframework.security.web.csrf.CsrfFilter;
import org.springframework.security.web.savedrequest.NullRequestCache;
import org.springframework.web.filter.OncePerRequestFilter;
import java.io.IOException;
import java.util.List;
import java.util.Set;
import java.util.UUID;

@Configuration(proxyBeanMethods=false)
public class V2DraftSessionSecurityConfiguration {
    @Bean V2DraftSessionSettings v2DraftSessionSettings(Environment env,V2LocalIdentitySource.Identity identity) {
        return V2DraftSessionSettings.load(env,identity);
    }
    @Bean @Order(0)
    SecurityFilterChain v2DraftSessionChain(HttpSecurity http,AuthenticationManager manager,
            SessionPreparationPolicy policy,ObjectMapper json) throws Exception {
        var csrf = new CookieCsrfTokenRepository();
        csrf.setCookieName("HC_V2_CSRF"); csrf.setHeaderName("X-HC-V2-CSRF");
        csrf.setCookieCustomizer(c -> c.httpOnly(true).path("/api/v2").sameSite("Strict"));
        http.securityMatcher(SessionPreparationPolicy::matches)
            .authenticationManager(manager)
            .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
            .requestCache(c -> c.requestCache(new NullRequestCache()))
            .csrf(c -> c.csrfTokenRepository(csrf))
            .authorizeHttpRequests(a -> a.anyRequest().access((authentication,context) -> {
                var roles=authentication.get().getAuthorities().stream().map(Object::toString).collect(java.util.stream.Collectors.toSet());
                return new AuthorizationDecision(roles.containsAll(Set.of("ROLE_V2_READ","ROLE_V2_PREVIEW","ROLE_V2_SESSION_MANAGE")));
            }))
            .httpBasic(b -> b.authenticationEntryPoint((req,res,e) -> unauthenticated(res,json)))
            .exceptionHandling(e -> e.authenticationEntryPoint((req,res,x) -> unauthenticated(res,json))
                .accessDeniedHandler((req,res,x) -> error(res,json,403,"FORBIDDEN","無權執行此操作")));
        // Instances are scoped to this chain; never register servlet Filter beans affecting V1.
        http.addFilterBefore(new OncePerRequestFilter() {
            protected void doFilterInternal(HttpServletRequest req,HttpServletResponse res,FilterChain chain)
                    throws ServletException,IOException {
                try { policy.checkRequest(req); }
                catch(V2ApiException e) { error(res,json,e.status(),e.code(),e.getMessage()); return; }
                chain.doFilter(req,res);
            }
        },CsrfFilter.class);
        http.addFilterAfter(new OncePerRequestFilter() {
            protected void doFilterInternal(HttpServletRequest req,HttpServletResponse res,FilterChain chain)
                    throws ServletException,IOException {
                policy.approve(req); chain.doFilter(req,res);
            }
        },AuthorizationFilter.class);
        return http.build();
    }
    private static void unauthenticated(HttpServletResponse res,ObjectMapper json) throws IOException {
        res.setHeader("WWW-Authenticate","Basic realm=\"V2 local preparation\"");
        error(res,json,401,"UNAUTHENTICATED","請先登入");
    }
    private static void error(HttpServletResponse res,ObjectMapper json,int status,String code,String message) throws IOException {
        res.setStatus(status);res.setHeader("Cache-Control","no-store");res.setContentType("application/json");res.setCharacterEncoding("UTF-8");
        json.writeValue(res.getWriter(),new V2ErrorResponse(code,message,UUID.randomUUID().toString(),List.of()));
    }
}
