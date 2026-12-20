package com.showticket.service;

import com.showticket.entity.ShowStock;
import com.showticket.entity.TicketOrder;
import com.baomidou.mybatisplus.extension.service.IService;

/**
 * <p>
 * 演出票档（库存 + 开售时间）服务类
 * </p>
 *
 * @author show-ticket
 * @since 2026-01-01
 */
public interface IShowStockService extends IService<ShowStock> {

    /** 关单或退票成功后，在业务事务内恢复库存并登记 Redis 回补任务。 */
    void releaseForOrder(TicketOrder order);

    /**
     * 把某场演出的库存和开售窗口预热到 Redis
     */
    void warmUp(Long showId);
}
