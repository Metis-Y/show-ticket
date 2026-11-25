package com.showticket.config;

import com.showticket.utils.WsHandshakeInterceptor;
import org.springframework.context.annotation.Configuration;
import org.springframework.messaging.Message;
import org.springframework.messaging.MessageChannel;
import org.springframework.messaging.simp.config.ChannelRegistration;
import org.springframework.messaging.simp.config.MessageBrokerRegistry;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.support.ChannelInterceptor;
import org.springframework.messaging.support.MessageHeaderAccessor;
import org.springframework.web.socket.config.annotation.EnableWebSocketMessageBroker;
import org.springframework.web.socket.config.annotation.StompEndpointRegistry;
import org.springframework.web.socket.config.annotation.WebSocketMessageBrokerConfigurer;

import jakarta.annotation.Resource;
import java.security.Principal;
import java.util.Map;

/**
 * WebSocket 配置：STOMP over WebSocket，用于演出开售提醒等「服务端主动推送」场景。
 *
 * <p>前端握手时把 JWT 放在 URL query（{@code ?token=xxx}），由 {@link WsHandshakeInterceptor}
 * 验签；验出的 userId 在 CONNECT 帧挂到 Principal 上，之后
 * {@code convertAndSendToUser(userId, "/queue/show-remind", payload)} 才能定向推给该用户的连接。</p>
 */
@Configuration
@EnableWebSocketMessageBroker
public class WebSocketConfig implements WebSocketMessageBrokerConfigurer {

    @Resource
    private WsHandshakeInterceptor wsHandshakeInterceptor;

    @Override
    public void registerStompEndpoints(StompEndpointRegistry registry) {
        registry.addEndpoint("/ws")
                .addInterceptors(wsHandshakeInterceptor)
                .setAllowedOriginPatterns("*");
    }

    @Override
    public void configureMessageBroker(MessageBrokerRegistry registry) {
        // 只用内置简单 broker：推送目的地以 /queue 开头（点对点，配合 /user 前缀）
        registry.enableSimpleBroker("/queue");
        registry.setUserDestinationPrefix("/user");
    }

    @Override
    public void configureClientInboundChannel(ChannelRegistration registration) {
        registration.interceptors(new ChannelInterceptor() {
            @Override
            public Message<?> preSend(Message<?> message, MessageChannel channel) {
                StompHeaderAccessor accessor =
                        MessageHeaderAccessor.getAccessor(message, StompHeaderAccessor.class);
                if (accessor != null && StompCommand.CONNECT.equals(accessor.getCommand())) {
                    Map<String, Object> attrs = accessor.getSessionAttributes();
                    Object userId = attrs == null ? null : attrs.get(WsHandshakeInterceptor.USER_ID);
                    if (userId != null) {
                        // Principal 是函数式接口，getName() 返回 userId 字符串
                        Principal principal = () -> String.valueOf(userId);
                        accessor.setUser(principal);
                    }
                }
                return message;
            }
        });
    }
}