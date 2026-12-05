package com.showticket.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.showticket.entity.Ticket;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

public interface TicketMapper extends BaseMapper<Ticket> {
    @Select("SELECT * FROM ticket WHERE code = #{code} FOR UPDATE")
    Ticket lockByCode(@Param("code") String code);

    @Select("SELECT * FROM ticket WHERE id = #{id} AND user_id = #{userId} FOR UPDATE")
    Ticket lockOwned(@Param("id") Long id, @Param("userId") Long userId);

    @Update("""
            UPDATE ticket SET status = #{status}
            WHERE id = #{id} AND show_id = #{showId} AND status = 'UNUSED'
            """)
    int transition(@Param("id") Long id, @Param("showId") Long showId, @Param("status") Ticket.Status status);
}
