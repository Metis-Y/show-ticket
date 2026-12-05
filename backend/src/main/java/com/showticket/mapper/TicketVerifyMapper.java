package com.showticket.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.showticket.entity.TicketVerify;
import org.apache.ibatis.annotations.Options;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.time.LocalDateTime;
import java.util.List;

public interface TicketVerifyMapper extends BaseMapper<TicketVerify> {
    record Replay(Long ticketId, Long showId, Long staffId, String code, LocalDateTime createdAt) {}
    record Entry(String id, String ticketId, String staffId, LocalDateTime createdAt) {}
    record Counts(long sold, long used) {}

    @Options(useCache = false, flushCache = Options.FlushCachePolicy.TRUE)
    @Select("""
            SELECT v.ticket_id AS ticketId, t.show_id AS showId, v.staff_id AS staffId, t.code, v.created_at AS createdAt
            FROM ticket_verify v JOIN ticket t ON t.id = v.ticket_id
            WHERE v.request_id = #{requestId}
            """)
    Replay findReplay(@Param("requestId") String requestId);

    @Select("""
            SELECT CAST(v.id AS CHAR) AS id, CAST(v.ticket_id AS CHAR) AS ticketId,
                   CAST(v.staff_id AS CHAR) AS staffId, v.created_at AS createdAt
            FROM ticket_verify v JOIN ticket t ON t.id = v.ticket_id
            WHERE t.show_id = #{showId}
            ORDER BY v.created_at DESC, v.id DESC
            """)
    List<Entry> findPage(Page<Entry> page, @Param("showId") Long showId);

    @Select("""
            SELECT COUNT(*) AS sold, COUNT(CASE WHEN status = 'USED' THEN 1 END) AS used
            FROM ticket WHERE show_id = #{showId} AND status IN ('UNUSED', 'USED')
            """)
    Counts countAdmission(@Param("showId") Long showId);
}
