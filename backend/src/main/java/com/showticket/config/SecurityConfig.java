package com.showticket.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.showticket.dto.Result;
import com.showticket.service.impl.PermissionService;
import com.showticket.utils.JwtUtil;
import jakarta.servlet.DispatcherType;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.AnonymousAuthenticationFilter;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.security.web.util.matcher.OrRequestMatcher;
import org.springframework.security.web.util.matcher.RequestMatcher;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;

@Configuration
@EnableMethodSecurity
public class SecurityConfig {
    private static final PathPatternRequestMatcher.Builder PATH = PathPatternRequestMatcher.withDefaults();
    private static final RequestMatcher NO_ACCESS_TOKEN = new OrRequestMatcher(
            routes(HttpMethod.POST, "/user/code", "/user/login", "/user/refresh", "/user/logout"),
            PATH.matcher(HttpMethod.GET, "/ws"));
    private static final RequestMatcher PUBLIC = new OrRequestMatcher(NO_ACCESS_TOKEN,
            reads("/venue/{id}", "/venue/of/type", "/venue/of/name", "/venue/uv/{id}",
                    "/show/list/{venueId}", "/show/search", "/show/{id}/refund-policy",
                    "/show/{id}/refund-estimate", "/show-type/list", "/review/hot", "/favicon.ico"));

    @Bean
    SecurityFilterChain securityFilterChain(HttpSecurity http, JwtUtil jwt, PermissionService permissions,
                                            ObjectMapper json) throws Exception {
        http.csrf(AbstractHttpConfigurer::disable)
                .formLogin(AbstractHttpConfigurer::disable)
                .httpBasic(AbstractHttpConfigurer::disable)
                .logout(AbstractHttpConfigurer::disable)
                .requestCache(AbstractHttpConfigurer::disable)
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .exceptionHandling(errors -> errors
                        .authenticationEntryPoint((request, response, error) -> {
                            response.setHeader(HttpHeaders.WWW_AUTHENTICATE, "Bearer");
                            writeError(response, json, 401, "请先登录或刷新登录状态");
                        })
                        .accessDeniedHandler((request, response, error) ->
                                writeError(response, json, 403, "没有访问权限")))
                .authorizeHttpRequests(auth -> auth
                        .dispatcherTypeMatchers(DispatcherType.ERROR).permitAll()
                        .requestMatchers(PUBLIC).permitAll()
                        .requestMatchers(
                                reads("/user/me", "/user/permissions", "/user/info/{id}", "/user/{id}",
                                        "/user/sign/count", "/ticket-order/{id}", "/ticket-order/of/me",
                                        "/show-collect/mine", "/agent/history",
                                        "/follow/or/not/{id}", "/follow/common/{id}",
                                        "/review/of/me", "/review/{id}", "/review/likes/{id}",
                                        "/review/of/user", "/review/of/follow",
                                        "/tickets", "/tickets/{id}", "/tickets/{id}/refund-preview",
                                        "/tickets/{id}/special-refund-eligibility", "/staff/shows",
                                        "/staff/shows/{id}/admission", "/staff/shows/{id}/verifications",
                                        "/admin/operation-logs", "/admin/operation-logs/{id}"),
                                routes(HttpMethod.POST, "/user/sign", "/agent/chat", "/ticket-order/grab/{id}",
                                        "/ticket-order/pay/{id}", "/show-collect/{showId}",
                                        "/review", "/upload/review",
                                        "/tickets/{id}/refund", "/staff/ticket-verifications"),
                                routes(HttpMethod.PUT, "/follow/{id}/{isFollow}", "/review/like/{id}"),
                                routes(HttpMethod.DELETE, "/show-collect/{showId}", "/agent/history")
                        ).authenticated()
                        .requestMatchers(
                                reads("/support/drafts/{id}/result"),
                                routes(HttpMethod.POST, "/support/drafts/{id}/materials",
                                        "/support/drafts/{id}/preview", "/support/drafts/{id}/confirm",
                                        "/support/drafts/{id}/cancel")
                        ).authenticated()
                        .anyRequest().denyAll())
                .addFilterBefore(new JwtAuthenticationFilter(jwt, permissions, json, NO_ACCESS_TOKEN, PUBLIC),
                        AnonymousAuthenticationFilter.class);
        return http.build();
    }

    private static RequestMatcher reads(String... paths) {
        return new OrRequestMatcher(routes(HttpMethod.GET, paths), routes(HttpMethod.HEAD, paths));
    }

    private static RequestMatcher routes(HttpMethod method, String... paths) {
        return new OrRequestMatcher(Arrays.stream(paths).<RequestMatcher>map(path -> PATH.matcher(method, path))
                .toList());
    }

    static void writeError(HttpServletResponse response, ObjectMapper json, int status, String message)
            throws IOException {
        response.setStatus(status);
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        json.writeValue(response.getOutputStream(), Result.fail(message));
    }
}
