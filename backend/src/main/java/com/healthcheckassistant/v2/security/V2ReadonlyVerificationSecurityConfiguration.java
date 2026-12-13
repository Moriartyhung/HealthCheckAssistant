package com.healthcheckassistant.v2.security;

import org.springframework.beans.factory.ObjectProvider;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.healthcheckassistant.v2.common.V2ErrorResponse;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.BeansException;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.boot.web.servlet.DelegatingFilterProxyRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.http.HttpMethod;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.ProviderManager;
import org.springframework.security.authentication.dao.DaoAuthenticationProvider;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.crypto.password.Pbkdf2PasswordEncoder;
import org.springframework.security.provisioning.InMemoryUserDetailsManager;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.www.BasicAuthenticationFilter;
import org.springframework.security.web.savedrequest.NullRequestCache;
import org.springframework.web.filter.OncePerRequestFilter;
import java.io.IOException;
import java.util.List;
import java.util.Set;
import java.util.UUID;

@Configuration(proxyBeanMethods=false)
@EnableWebSecurity
public class V2ReadonlyVerificationSecurityConfiguration {
    @Bean PasswordEncoder v2PasswordEncoder() {
        return Pbkdf2PasswordEncoder.defaultsForSpringSecurity_v5_8();
    }
    @Bean V2LocalIdentitySource.Identity v2LocalIdentity(Environment env,PasswordEncoder v2PasswordEncoder) {
        return V2LocalIdentitySource.load(env,v2PasswordEncoder);
    }
    @Bean InMemoryUserDetailsManager v2LocalUsers(V2LocalIdentitySource.Identity identity) {
        return identity.enabled() ? new InMemoryUserDetailsManager(identity.user()) : new InMemoryUserDetailsManager();
    }
    @Bean AuthenticationManager v2AuthenticationManager(InMemoryUserDetailsManager users,PasswordEncoder v2PasswordEncoder) {
        var provider = new DaoAuthenticationProvider(users);
        provider.setPasswordEncoder(v2PasswordEncoder);
        return new ProviderManager(provider);
    }
    @Bean SecurityFilterChain v2ReadonlyChain(HttpSecurity http,AuthenticationManager manager,
            V2LocalIdentitySource.Identity identity,ObjectMapper json,ObjectProvider<SyntheticDemoLogin> login) throws Exception {
        http.securityMatcher("/api/v2/**")
                .authenticationManager(manager)
                .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .requestCache(c -> c.requestCache(new NullRequestCache()))
                .authorizeHttpRequests(a -> a.requestMatchers(HttpMethod.GET,"/api/v2/**").hasRole("V2_READ")
                        .anyRequest().denyAll())
                .httpBasic(b -> b.authenticationEntryPoint((req,res,e) -> {
                    res.setHeader("WWW-Authenticate","Basic realm=\"V2 local read-only\"");
                    error(res,json,401,"UNAUTHENTICATED","請先登入");
                }))
                .exceptionHandling(e -> e.authenticationEntryPoint((req,res,x) -> {
                    res.setHeader("WWW-Authenticate","Basic realm=\"V2 local read-only\"");
                    error(res,json,401,"UNAUTHENTICATED","請先登入");
                }).accessDeniedHandler((req,res,x) -> error(res,json,403,"FORBIDDEN","無權存取此資源")));
        // Keep CSRF and security protections enabled. This instance is inside the V2 chain, not a global Filter bean.
        if (identity.enabled()) http.addFilterBefore(new OncePerRequestFilter() {
            @Override protected void doFilterInternal(HttpServletRequest req,HttpServletResponse res,FilterChain chain)
                    throws ServletException,IOException {
                if (!Set.of("127.0.0.1","::1","0:0:0:0:0:0:0:1").contains(req.getRemoteAddr())) {
                    error(res,json,403,"FORBIDDEN","僅允許本機驗證"); return;
                }
                chain.doFilter(req,res);
            }
        },BasicAuthenticationFilter.class);
        // The one-click controller is absent from @WebMvcTest slices; without it no token exists, so no filter.
        login.ifAvailable(bearer -> http.addFilterBefore(bearer.bearerFilter(), BasicAuthenticationFilter.class));
        return http.build();
    }
    @Bean static BeanPostProcessor v2OnlyServletRegistration() {
        // Boot 3.5's default registration is /*. Narrow even the proxy/firewall to V2, preserving V1 behavior.
        return new BeanPostProcessor() {
            @Override public Object postProcessBeforeInitialization(Object bean,String name) throws BeansException {
                if ("securityFilterChainRegistration".equals(name) && bean instanceof DelegatingFilterProxyRegistrationBean registration)
                    registration.setUrlPatterns(List.of("/api/v2/*"));
                return bean;
            }
        };
    }
    private static void error(HttpServletResponse res,ObjectMapper json,int status,String code,String message) throws IOException {
        res.setStatus(status); res.setHeader("Cache-Control","no-store");
        res.setContentType("application/json"); res.setCharacterEncoding("UTF-8");
        json.writeValue(res.getWriter(),new V2ErrorResponse(code,message,UUID.randomUUID().toString(),List.of()));
    }
}
