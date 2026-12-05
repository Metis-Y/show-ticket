package com.showticket.utils;

import io.jsonwebtoken.Claims;
import org.springframework.http.server.ServerHttpRequest;
import org.springframework.http.server.ServerHttpResponse;
import org.springframework.http.server.ServletServerHttpRequest;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.WebSocketHandler;
import org.springframework.web.socket.server.HandshakeInterceptor;

import jakarta.annotation.Resource;
import java.time.Instant;
import java.util.Map;

/**
 * WebSocket 握手鉴权。
 *
 * <p>浏览器不能给 WebSocket 加自定义 header，所以前端把 access token 放在 URL query 里
 * （{@code ws://host/ws?token=xxx}）。这里用和 REST 接口同一套 {@link JwtUtil} 验签，
 * 验出 userId 后写进握手 attributes，供 CONNECT 帧挂到 Principal 上。</p>
 *
 * <p>不验签的后果：任何人都能连上来，服务端分不清连接属于谁，要么收不到定向消息，
 * 要么可能订阅到别人的消息。</p>
 */
@Component
public class WsHandshakeInterceptor implements HandshakeInterceptor {

    /** 握手 attributes 里存 userId 的 key */
    public static final String USER_ID = "wsUserId";
    public static final String EXPIRATION = "wsTokenExpiration";

    @Resource
    private JwtUtil jwtUtil;

    @Override
    public boolean beforeHandshake(ServerHttpRequest request, ServerHttpResponse response,
                                   WebSocketHandler wsHandler, Map<String, Object> attributes) {
        String token = null;
        if (request instanceof ServletServerHttpRequest servletRequest) {
            token = servletRequest.getServletRequest().getParameter("token");
        }
        if (token == null || token.isBlank()) {
            return false;
        }
        try {
            Claims claims = jwtUtil.verify(token);
            if (claims.getExpiration() == null || !Instant.now().isBefore(claims.getExpiration().toInstant())) {
                return false;
            }
            attributes.put(USER_ID, Long.valueOf(claims.getSubject()));
            attributes.put(EXPIRATION, claims.getExpiration().toInstant());
            return true;
        } catch (Exception e) {
            // 过期 / 签名非法：拒绝握手
            return false;
        }
    }

    @Override
    public void afterHandshake(ServerHttpRequest request, ServerHttpResponse response,
                               WebSocketHandler wsHandler, Exception exception) {
    }
}
