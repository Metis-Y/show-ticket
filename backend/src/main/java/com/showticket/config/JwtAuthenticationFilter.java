package com.showticket.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.showticket.dto.UserDTO;
import com.showticket.service.impl.PermissionService;
import com.showticket.utils.JwtUtil;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.JwtException;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpHeaders;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.context.RequestAttributeSecurityContextRepository;
import org.springframework.security.web.util.matcher.RequestMatcher;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.Set;

@Slf4j
@RequiredArgsConstructor
class JwtAuthenticationFilter extends OncePerRequestFilter {
    private final RequestAttributeSecurityContextRepository requestContexts = new RequestAttributeSecurityContextRepository();
    private final JwtUtil jwt;
    private final PermissionService permissions;
    private final ObjectMapper json;
    private final RequestMatcher noAccessToken;
    private final RequestMatcher publicEndpoints;

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return noAccessToken.matches(request);
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        UserDTO user = readUser(request.getHeader(HttpHeaders.AUTHORIZATION));
        if (user == null) {
            chain.doFilter(request, response);
            return;
        }

        Set<String> codes;
        try {
            codes = permissions.findCodes(user.getId());
        } catch (DataAccessException e) {
            log.error("查询用户权限失败，userId={}，type={}", user.getId(), e.getClass().getSimpleName());
            if (publicEndpoints.matches(request)) {
                chain.doFilter(request, response);
            } else {
                SecurityConfig.writeError(response, json, 503, "权限服务暂不可用");
            }
            return;
        }

        var authorities = codes.stream().map(SimpleGrantedAuthority::new).toList();
        var context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(UsernamePasswordAuthenticationToken.authenticated(user, null, authorities));
        SecurityContextHolder.setContext(context);
        // SSE 结束时容器会对同一请求做 ASYNC 派发。沿用本次验签结果，不创建登录会话。
        requestContexts.saveContext(context, request, response);
        chain.doFilter(request, response);
    }

    private UserDTO readUser(String header) {
        if (header == null || header.isBlank()) {
            return null;
        }
        String token = header.regionMatches(true, 0, "Bearer ", 0, 7) ? header.substring(7) : header;
        try {
            Claims claims = jwt.verify(token);
            if (claims.getExpiration() == null) {
                return null;
            }
            UserDTO user = new UserDTO();
            user.setId(Long.valueOf(claims.getSubject()));
            user.setNickName(claims.get("nickName", String.class));
            user.setIcon(claims.get("icon", String.class));
            return user;
        } catch (JwtException | IllegalArgumentException e) {
            return null;
        }
    }
}
