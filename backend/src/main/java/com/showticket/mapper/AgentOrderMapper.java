package com.showticket.mapper;

import com.showticket.dto.AgentOrder;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

public interface AgentOrderMapper {

    // 订单和电子票都限定为当前用户。只读必要字段，不查询核销码。
    @Select("""
            <script>
            SELECT o.id AS order_id, o.show_id, s.title, s.start_time,
                   CASE o.status
                       WHEN 1 THEN '未支付' WHEN 2 THEN '已支付' WHEN 3 THEN '已核销'
                       WHEN 4 THEN '已取消' WHEN 5 THEN '退款中' WHEN 6 THEN '已退款'
                   END AS order_status,
                   o.create_time AS created_at, o.pay_time AS paid_at, o.refund_time AS refunded_at,
                   ROUND(o.pay_amount / 100, 2) AS paid_yuan,
                   ROUND(o.refund_amount / 100, 2) AS refunded_yuan,
                   t.id AS ticket_id,
                   CASE
                       WHEN t.status = 'USED' THEN '已核销'
                       WHEN t.status = 'CANCELLED' THEN '已退票'
                       WHEN t.status = 'UNUSED' AND s.finish_time &lt;= NOW() THEN '已过期'
                       WHEN t.status = 'UNUSED' THEN '未核销'
                   END AS ticket_status
            FROM tb_ticket_order o
            LEFT JOIN tb_show s ON s.id = o.show_id
            LEFT JOIN ticket t ON t.order_id = o.id AND t.user_id = o.user_id
                AND t.show_id = o.show_id AND #{includeTicket}
            WHERE o.user_id = #{userId}
            <if test="orderId != null">AND o.id = #{orderId}</if>
            <if test="title != null">AND LOCATE(#{title}, s.title) > 0</if>
            ORDER BY o.create_time DESC, o.id DESC
            LIMIT #{offset}, 6
            </script>
            """)
    List<AgentOrder> findOwned(@Param("userId") Long userId, @Param("orderId") Long orderId,
                               @Param("title") String title, @Param("includeTicket") boolean includeTicket,
                               @Param("offset") long offset);
}
