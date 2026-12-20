package com.showticket.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/** 超时关单和退票共用的 Redis 库存回补任务，每个订单最多一条。 */
@Data
@TableName("tb_stock_release_outbox")
public class StockReleaseTask {
    @TableId(value = "order_id", type = IdType.INPUT)
    private Long orderId;
    private Long showId;
    private Long userId;
    private LocalDateTime createdAt;
    private LocalDateTime nextAttemptAt;
    private LocalDateTime completedAt;
}
