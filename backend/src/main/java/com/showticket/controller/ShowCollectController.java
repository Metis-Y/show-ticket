package com.showticket.controller;

import com.showticket.dto.Result;
import org.springframework.security.access.prepost.PreAuthorize;
import com.showticket.utils.UserHolder;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.web.bind.annotation.*;

import jakarta.annotation.Resource;
import java.util.List;
import java.util.Set;

import static com.showticket.utils.RedisConstants.SHOW_COLLECT_KEY;
import static com.showticket.utils.RedisConstants.USER_COLLECT_KEY;

/**
 * 演出收藏。
 *
 * <p>收藏关系双向存 Redis：{@code show:collect:{showId}} 存收藏者（开售提醒按场取人），
 * {@code user:collect:{userId}} 存我收藏的场次（列表展示）。路径不在 {@code /show/**}
 * 白名单内，未登录会被 LoginInterceptor 拦下。</p>
 */
@RestController
@PreAuthorize("hasAuthority('social:use')")
@RequestMapping("/show-collect")
public class ShowCollectController {

    @Resource
    private StringRedisTemplate stringRedisTemplate;

    /** 收藏某场演出 */
    @PostMapping("/{showId}")
    public Result collect(@PathVariable("showId") Long showId) {
        Long userId = UserHolder.getUser().getId();
        stringRedisTemplate.opsForSet().add(SHOW_COLLECT_KEY + showId, userId.toString());
        stringRedisTemplate.opsForSet().add(USER_COLLECT_KEY + userId, showId.toString());
        return Result.ok();
    }

    /** 取消收藏某场演出 */
    @DeleteMapping("/{showId}")
    public Result cancel(@PathVariable("showId") Long showId) {
        Long userId = UserHolder.getUser().getId();
        stringRedisTemplate.opsForSet().remove(SHOW_COLLECT_KEY + showId, userId.toString());
        stringRedisTemplate.opsForSet().remove(USER_COLLECT_KEY + userId, showId.toString());
        return Result.ok();
    }

    /** 我收藏的演出 id 列表 */
    @GetMapping("/mine")
    public Result mine() {
        Long userId = UserHolder.getUser().getId();
        Set<String> ids = stringRedisTemplate.opsForSet().members(USER_COLLECT_KEY + userId);
        if (ids == null || ids.isEmpty()) {
            return Result.ok(List.of());
        }
        return Result.ok(ids.stream().map(Long::valueOf).toList());
    }
}