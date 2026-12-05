package com.showticket.mapper;

import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.Set;

@Mapper
public interface PermissionMapper {
    @Select("""
            SELECT DISTINCT p.code FROM user_role ur
            JOIN role_permission rp ON rp.role_id = ur.role_id
            JOIN permission p ON p.id = rp.permission_id
            WHERE ur.user_id = #{userId}
            """)
    Set<String> findCodes(@Param("userId") Long userId);

    @Insert("""
            INSERT INTO user_role (user_id, role_id)
            SELECT #{userId}, id FROM `role` WHERE code = 'USER'
            """)
    int insertDefaultRole(@Param("userId") Long userId);
}
