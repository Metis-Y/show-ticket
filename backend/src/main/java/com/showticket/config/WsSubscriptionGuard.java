package com.showticket.config;

import com.showticket.service.impl.PermissionService;
import com.showticket.utils.WsHandshakeInterceptor;
import lombok.RequiredArgsConstructor;
import org.springframework.messaging.Message;
import org.springframework.messaging.MessageChannel;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.support.ChannelInterceptor;
import org.springframework.messaging.support.MessageHeaderAccessor;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.Map;
import java.util.regex.Pattern;

@Component
@RequiredArgsConstructor
public class WsSubscriptionGuard implements ChannelInterceptor {
    private static final Pattern ADMISSION = Pattern.compile("/topic/admission/[1-9][0-9]{0,18}");
    private final PermissionService permissions;

    @Override
    public Message<?> preSend(Message<?> message, MessageChannel channel) {
        StompHeaderAccessor frame = MessageHeaderAccessor.getAccessor(message, StompHeaderAccessor.class);
        if (frame == null || frame.getCommand() == null) {
            return message;
        }
        switch (frame.getCommand()) {
            case CONNECT, STOMP -> {
                Long userId = authenticatedUser(frame);
                frame.setUser(userId::toString);
            }
            case SUBSCRIBE -> {
                Long userId = authenticatedUser(frame);
                if (frame.getUser() == null || !userId.toString().equals(frame.getUser().getName())
                        || !allowed(frame.getDestination(), userId)) {
                    throw new AccessDeniedException("没有订阅权限");
                }
            }
            case SEND -> throw new AccessDeniedException("此连接仅用于接收通知");
            default -> { }
        }
        return message;
    }

    private boolean allowed(String destination, Long userId) {
        if (destination == null) {
            return false;
        }
        return switch (destination) {
            case "/user/queue/show-remind", "/user/queue/waitlist-result" -> true;
            case "/user/queue/ticket-status" -> permissions.findCodes(userId).contains("ticket:read");
            default -> ADMISSION.matcher(destination).matches()
                    && permissions.findCodes(userId).contains("ticket:verification:read");
        };
    }

    private Long authenticatedUser(StompHeaderAccessor frame) {
        Map<String, Object> attributes = frame.getSessionAttributes();
        if (attributes != null && attributes.get(WsHandshakeInterceptor.USER_ID) instanceof Long id
                && attributes.get(WsHandshakeInterceptor.EXPIRATION) instanceof Instant expiry
                && Instant.now().isBefore(expiry)) {
            return id;
        }
        throw new AccessDeniedException("连接身份无效或已过期");
    }
}
