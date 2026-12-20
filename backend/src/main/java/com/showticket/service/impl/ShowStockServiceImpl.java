package com.showticket.service.impl;

import com.showticket.entity.ShowStock;
import com.showticket.entity.TicketOrder;
import com.showticket.mapper.ShowStockMapper;
import com.showticket.service.IShowStockService;
import com.showticket.service.StockReleaseOutbox;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import jakarta.annotation.Resource;
import com.showticket.mapper.ShowMapper;
import org.springframework.transaction.event.TransactionalEventListener;
import static com.showticket.config.BusinessTime.BEIJING;
import java.util.HashMap;
import java.util.Map;

import static com.showticket.utils.RedisConstants.GRAB_STOCK_KEY;
import static com.showticket.utils.RedisConstants.SHOW_WINDOW_KEY;

/**
 * <p>
 * 演出票档（库存 + 开售时间）服务实现类
 * </p>
 *
 * @author show-ticket
 * @since 2026-01-01
 */
@Service
@Slf4j
public class ShowStockServiceImpl extends ServiceImpl<ShowStockMapper, ShowStock> implements IShowStockService {

    @Resource
    private StringRedisTemplate stringRedisTemplate;
    @Resource
    private StockReleaseOutbox stockReleaseOutbox;
    @Resource
    private ShowMapper shows;

    @TransactionalEventListener
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void afterSaleChanged(ShowServiceImpl.SaleChanged change) {
        warmUp(change.showId());
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void releaseForOrder(TicketOrder order) {
        boolean restored = lambdaUpdate()
                .setIncrBy(ShowStock::getStock, 1)
                .eq(ShowStock::getShowId, order.getShowId())
                .isNotNull(ShowStock::getStock)
                .update();
        if (!restored) {
            throw new IllegalStateException("数据库库存回补失败 orderId=" + order.getId());
        }
        stockReleaseOutbox.enqueue(order.getId(), order.getShowId(), order.getUserId());
    }

    /**
     * 预热：把库存和开售窗口写进 Redis，抢票链路只走 Redis 不走 DB。
     *
     * key 拼法必须和 grab.lua 里保持一致（前缀 + ticket:stock/show/window + showId）；
     * 开售时间用 hash 存 epoch 秒，交给 Lua 比较，避免 Java 与 Redis 两边的时区、网络往返问题。
     */
    @Override
    public void warmUp(Long showId) {
        ShowStock stock = getById(showId);
        var show = shows.selectById(showId);
        if (show == null || !Integer.valueOf(1).equals(show.getStatus()) || show.getPayValue() == null
                || show.getStartTime() == null || show.getFinishTime() == null
                || !show.getFinishTime().isAfter(show.getStartTime()) || stock == null || stock.getStock() == null
                || stock.getBeginTime() == null || stock.getEndTime() == null
                || !stock.getBeginTime().isBefore(stock.getEndTime())
                || !stock.getBeginTime().isBefore(show.getStartTime())) {
            stringRedisTemplate.delete(SHOW_WINDOW_KEY + showId);
            log.warn("[预热] 场次不可售 showId={}", showId);
            return;
        }
        Map<String, String> window = new HashMap<>();
        window.put("begin", String.valueOf(stock.getBeginTime().atZone(BEIJING).toEpochSecond()));
        window.put("end", String.valueOf(stock.getEndTime().atZone(BEIJING).toEpochSecond()));
        window.put("start", String.valueOf(show.getStartTime().atZone(BEIJING).toEpochSecond()));
        stringRedisTemplate.opsForHash().putAll(SHOW_WINDOW_KEY + showId, window);
        stringRedisTemplate.opsForValue().set(GRAB_STOCK_KEY + showId, String.valueOf(stock.getStock()));
    }
}
