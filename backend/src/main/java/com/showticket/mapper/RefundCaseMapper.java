package com.showticket.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.showticket.dto.AgentRefundCase;
import com.showticket.dto.SpecialRefundTicket;
import com.showticket.entity.RefundCase;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

public interface RefundCaseMapper extends BaseMapper<RefundCase> {

    @Select("""
            <script>
            SELECT c.id AS case_id, c.ticket_id, s.title, c.status, c.create_time AS created_at
            FROM refund_case c
            JOIN ticket t ON t.id = c.ticket_id AND t.user_id = c.user_id
            JOIN tb_show s ON s.id = t.show_id
            WHERE c.user_id = #{userId}
            <if test="caseId != null">AND c.id = #{caseId}</if>
            <if test="ticketId != null">AND c.ticket_id = #{ticketId}</if>
            ORDER BY c.id DESC LIMIT 5
            </script>
            """)
    List<AgentRefundCase> findOwnedCases(@Param("userId") Long userId, @Param("caseId") Long caseId,
                                        @Param("ticketId") Long ticketId);

    @Select("""
            SELECT t.status AS ticket_status, o.status AS order_status, o.pay_amount,
                   s.title, s.start_time, s.finish_time, p.special_rules, c.id AS pending_case_id
            FROM ticket t
            JOIN tb_ticket_order o ON o.id = t.order_id AND o.user_id = t.user_id AND o.show_id = t.show_id
            JOIN tb_show s ON s.id = t.show_id
            LEFT JOIN refund_policy p ON p.show_id = t.show_id
            LEFT JOIN refund_case c ON c.pending_ticket_id = t.id AND c.user_id = t.user_id
            WHERE t.id = #{ticketId} AND t.user_id = #{userId}
            """)
    SpecialRefundTicket findOwnedTicket(@Param("userId") Long userId, @Param("ticketId") Long ticketId);
}
