package com.showticket;

import com.showticket.dto.UserDTO;
import com.showticket.entity.TicketOrder;
import com.showticket.mapper.ShowMapper;
import com.showticket.service.impl.TicketOrderServiceImpl;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;

import static com.showticket.utils.RedisConstants.ORDER_CREATING_KEY;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class OrderOwnershipTests {
    private final TicketOrderServiceImpl service = spy(new TicketOrderServiceImpl());

    @BeforeEach
    void authenticate() {
        // 手工 new 出来的 service 不经过 Spring 注入，查询订单详情会用到 showMapper。
        ReflectionTestUtils.setField(service, "showMapper", mock(ShowMapper.class));
        UserDTO user = new UserDTO();
        user.setId(1L);
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                user, null, List.of(new SimpleGrantedAuthority("order:read"), new SimpleGrantedAuthority("order:buy"))));
    }

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void sameRoleCannotSeeOrPayAnotherUsersOrder() {
        TicketOrder other = new TicketOrder();
        other.setUserId(2L);
        doReturn(other).when(service).getById(99L);
        assertEquals("订单不存在", service.queryOrderById(99L).getErrorMsg());
        assertEquals("订单不存在", service.payOrder(99L).getErrorMsg());
        other.setUserId(1L);
        assertSame(other, service.queryOrderById(99L).getData());
    }

    @Test
    void onlyOwnerCanSeePendingMarkerAndOldMarkersRevealNothing() {
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        @SuppressWarnings("unchecked")
        ValueOperations<String, String> values = mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(values);
        when(values.get(ORDER_CREATING_KEY + 99L)).thenReturn("user:2", "1", "user:1");
        ReflectionTestUtils.setField(service, "stringRedisTemplate", redis);
        doReturn(null).when(service).getById(99L);
        assertFalse(service.queryOrderById(99L).getSuccess());
        assertFalse(service.queryOrderById(99L).getSuccess());
        assertTrue(service.queryOrderById(99L).getSuccess());
        assertNull(service.queryOrderById(99L).getData());
    }
}
