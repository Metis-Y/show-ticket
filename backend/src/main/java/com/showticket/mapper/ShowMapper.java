package com.showticket.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.showticket.dto.ShowQuery;
import com.showticket.dto.ShowSummary;
import com.showticket.entity.Show;
import com.showticket.entity.ShowStock;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.time.LocalDateTime;
import java.util.List;

public interface ShowMapper extends BaseMapper<Show> {
    List<ShowSummary> findShows(Page<ShowSummary> page, @Param("q") ShowQuery query,
                                @Param("now") LocalDateTime now);

    // 推荐候选不受演出搜索页的分页限制。
    List<Long> findCandidateIds(@Param("q") ShowQuery query, @Param("now") LocalDateTime now,
                                @Param("special") boolean special);

    List<ShowSummary> recheckCandidates(@Param("q") ShowQuery query, @Param("now") LocalDateTime now,
                                        @Param("ids") List<Long> ids);

    @Select("""
            <script>
            SELECT s.id, s.title, s.sub_title, s.tags, s.description, p.special_rules
            FROM tb_show s LEFT JOIN refund_policy p ON p.show_id = s.id
            WHERE s.status = 1
            <if test="id != null">AND s.id = #{id}</if>
            ORDER BY s.id
            </script>
            """)
    List<ShowSummary> findIndexDocuments(@Param("id") Long id);

    @Select("SELECT * FROM tb_show_stock WHERE show_id = #{id} FOR UPDATE")
    ShowStock lockStock(@Param("id") Long id);
}
