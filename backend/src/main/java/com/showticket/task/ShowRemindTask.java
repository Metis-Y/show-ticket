package com.showticket.task;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.showticket.entity.Show;
import com.showticket.entity.ShowStock;
import com.showticket.service.IShowService;
import com.showticket.service.IShowStockService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import jakarta.annotation.Resource;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;

import static com.showticket.utils.RedisConstants.SHOW_COLLECT_KEY;
import static com.showticket.utils.RedisConstants.SHOW_REMIND_KEY;
import static com.showticket.utils.RedisConstants.SHOW_REMIND_TTL;

/**
 * 演出开售提醒：每分钟扫「未来 N 分钟内开售」的演出，给收藏者推送 WebSocket 提醒。
 *
 * <p>幂等：每场演出用 {@code show:remind:{showId}} 标记「已提醒」，SET NX 抢到标记才推，
 * 避免每分钟重复推。只覆盖在线用户（WebSocket 特性），离线用户收不到，v1 接受。</p>
 */
@Slf4j
@Component
public class ShowRemindTask {

    @Resource
    private IShowStockService showStockService;
    @Resource
    private IShowService showService;
    @Resource
    private StringRedisTemplate stringRedisTemplate;
    @Resource
    private SimpMessagingTemplate messagingTemplate;

    /** 提前多少分钟提醒，默认 15 分钟 */
    @Value("${app.remind.advance-minutes:15}")
    private long advanceMinutes;

    @Scheduled(fixedDelay = 60_000)
    public void remindUpcomingShows() {
        LocalDateTime now = LocalDateTime.now();
        LocalDateTime deadline = now.plusMinutes(advanceMinutes);
        List<ShowStock> upcoming = showStockService.list(
                Wrappers.<ShowStock>lambdaQuery()
                        .ge(ShowStock::getBeginTime, now)
                        .le(ShowStock::getBeginTime, deadline));
        for (ShowStock stock : upcoming) {
            Long showId = stock.getShowId();
            // SET NX：同一场只提醒一次
            Boolean first = stringRedisTemplate.opsForValue()
                    .setIfAbsent(SHOW_REMIND_KEY + showId, "1", SHOW_REMIND_TTL, TimeUnit.SECONDS);
            if (!Boolean.TRUE.equals(first)) {
                continue;
            }
            Set<String> userIds = stringRedisTemplate.opsForSet().members(SHOW_COLLECT_KEY + showId);
            if (userIds == null || userIds.isEmpty()) {
                continue;
            }
            Show show = showService.getById(showId);
            String title = show == null ? ("演出 " + showId) : show.getTitle();
            Map<String, Object> payload = Map.of(
                    "showId", showId,
                    "title", title,
                    "beginTime", stock.getBeginTime().toString(),
                    "minutes", advanceMinutes);
            for (String userId : userIds) {
                messagingTemplate.convertAndSendToUser(userId, "/queue/show-remind", payload);
            }
            log.info("[提醒] 演出即将开售，已推送 showId={}, 收藏者 {} 人", showId, userIds.size());
        }
    }
}