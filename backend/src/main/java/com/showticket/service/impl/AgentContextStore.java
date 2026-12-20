package com.showticket.service.impl;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.showticket.dto.AgentContext;
import com.showticket.entity.AgentTurn;
import com.showticket.mapper.AgentContextMapper;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Duration;
import java.util.List;

@Slf4j
@Service
public class AgentContextStore {

    private static final String CACHE_KEY = "agent:context:";
    private static final Duration CACHE_TTL = Duration.ofMinutes(30);

    @Resource
    private AgentContextMapper contextMapper;
    @Resource
    private StringRedisTemplate redis;
    @Resource
    private ObjectMapper objectMapper;
    @Resource
    private TransactionTemplate transactionTemplate;

    public AgentContext load(Long userId) {
        String key = CACHE_KEY + userId;
        String cached = redis.opsForValue().get(key);
        if (cached != null) {
            try {
                AgentContext context = objectMapper.readValue(cached, AgentContext.class);
                redis.expire(key, CACHE_TTL);
                return context;
            } catch (JsonProcessingException e) {
                log.warn("会话缓存格式错误，从数据库恢复，userId={}", userId);
            }
        }

        AgentContext context = contextMapper.findContext(userId);
        if (context == null) {
            return new AgentContext();
        }

        List<AgentTurn> turns = contextMapper.findTurns(userId, context.getSummaryTurnId());
        context.setMessages(turns);
        cache(key, context);
        return context;
    }

    public List<AgentTurn> history(Long userId) {
        return contextMapper.findTurns(userId, 0);
    }

    public void save(Long userId, AgentContext context, AgentTurn turn) {
        // 模型回复完成后才开启短事务。先清旧缓存，事务失败时可以从 MySQL 恢复。
        String key = CACHE_KEY + userId;
        redis.delete(key);
        transactionTemplate.executeWithoutResult(status -> {
            contextMapper.insertTurn(userId, turn);
            contextMapper.saveContext(userId, context);
        });

        context.getMessages().add(turn);
        cache(key, context);
    }

    public void clear(Long userId) {
        redis.delete(CACHE_KEY + userId);
        transactionTemplate.executeWithoutResult(status -> {
            contextMapper.deleteTurns(userId);
            contextMapper.deleteContext(userId);
        });
    }

    private void cache(String key, AgentContext context) {
        try {
            String value = objectMapper.writeValueAsString(context);
            redis.opsForValue().set(key, value, CACHE_TTL);
        } catch (JsonProcessingException | DataAccessException e) {
            log.warn("会话缓存写入失败，下次从数据库恢复，key={}", key);
        }
    }
}
