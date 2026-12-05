package com.showticket.service.impl;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.showticket.mapper.PermissionMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.util.Arrays;
import java.util.Objects;
import java.util.Set;

@Slf4j
@Service
public class PermissionService {
    private static final String KEY_PREFIX = "auth:permissions:";

    private final StringRedisTemplate redis;
    private final PermissionMapper mapper;
    private final ObjectMapper json;
    private final Duration ttl;

    public PermissionService(StringRedisTemplate redis, PermissionMapper mapper, ObjectMapper json,
                             @Value("${app.auth.permissions-ttl:30m}") Duration ttl) {
        if (ttl.isZero() || ttl.isNegative()) {
            throw new IllegalArgumentException("权限缓存 TTL 必须大于零");
        }
        this.redis = redis;
        this.mapper = mapper;
        this.json = json;
        this.ttl = ttl;
    }

    public Set<String> findCodes(Long userId) {
        String key = KEY_PREFIX + userId;
        try {
            String cached = redis.opsForValue().get(key);
            if (cached != null) {
                String[] codes = json.readValue(cached, String[].class);
                if (codes != null && Arrays.stream(codes).noneMatch(Objects::isNull)) {
                    return Set.copyOf(Arrays.asList(codes));
                }
            }
        } catch (DataAccessException | JsonProcessingException e) {
            log.warn("读取权限缓存失败，查询数据库，userId={}，type={}", userId, e.getClass().getSimpleName());
        }

        Set<String> codes = mapper.findCodes(userId);
        try {
            redis.opsForValue().set(key, json.writeValueAsString(codes), ttl);
        } catch (DataAccessException | JsonProcessingException e) {
            log.warn("回填权限缓存失败，userId={}，type={}", userId, e.getClass().getSimpleName());
        }
        return codes;
    }
}
