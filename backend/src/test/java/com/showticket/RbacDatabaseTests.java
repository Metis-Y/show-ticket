package com.showticket;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.showticket.entity.User;
import com.showticket.service.impl.UserRegistrationService;
import com.showticket.support.ContainerIntegrationSupport;
import com.showticket.utils.JwtUtil;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

import static com.showticket.utils.RedisConstants.LOGIN_CODE_KEY;
import static com.showticket.utils.RedisConstants.LOGIN_REFRESH_KEY;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

// 依赖已升级的 MySQL schema、Redis 和 RabbitMQ。测试数据通过数据库事务回滚。
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class RbacDatabaseTests extends ContainerIntegrationSupport {
    @Autowired private MockMvc mvc;
    @Autowired private ObjectMapper json;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private StringRedisTemplate redis;
    @Autowired private UserRegistrationService registration;
    @Autowired private JwtUtil jwt;

    @Test
    void firstLoginIgnoresClientRoleAndAssignsUser() throws Exception {
        String phone = freshPhone();
        redis.opsForValue().set(LOGIN_CODE_KEY + phone, "012345", Duration.ofMinutes(1));
        String refresh = null;
        Long userId = null;
        try {
            var response = mvc.perform(post("/user/login").contentType(MediaType.APPLICATION_JSON).content("""
                    {"phone":"%s","code":"012345","role":"ADMIN","roleId":3,"roles":["STAFF"]}
                    """.formatted(phone)))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.success").value(true))
                    .andReturn().getResponse();
            var tokens = json.readTree(response.getContentAsByteArray()).path("data");
            refresh = tokens.path("refreshToken").asText();
            String access = tokens.path("accessToken").asText();
            userId = Long.valueOf(jwt.verify(access).getSubject());
            assertEquals(List.of("USER"), jdbc.queryForList("""
                    SELECT r.code FROM user_role ur JOIN `role` r ON r.id = ur.role_id WHERE ur.user_id = ?
                    """, String.class, userId));
            mvc.perform(get("/user/permissions").header(HttpHeaders.AUTHORIZATION, access))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.data").isArray());
            mvc.perform(get("/admin/operation-logs").header(HttpHeaders.AUTHORIZATION, access))
                    .andExpect(status().isForbidden());
        } finally {
            redis.delete(LOGIN_CODE_KEY + phone);
            if (refresh != null) {
                redis.delete(LOGIN_REFRESH_KEY + refresh);
            }
            if (userId != null) {
                redis.delete("auth:permissions:" + userId);
            }
        }
    }

    @Test
    void logFiltersFixedPaginationAndStableOrderUseMysql() throws Exception {
        User admin = registration.register(freshPhone());
        jdbc.update("""
                INSERT INTO user_role (user_id, role_id) SELECT ?, id FROM `role` WHERE code = 'ADMIN'
                """, admin.getId());
        String module = "test-" + UUID.randomUUID();
        LocalDateTime time = LocalDateTime.of(2026, 12, 5, 14, 0);
        for (long action = 1; action <= 16; action++) {
            insertLog(admin.getId(), module, action, false, time);
        }
        insertLog(admin.getId(), module, 99L, true, time);
        insertLog(admin.getId(), module, 98L, false, time.minusHours(2));
        insertLog(admin.getId(), module + "-other", 97L, false, time);
        String access = jwt.issueAccess(admin.getId(), admin.getNickName(), null);
        try {
            mvc.perform(get("/admin/operation-logs").header(HttpHeaders.AUTHORIZATION, access)
                            .param("userId", admin.getId().toString()).param("module", module)
                            .param("success", "false").param("startTime", "2026-12-05T13:00:00")
                            .param("endTime", "2026-12-05T14:00:00"))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.total").value(16))
                    .andExpect(jsonPath("$.data.length()").value(15))
                    .andExpect(jsonPath("$.data[0].targetId").value("16"))
                    .andExpect(jsonPath("$.data[14].targetId").value("2"));
            mvc.perform(get("/admin/operation-logs").header(HttpHeaders.AUTHORIZATION, access)
                            .param("page", "2").param("userId", admin.getId().toString())
                            .param("module", module).param("success", "false")
                            .param("startTime", "2026-12-05T13:00:00").param("endTime", "2026-12-05T14:00:00"))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.data.length()").value(1))
                    .andExpect(jsonPath("$.data[0].targetId").value("1"));
            Long id = jdbc.queryForObject(
                    "SELECT id FROM operation_log WHERE user_id = ? AND module = ? AND target_id = 1",
                    Long.class, admin.getId(), module);
            mvc.perform(get("/admin/operation-logs/{id}", id).header(HttpHeaders.AUTHORIZATION, access))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.data.reason").value("测试失败原因"));
            assertEquals(19, jdbc.queryForObject("SELECT COUNT(*) FROM operation_log WHERE user_id = ?",
                    Integer.class, admin.getId()));
        } finally {
            redis.delete("auth:permissions:" + admin.getId());
        }
    }

    private String freshPhone() {
        return "139" + ThreadLocalRandom.current().nextInt(10_000_000, 100_000_000);
    }

    private void insertLog(long userId, String module, long targetId, boolean success, LocalDateTime time) {
        jdbc.update("""
                INSERT INTO operation_log (user_id, module, action, target_id, success, reason, duration_ms, create_time)
                VALUES (?, ?, 'verify', ?, ?, ?, 8, ?)
                """, userId, module, targetId, success, success ? null : "测试失败原因", Timestamp.valueOf(time));
    }
}
