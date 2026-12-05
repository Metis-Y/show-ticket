package com.showticket.config;

import com.showticket.utils.WsHandshakeInterceptor;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Configuration;
import org.springframework.messaging.simp.config.ChannelRegistration;
import org.springframework.messaging.simp.config.MessageBrokerRegistry;
import org.springframework.web.socket.config.annotation.EnableWebSocketMessageBroker;
import org.springframework.web.socket.config.annotation.StompEndpointRegistry;
import org.springframework.web.socket.config.annotation.WebSocketMessageBrokerConfigurer;

/**
 * WebSocket 配置：STOMP over WebSocket，用于演出开售提醒等「服务端主动推送」场景。
 *
 * <p>前端握手时把 JWT 放在 URL query（{@code ?token=xxx}），由 {@link WsHandshakeInterceptor}
 * 验签；验出的 userId 在 CONNECT 帧挂到 Principal 上，之后
 * {@code convertAndSendToUser(userId, "/queue/show-remind", payload)} 才能定向推给该用户的连接。</p>
 */
@Configuration
@EnableWebSocketMessageBroker
@RequiredArgsConstructor
public class WebSocketConfig implements WebSocketMessageBrokerConfigurer {
    private final WsHandshakeInterceptor wsHandshakeInterceptor;
    private final WsSubscriptionGuard subscriptions;

    @Override
    public void registerStompEndpoints(StompEndpointRegistry registry) {
        registry.addEndpoint("/ws")
                .addInterceptors(wsHandshakeInterceptor)
                .setAllowedOriginPatterns("*");
    }

    @Override
    public void configureMessageBroker(MessageBrokerRegistry registry) {
        registry.enableSimpleBroker("/queue", "/topic");
        registry.setUserDestinationPrefix("/user");
    }

    @Override
    public void configureClientInboundChannel(ChannelRegistration registration) {
        registration.interceptors(subscriptions);
    }
}
