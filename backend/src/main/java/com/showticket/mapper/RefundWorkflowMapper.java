package com.showticket.mapper;

import com.showticket.entity.RefundDraft;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.LocalDateTime;

public interface RefundWorkflowMapper {

    @Select("SELECT ticket_id FROM refund_draft WHERE id = #{id} AND user_id = #{userId}")
    Long findTicketId(@Param("id") Long id, @Param("userId") Long userId);

    @Select("SELECT status FROM refund_draft WHERE id = #{id} AND user_id = #{userId}")
    String findStatus(@Param("id") Long id, @Param("userId") Long userId);

    @Select("SELECT * FROM refund_draft WHERE id = #{id} AND user_id = #{userId} FOR UPDATE")
    RefundDraft lockDraft(@Param("id") Long id, @Param("userId") Long userId);

    @Select("SELECT COUNT(*) FROM refund_material WHERE draft_id = #{id} AND user_id = #{userId} AND case_id IS NULL")
    int countImages(@Param("id") Long id, @Param("userId") Long userId);

    @Update("""
            UPDATE refund_draft SET status = 'READY', summary = #{summary},
                confirmation_hash = #{hash}, confirm_expires_at = #{expiresAt}
            WHERE id = #{id} AND user_id = #{userId} AND status IN ('DRAFT','READY')
            """)
    int preview(@Param("id") Long id, @Param("userId") Long userId, @Param("summary") String summary,
                @Param("hash") String hash, @Param("expiresAt") LocalDateTime expiresAt);

    @Update("""
            UPDATE refund_draft SET status = #{status}, confirmation_hash = NULL, confirm_expires_at = NULL
            WHERE id = #{id} AND user_id = #{userId} AND status IN ('DRAFT','READY')
            """)
    int finish(@Param("id") Long id, @Param("userId") Long userId, @Param("status") RefundDraft.Status status);

    @Update("""
            UPDATE refund_material SET case_id = #{caseId}
            WHERE draft_id = #{id} AND user_id = #{userId} AND case_id IS NULL
            """)
    int bindImages(@Param("id") Long id, @Param("userId") Long userId, @Param("caseId") Long caseId);
}
