package com.showticket;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.showticket.mapper.PermissionMapper;
import com.showticket.service.impl.PermissionService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

import java.time.Duration;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class PermissionServiceTests {
    private static final String KEY = "auth:permissions:10";
    private final StringRedisTemplate redis = mock(StringRedisTemplate.class);
    @SuppressWarnings("unchecked")
    private final ValueOperations<String, String> values = mock(ValueOperations.class);
    private final PermissionMapper mapper = mock(PermissionMapper.class);
    private final ObjectMapper json = new ObjectMapper();

    @BeforeEach
    void setUp() {
        when(redis.opsForValue()).thenReturn(values);
    }

    @Test
    void cachedPermissionsAndEmptyArrayDoNotReadDatabase() {
        when(values.get(KEY)).thenReturn("[\"order:read\",\"order:buy\"]", "[]");
        PermissionService service = new PermissionService(redis, mapper, json, Duration.ofMinutes(30));
        assertEquals(Set.of("order:read", "order:buy"), service.findCodes(10L));
        assertEquals(Set.of(), service.findCodes(10L));
        verifyNoInteractions(mapper);
    }

    @Test
    void missedOrExpiredCacheReloadsUsingConfiguredTtl() {
        Duration ttl = Duration.ofSeconds(2);
        PermissionService service = new PermissionService(redis, mapper, json, ttl);
        when(values.get(KEY)).thenReturn(null, "[\"order:read\"]", null);
        when(mapper.findCodes(10L)).thenReturn(Set.of("order:read"), Set.of());
        assertEquals(Set.of("order:read"), service.findCodes(10L));
        assertEquals(Set.of("order:read"), service.findCodes(10L));
        assertEquals(Set.of(), service.findCodes(10L));
        verify(mapper, times(2)).findCodes(10L);
        verify(values).set(KEY, "[\"order:read\"]", ttl);
        verify(values).set(KEY, "[]", ttl);
    }

    @Test
    void redisReadAndWriteFailureUseDatabasePermissions() {
        DataAccessResourceFailureException outage = new DataAccessResourceFailureException("Redis unavailable");
        when(values.get(KEY)).thenThrow(outage);
        doThrow(outage).when(values).set(eq(KEY), anyString(), any(Duration.class));
        when(mapper.findCodes(10L)).thenReturn(Set.of("audit:read"));
        PermissionService service = new PermissionService(redis, mapper, json, Duration.ofMinutes(30));
        assertEquals(Set.of("audit:read"), service.findCodes(10L));
    }

    @Test
    void corruptCacheAndUnavailableDatabasePropagateFailure() {
        when(values.get(KEY)).thenReturn("{broken");
        when(mapper.findCodes(10L)).thenThrow(new DataAccessResourceFailureException("Database unavailable"));
        PermissionService service = new PermissionService(redis, mapper, json, Duration.ofMinutes(30));
        assertThrows(DataAccessResourceFailureException.class, () -> service.findCodes(10L));
        verify(values, never()).set(anyString(), anyString(), any(Duration.class));
    }
}
