package com.showticket.service.impl;

import cn.hutool.core.util.RandomUtil;
import com.showticket.entity.User;
import com.showticket.mapper.PermissionMapper;
import com.showticket.mapper.UserMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import static com.showticket.utils.SystemConstants.USER_NICK_NAME_PREFIX;

@Service
@RequiredArgsConstructor
public class UserRegistrationService {
    private final UserMapper userMapper;
    private final PermissionMapper permissionMapper;

    @Transactional
    public User register(String phone) {
        User user = new User();
        user.setPhone(phone);
        user.setNickName(USER_NICK_NAME_PREFIX + RandomUtil.randomString(10));
        if (userMapper.insert(user) != 1 || permissionMapper.insertDefaultRole(user.getId()) != 1) {
            throw new IllegalStateException("创建用户或分配默认角色失败");
        }
        return user;
    }
}
