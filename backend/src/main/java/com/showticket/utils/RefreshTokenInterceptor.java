package com.showticket.utils;

import cn.hutool.core.bean.BeanUtil;
import com.baomidou.mybatisplus.core.toolkit.StringUtils;
import com.showticket.dto.UserDTO;
import io.jsonwebtoken.Claims;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.web.servlet.HandlerInterceptor;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import static com.showticket.utils.RedisConstants.LOGIN_USER_KEY;
import static com.showticket.utils.RedisConstants.LOGIN_USER_TTL;

/**
 * 登录态解析拦截器（第一层，order=0）
 *
 * 它不拦人：没带 token、token 无效都直接放行，是否必须登录交给 LoginInterceptor 判断。
 * 按 app.auth.mode 二选一：
 *   jwt   —— JWT 无状态验签，不查 Redis；
 *   token —— 旧版 UUID token 查 Redis Hash + 滑动续期（保留作对照/回退）。
 */
public class RefreshTokenInterceptor implements HandlerInterceptor {

    private final StringRedisTemplate stringRedisTemplate;
    private final JwtUtil jwtUtil;
    private final String authMode;

    public RefreshTokenInterceptor(StringRedisTemplate stringRedisTemplate, JwtUtil jwtUtil, String authMode) {
        this.stringRedisTemplate = stringRedisTemplate;
        this.jwtUtil = jwtUtil;
        this.authMode = authMode;
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        String token = request.getHeader("authorization");
        if (StringUtils.isBlank(token)) {
            return true;
        }

        if ("jwt".equalsIgnoreCase(authMode)) {
            // JWT：无状态验签，把用户放进 ThreadLocal
            if (token.startsWith("Bearer ")) {
                token = token.substring(7);
            }
            try {
                Claims claims = jwtUtil.verify(token);
                UserDTO userDTO = new UserDTO();
                userDTO.setId(Long.valueOf(claims.getSubject()));
                userDTO.setNickName(claims.get("nickName", String.class));
                userDTO.setIcon(claims.get("icon", String.class));
                UserHolder.saveUser(userDTO);
            } catch (Exception e) {
                // 过期/非法 token：当未登录放行，由 LoginInterceptor 返回 401
            }
            return true;
        }

        // 旧版：UUID token 查 Redis Hash + 滑动续期
        String key = LOGIN_USER_KEY + token;
        Map<Object, Object> userMap = stringRedisTemplate.opsForHash().entries(key);
        if (userMap.isEmpty()) {
            return true;
        }
        UserDTO userDTO = BeanUtil.fillBeanWithMap(userMap, new UserDTO(), false);
        stringRedisTemplate.expire(key, LOGIN_USER_TTL, TimeUnit.MINUTES);
        UserHolder.saveUser(userDTO);
        return true;
    }
}