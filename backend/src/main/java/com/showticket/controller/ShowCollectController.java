package com.showticket.controller;

import com.showticket.dto.Result;
import org.springframework.security.access.prepost.PreAuthorize;
import com.showticket.utils.UserHolder;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.web.bind.annotation.*;

import jakarta.annotation.Resource;
import java.util.List;
import java.util.Set;

import static com.showticket.utils.RedisConstants.USER_COLLECT_KEY;

/** 用 Redis Set 保存每个用户收藏的演出 ID。 */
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
        stringRedisTemplate.opsForSet().add(USER_COLLECT_KEY + userId, showId.toString());
        return Result.ok();
    }

    /** 取消收藏某场演出 */
    @DeleteMapping("/{showId}")
    public Result cancel(@PathVariable("showId") Long showId) {
        Long userId = UserHolder.getUser().getId();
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
