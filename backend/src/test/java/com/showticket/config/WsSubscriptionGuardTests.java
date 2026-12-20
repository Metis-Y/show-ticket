package com.showticket.config;

import com.showticket.service.impl.PermissionService;
import com.showticket.utils.WsHandshakeInterceptor;
import org.junit.jupiter.api.Test;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.support.MessageBuilder;
import org.springframework.security.access.AccessDeniedException;

import java.time.Instant;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class WsSubscriptionGuardTests {
    private final PermissionService permissions = mock(PermissionService.class);
    private final WsSubscriptionGuard guard = new WsSubscriptionGuard(permissions);

    @Test
    void connectsWithTheHandshakeIdentity() {
        var headers = frame(StompCommand.CONNECT, null, 7L);
        guard.preSend(message(headers), null);
        assertEquals("7", headers.getUser().getName());
    }

    @Test
    void restrictsPrivateAndStaffDestinationsAndRejectsSend() {
        when(permissions.findCodes(7L)).thenReturn(Set.of("ticket:read"));
        when(permissions.findCodes(8L)).thenReturn(Set.of("ticket:verification:read"));
        assertDoesNotThrow(() -> subscribe("/user/queue/ticket-status", 7L));
        assertDoesNotThrow(() -> subscribe("/topic/admission/12", 8L));
        for (String denied : Set.of("/queue/ticket-status-userAnothersSession", "/user/8/queue/ticket-status",
                "/topic/admission/12", "/topic/admission/*")) {
            assertThrows(AccessDeniedException.class, () -> subscribe(denied, 7L));
        }
        assertThrows(AccessDeniedException.class, () -> subscribe("/user/queue/ticket-status", 8L));
        assertThrows(AccessDeniedException.class, () -> guard.preSend(
                message(frame(StompCommand.SEND, "/topic/admission/12", 8L)), null));
    }

    @Test
    void rejectsSubscriptionAfterTokenExpiry() {
        when(permissions.findCodes(7L)).thenReturn(Set.of("ticket:read"));
        var headers = frame(StompCommand.SUBSCRIBE, "/user/queue/ticket-status", 7L);
        headers.setUser(() -> "7");
        headers.setSessionAttributes(Map.of(WsHandshakeInterceptor.USER_ID, 7L,
                WsHandshakeInterceptor.EXPIRATION, Instant.now().minusSeconds(1)));
        assertThrows(AccessDeniedException.class, () -> guard.preSend(message(headers), null));
    }

    private void subscribe(String destination, Long user) {
        var headers = frame(StompCommand.SUBSCRIBE, destination, user);
        headers.setUser(user::toString);
        guard.preSend(message(headers), null);
    }

    private StompHeaderAccessor frame(StompCommand command, String destination, Long user) {
        var headers = StompHeaderAccessor.create(command);
        if (destination != null) {
            headers.setDestination(destination);
        }
        headers.setSessionAttributes(Map.of(WsHandshakeInterceptor.USER_ID, user,
                WsHandshakeInterceptor.EXPIRATION, Instant.now().plusSeconds(300)));
        return headers;
    }

    private org.springframework.messaging.Message<byte[]> message(StompHeaderAccessor headers) {
        headers.setLeaveMutable(true);
        return MessageBuilder.createMessage(new byte[0], headers.getMessageHeaders());
    }
}
