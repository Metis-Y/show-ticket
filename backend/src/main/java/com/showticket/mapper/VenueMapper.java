package com.showticket.mapper;

import com.showticket.entity.Venue;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Options;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

/**
 * <p>
 *  Mapper 接口
 * </p>
 *
 * @author show-ticket
 * @since 2026-01-01
 */
public interface VenueMapper extends BaseMapper<Venue> {

    @Select("""
            <script>
            SELECT id, name, city, area, address, open_hours FROM tb_venue
            <choose>
              <when test="id != null">WHERE id = #{id}</when>
              <otherwise>
                WHERE name != '' AND LOCATE(#{name}, name) > 0
                ORDER BY (name = #{name}) DESC, id
              </otherwise>
            </choose>
            LIMIT 6
            </script>
            """)
    @Options(timeout = 5)
    List<Venue> findForAssistant(@Param("id") Long id, @Param("name") String name);
}
