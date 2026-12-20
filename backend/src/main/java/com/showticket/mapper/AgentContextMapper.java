package com.showticket.mapper;

import com.showticket.dto.AgentContext;
import com.showticket.entity.AgentTurn;
import org.apache.ibatis.annotations.*;

import java.util.List;

public interface AgentContextMapper {

    @Select("""
            SELECT summary, summary_turn_id, token_count, venue_id, venue_name
            FROM agent_context WHERE user_id = #{userId}
            """)
    AgentContext findContext(@Param("userId") Long userId);

    @Select("""
            SELECT id, question, answer, mode FROM agent_turn
            WHERE user_id = #{userId} AND id > #{afterId}
            ORDER BY id
            """)
    List<AgentTurn> findTurns(@Param("userId") Long userId, @Param("afterId") long afterId);

    @Insert("""
            INSERT INTO agent_turn(user_id, question, answer, mode)
            VALUES (#{userId}, #{turn.question}, #{turn.answer}, #{turn.mode})
            """)
    @Options(useGeneratedKeys = true, keyProperty = "turn.id")
    void insertTurn(@Param("userId") Long userId, @Param("turn") AgentTurn turn);

    @Insert("""
            INSERT INTO agent_context(user_id, summary, summary_turn_id, token_count, venue_id, venue_name)
            VALUES (#{userId}, #{ctx.summary}, #{ctx.summaryTurnId}, #{ctx.tokenCount}, #{ctx.venueId}, #{ctx.venueName})
            ON DUPLICATE KEY UPDATE summary = #{ctx.summary}, summary_turn_id = #{ctx.summaryTurnId},
                token_count = #{ctx.tokenCount}, venue_id = #{ctx.venueId}, venue_name = #{ctx.venueName}
            """)
    void saveContext(@Param("userId") Long userId, @Param("ctx") AgentContext context);

    @Delete("DELETE FROM agent_turn WHERE user_id = #{userId}")
    void deleteTurns(@Param("userId") Long userId);

    @Delete("DELETE FROM agent_context WHERE user_id = #{userId}")
    void deleteContext(@Param("userId") Long userId);
}
