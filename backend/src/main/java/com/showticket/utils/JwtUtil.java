package com.showticket.utils;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.SignatureAlgorithm;
import io.jsonwebtoken.security.Keys;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import javax.crypto.SecretKey;
import java.nio.charset.StandardCharsets;
import java.util.Date;

/**
 * JWT 工具：HS256 签发与验签。
 * access token 无状态（服务端不存），每次请求只验签、不查库；refresh token 存放在 Redis，见 UserServiceImpl。
 */
@Component
public class JwtUtil {

    @Value("${jwt.secret}")
    private String secret;

    @Value("${jwt.access-expire-minutes:15}")
    private long accessExpireMinutes;

    private SecretKey key() {
        return Keys.hmacShaKeyFor(secret.getBytes(StandardCharsets.UTF_8));
    }

    /** 签发 access token：payload 带 userId（subject）+ 昵称/头像快照 */
    public String issueAccess(Long userId, String nickName, String icon) {
        return Jwts.builder()
                .setSubject(String.valueOf(userId))
                .claim("nickName", nickName)
                .claim("icon", icon)
                .setIssuedAt(new Date())
                .setExpiration(new Date(System.currentTimeMillis() + accessExpireMinutes * 60_000L))
                .signWith(key(), SignatureAlgorithm.HS256)
                .compact();
    }

    /** 验签并解析；过期 / 被篡改 / 格式错都会抛异常，调用方按未登录处理 */
    public Claims verify(String token) {
        return Jwts.parserBuilder()
                .setSigningKey(key())
                .build()
                .parseClaimsJws(token)
                .getBody();
    }
}