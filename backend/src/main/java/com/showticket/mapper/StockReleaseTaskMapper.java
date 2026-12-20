package com.showticket.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.showticket.entity.StockReleaseTask;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.util.List;

public interface StockReleaseTaskMapper extends BaseMapper<StockReleaseTask> {
    record PendingStock(long showId, long userId, long deadlineMillis) {}

    // 入队、抢占和过期判断统一使用数据库时间。
    @Insert("""
            INSERT INTO tb_stock_release_outbox (order_id, show_id, user_id, next_attempt_at)
            VALUES (#{orderId}, #{showId}, #{userId}, CURRENT_TIMESTAMP(3) + INTERVAL 30 SECOND)
            """)
    int insertPending(@Param("orderId") long orderId, @Param("showId") long showId, @Param("userId") long userId);

    @Select("""
            SELECT order_id FROM tb_stock_release_outbox
            WHERE completed_at IS NULL AND next_attempt_at <= CURRENT_TIMESTAMP(3)
              AND created_at > CURRENT_TIMESTAMP(3) - INTERVAL 1 DAY
            ORDER BY next_attempt_at, order_id LIMIT 100
            """)
    List<Long> findDueOrderIds();

    @Update("""
            UPDATE tb_stock_release_outbox
            SET next_attempt_at = CURRENT_TIMESTAMP(3) + INTERVAL 30 SECOND
            WHERE order_id = #{orderId} AND completed_at IS NULL AND next_attempt_at <= CURRENT_TIMESTAMP(3)
              AND created_at > CURRENT_TIMESTAMP(3) - INTERVAL 1 DAY
            """)
    int claimForRetry(@Param("orderId") long orderId);

    @Select("""
            SELECT show_id AS showId, user_id AS userId,
                   CAST(UNIX_TIMESTAMP(created_at + INTERVAL 1 DAY) * 1000 AS UNSIGNED) AS deadlineMillis
            FROM tb_stock_release_outbox
            WHERE order_id = #{orderId} AND completed_at IS NULL
              AND created_at > CURRENT_TIMESTAMP(3) - INTERVAL 1 DAY
            """)
    PendingStock findPending(@Param("orderId") long orderId);

    default int markCompleted(long orderId) {
        return update(Wrappers.<StockReleaseTask>lambdaUpdate()
                .setSql("completed_at = CURRENT_TIMESTAMP(3)")
                .eq(StockReleaseTask::getOrderId, orderId)
                .isNull(StockReleaseTask::getCompletedAt));
    }
}
