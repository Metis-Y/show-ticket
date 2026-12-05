package com.showticket.config;

import org.redisson.Redisson;
import org.redisson.api.RedissonClient;
import org.redisson.config.Config;
import org.springframework.boot.autoconfigure.data.redis.RedisProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class RedissonConfig {
    @Bean(destroyMethod = "shutdown")
    public RedissonClient redissonClient(RedisProperties redis) {
        Config config = new Config();
        String scheme = redis.getSsl().isEnabled() ? "rediss://" : "redis://";
        var server = config.useSingleServer()
                .setAddress(scheme + redis.getHost() + ":" + redis.getPort())
                .setDatabase(redis.getDatabase());
        if (redis.getUsername() != null && !redis.getUsername().isBlank()) {
            server.setUsername(redis.getUsername());
        }
        if (redis.getPassword() != null && !redis.getPassword().isEmpty()) {
            server.setPassword(redis.getPassword());
        }
        return Redisson.create(config);
    }
}
