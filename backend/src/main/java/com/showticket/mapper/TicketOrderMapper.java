package com.showticket.mapper;

import com.showticket.entity.TicketOrder;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Update;

import java.time.LocalDateTime;

/**
 * <p>
 *  Mapper 接口
 * </p>
 *
 * @author show-ticket
 * @since 2026-01-01
 */
public interface TicketOrderMapper extends BaseMapper<TicketOrder> {
    @Update("UPDATE tb_ticket_order SET status = 3, update_time = #{time} WHERE id = #{id} AND status = 2")
    int markUsed(@Param("id") Long id, @Param("time") LocalDateTime time);

    @Update("""
            UPDATE tb_ticket_order SET status = 6, refund_time = #{time}, refund_amount = #{refundFen},
                update_time = #{time}
            WHERE id = #{id} AND user_id = #{userId} AND status = 2
            """)
    int markRefunded(@Param("id") Long id, @Param("userId") Long userId, @Param("time") LocalDateTime time,
                     @Param("refundFen") Long refundFen);
}
